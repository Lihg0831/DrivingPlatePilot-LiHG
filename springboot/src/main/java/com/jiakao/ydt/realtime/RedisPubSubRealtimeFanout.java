package com.jiakao.ydt.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 基于 Redis Pub/Sub 的跨实例实时扇出实现（仅在 {@code app.scaling.redis-enabled=true} 时激活；
 * 通过 {@link ObjectProvider} 延迟解析 {@link StringRedisTemplate}，避免 {@code @Component} 上使用
 * {@code @ConditionalOnBean} 早于 {@code RedisAutoConfiguration} 执行导致静默跳过）。
 *
 * <p>策略：发布端先立即投递本地会话，再异步/尽力广播至 Redis 频道（带 {@code originNodeId}）；
 * 接收端忽略本节点自发消息，将其余节点事件分发至本地会话；Redis 缺失或故障时进入 30s 冷却降级进程内直推。</p>
 */
@Slf4j
@Primary
@Component
@ConditionalOnProperty(prefix = "app.scaling", name = "redis-enabled", havingValue = "true")
public class RedisPubSubRealtimeFanout implements RealtimeFanout, MessageListener {

    public static final String CHANNEL_CHAT_FRAME = "ydt:rt:chat:frame";
    public static final String CHANNEL_CHAT_EVICT = "ydt:rt:chat:evict";
    public static final String CHANNEL_ALERT_NEW = "ydt:rt:alert:new";
    public static final String CHANNEL_ALERT_UNREAD = "ydt:rt:alert:unread";

    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    private final InProcessRealtimeFanout localFanout;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ScalingProperties scalingProperties;
    private final String localNodeId;

    private RedisMessageListenerContainer listenerContainer;
    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAt = 0L;

    @Autowired
    public RedisPubSubRealtimeFanout(
            InProcessRealtimeFanout localFanout,
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(
                localFanout,
                StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider),
                objectMapper,
                scalingProperties,
                true);
    }

    public RedisPubSubRealtimeFanout(
            InProcessRealtimeFanout localFanout,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(
                localFanout,
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                objectMapper,
                scalingProperties,
                true);
    }

    public RedisPubSubRealtimeFanout(
            InProcessRealtimeFanout localFanout,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(localFanout, Objects.requireNonNull(redisTemplate, "redisTemplate"), objectMapper, scalingProperties, false);
    }

    private RedisPubSubRealtimeFanout(
            InProcessRealtimeFanout localFanout,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties,
            boolean allowNullRedisTemplate) {
        this.localFanout = Objects.requireNonNull(localFanout, "localFanout");
        this.redisTemplate = allowNullRedisTemplate
                ? redisTemplate
                : Objects.requireNonNull(redisTemplate, "redisTemplate");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").copy().findAndRegisterModules();
        this.scalingProperties = Objects.requireNonNull(scalingProperties, "scalingProperties");
        this.localNodeId = this.scalingProperties.effectiveNodeId();
    }

    @PostConstruct
    public void startListener() {
        if (redisTemplate == null) {
            log.warn("realtime_redis_fanout_listener_skipped reason=no_redis_template");
            return;
        }
        RedisConnectionFactory connectionFactory = redisTemplate.getConnectionFactory();
        if (connectionFactory == null) {
            log.warn("realtime_redis_fanout_listener_skipped reason=no_connection_factory");
            return;
        }
        try {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(this, new ChannelTopic(CHANNEL_CHAT_FRAME));
            container.addMessageListener(this, new ChannelTopic(CHANNEL_CHAT_EVICT));
            container.addMessageListener(this, new ChannelTopic(CHANNEL_ALERT_NEW));
            container.addMessageListener(this, new ChannelTopic(CHANNEL_ALERT_UNREAD));
            container.afterPropertiesSet();
            container.start();
            this.listenerContainer = container;
            log.info("realtime_redis_fanout_started nodeId={}", localNodeId);
        } catch (RuntimeException ex) {
            markRedisUnavailable(ex);
        }
    }

    @PreDestroy
    public void stopListener() {
        RedisMessageListenerContainer container = this.listenerContainer;
        this.listenerContainer = null;
        if (container != null) {
            try {
                container.destroy();
            } catch (Exception ex) {
                log.debug("realtime_redis_fanout_stop_ignored err={}", ex.getMessage());
            }
        }
    }

    @Override
    public void publishChatFrame(Set<String> identityKeys, ChatWsFrame frame) {
        if (identityKeys == null || identityKeys.isEmpty() || frame == null) {
            return;
        }
        Set<String> targets = new LinkedHashSet<>(identityKeys);
        localFanout.publishChatFrame(targets, frame);
        publishIfRedisAvailable(CHANNEL_CHAT_FRAME, new ChatFrameEnvelope(localNodeId, targets, frame));
    }

    @Override
    public void publishEvictIdentity(String identityKey, String reason) {
        if (identityKey == null || identityKey.isBlank()) {
            return;
        }
        localFanout.publishEvictIdentity(identityKey, reason);
        publishIfRedisAvailable(CHANNEL_CHAT_EVICT, new EvictEnvelope(localNodeId, identityKey, reason));
    }

    @Override
    public void publishAlertNew(Long recipientUserId, BizAlertNotification notification) {
        if (recipientUserId == null || notification == null) {
            return;
        }
        localFanout.publishAlertNew(recipientUserId, notification);
        publishIfRedisAvailable(CHANNEL_ALERT_NEW, new AlertNewEnvelope(localNodeId, recipientUserId, notification));
    }

    @Override
    public void publishAlertUnread(Long recipientUserId, long unreadCount, long highUnreadCount) {
        if (recipientUserId == null) {
            return;
        }
        localFanout.publishAlertUnread(recipientUserId, unreadCount, highUnreadCount);
        publishIfRedisAvailable(
                CHANNEL_ALERT_UNREAD,
                new AlertUnreadEnvelope(localNodeId, recipientUserId, unreadCount, highUnreadCount));
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getChannel() == null || message.getBody() == null) {
            return;
        }
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        handlePubSubMessage(channel, body);
    }

    public void handlePubSubMessage(String channel, String rawJson) {
        if (channel == null || rawJson == null || rawJson.isBlank()) {
            return;
        }
        try {
            switch (channel) {
                case CHANNEL_CHAT_FRAME -> {
                    ChatFrameEnvelope env = objectMapper.readValue(rawJson, ChatFrameEnvelope.class);
                    if (env != null && !localNodeId.equals(env.originNodeId())) {
                        localFanout.publishChatFrame(env.identityKeys(), env.frame());
                    }
                }
                case CHANNEL_CHAT_EVICT -> {
                    EvictEnvelope env = objectMapper.readValue(rawJson, EvictEnvelope.class);
                    if (env != null && !localNodeId.equals(env.originNodeId())) {
                        localFanout.publishEvictIdentity(env.identityKey(), env.reason());
                    }
                }
                case CHANNEL_ALERT_NEW -> {
                    AlertNewEnvelope env = objectMapper.readValue(rawJson, AlertNewEnvelope.class);
                    if (env != null && !localNodeId.equals(env.originNodeId())) {
                        localFanout.publishAlertNew(env.recipientUserId(), env.notification());
                    }
                }
                case CHANNEL_ALERT_UNREAD -> {
                    AlertUnreadEnvelope env = objectMapper.readValue(rawJson, AlertUnreadEnvelope.class);
                    if (env != null && !localNodeId.equals(env.originNodeId())) {
                        localFanout.publishAlertUnread(
                                env.recipientUserId(), env.unreadCount(), env.highUnreadCount());
                    }
                }
                default -> log.debug("realtime_redis_unknown_channel channel={}", channel);
            }
        } catch (Exception ex) {
            log.warn("realtime_redis_decode_failed channel={} errorType={}", channel, ex.getClass().getSimpleName());
        }
    }

    private void publishIfRedisAvailable(String channel, Object payload) {
        if (redisTemplate == null || !canTryRedis()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.convertAndSend(channel, json);
        } catch (Exception ex) {
            markRedisUnavailable(ex);
        }
    }

    private boolean canTryRedis() {
        if (!redisTemporarilyUnavailable) {
            return true;
        }
        if (System.currentTimeMillis() - lastRedisFailureAt >= REDIS_RETRY_COOLDOWN_MS) {
            redisTemporarilyUnavailable = false;
            return true;
        }
        return false;
    }

    private void markRedisUnavailable(Exception ex) {
        redisTemporarilyUnavailable = true;
        lastRedisFailureAt = System.currentTimeMillis();
        log.warn("realtime_redis_fanout_fallback errorType={}", ex.getClass().getSimpleName());
    }

    public record ChatFrameEnvelope(String originNodeId, Set<String> identityKeys, ChatWsFrame frame) {
    }

    public record EvictEnvelope(String originNodeId, String identityKey, String reason) {
    }

    public record AlertNewEnvelope(String originNodeId, Long recipientUserId, BizAlertNotification notification) {
    }

    public record AlertUnreadEnvelope(String originNodeId, Long recipientUserId, long unreadCount, long highUnreadCount) {
    }
}
