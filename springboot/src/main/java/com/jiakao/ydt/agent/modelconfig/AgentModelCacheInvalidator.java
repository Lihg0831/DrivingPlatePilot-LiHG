package com.jiakao.ydt.agent.modelconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.realtime.ScalingProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 跨节点 {@link AgentModelClientCache} Redis Pub/Sub 失效广播器。
 *
 * <p>仅在 {@code app.scaling.redis-enabled=true} 时激活（通过 {@link ObjectProvider} 延迟解析
 * {@link StringRedisTemplate}，避免早于 {@code RedisAutoConfiguration} 评估）；
 * 任一节点提交模型修订或密钥轮换后广播至 {@value #CHANNEL_MODEL_CACHE_EVICT}，
 * 其余节点收到消息后主动驱逐本地 {@code ChatModel} 客户端缓存。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "app.scaling", name = "redis-enabled", havingValue = "true")
public class AgentModelCacheInvalidator implements MessageListener {

    public static final String CHANNEL_MODEL_CACHE_EVICT = "ydt:agent:model-cache:evict";
    public static final String ACTION_EVICT_ALL = "EVICT_ALL";
    public static final String ACTION_KEY_VERSION = "KEY_VERSION";

    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    private final AgentModelClientCache clientCache;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String localNodeId;

    private RedisMessageListenerContainer listenerContainer;
    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAt = 0L;

    @Autowired
    public AgentModelCacheInvalidator(
            AgentModelClientCache clientCache,
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(
                clientCache,
                StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider),
                objectMapper,
                scalingProperties,
                true);
    }

    public AgentModelCacheInvalidator(
            AgentModelClientCache clientCache,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(
                clientCache,
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                objectMapper,
                scalingProperties,
                true);
    }

    public AgentModelCacheInvalidator(
            AgentModelClientCache clientCache,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties) {
        this(clientCache, Objects.requireNonNull(redisTemplate, "redisTemplate"), objectMapper, scalingProperties, false);
    }

    private AgentModelCacheInvalidator(
            AgentModelClientCache clientCache,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            ScalingProperties scalingProperties,
            boolean allowNullRedisTemplate) {
        this.clientCache = Objects.requireNonNull(clientCache, "clientCache");
        this.redisTemplate = allowNullRedisTemplate
                ? redisTemplate
                : Objects.requireNonNull(redisTemplate, "redisTemplate");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").copy().findAndRegisterModules();
        this.localNodeId = Objects.requireNonNull(scalingProperties, "scalingProperties").effectiveNodeId();
    }

    @PostConstruct
    public void startListener() {
        if (redisTemplate == null) {
            log.warn("agent_model_cache_invalidator_skipped reason=no_redis_template");
            return;
        }
        RedisConnectionFactory connectionFactory = redisTemplate.getConnectionFactory();
        if (connectionFactory == null) {
            log.warn("agent_model_cache_invalidator_skipped reason=no_connection_factory");
            return;
        }
        try {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(this, new ChannelTopic(CHANNEL_MODEL_CACHE_EVICT));
            container.afterPropertiesSet();
            container.start();
            this.listenerContainer = container;
            log.info("agent_model_cache_invalidator_started nodeId={}", localNodeId);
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
                log.debug("agent_model_cache_invalidator_stop_ignored err={}", ex.getMessage());
            }
        }
    }

    public void publishEvictAll() {
        clientCache.evictAll();
        publish(new InvalidationPayload(localNodeId, ACTION_EVICT_ALL, null));
    }

    public void publishInvalidateKeyVersion(int keyVersion) {
        clientCache.invalidateKeyVersion(keyVersion);
        publish(new InvalidationPayload(localNodeId, ACTION_KEY_VERSION, keyVersion));
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        handlePubSubMessage(new String(message.getBody(), StandardCharsets.UTF_8));
    }

    public void handlePubSubMessage(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return;
        }
        try {
            InvalidationPayload payload = objectMapper.readValue(rawJson, InvalidationPayload.class);
            if (payload == null || localNodeId.equals(payload.originNodeId())) {
                return;
            }
            if (ACTION_KEY_VERSION.equals(payload.action()) && payload.keyVersion() != null) {
                clientCache.invalidateKeyVersion(payload.keyVersion());
            } else {
                clientCache.evictAll();
            }
        } catch (Exception ex) {
            log.warn("agent_model_cache_invalidation_decode_failed errorType={}", ex.getClass().getSimpleName());
        }
    }

    private void publish(InvalidationPayload payload) {
        if (redisTemplate == null || !canTryRedis()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.convertAndSend(CHANNEL_MODEL_CACHE_EVICT, json);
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
        log.warn("agent_model_cache_invalidation_publish_fallback errorType={}", ex.getClass().getSimpleName());
    }

    public record InvalidationPayload(String originNodeId, String action, Integer keyVersion) {
    }
}
