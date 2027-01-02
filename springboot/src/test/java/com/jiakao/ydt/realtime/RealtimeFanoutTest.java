package com.jiakao.ydt.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RealtimeFanoutTest {

    @Test
    void inProcessFanoutDeliversChatFramesEvictionsAndAlertsDirectly() {
        ChatWsSessionRegistry registry = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHub = mock(AlertSseHub.class);
        InProcessRealtimeFanout fanout = new InProcessRealtimeFanout(registry, sseHub);

        ChatWsFrame frame = ChatWsFrame.of("MSG_NEW", 10L, Map.of("id", 1L));
        fanout.publishChatFrame(Set.of("USER:10", "GUEST:5"), frame);
        verify(registry).sendToIdentity("USER:10", frame);
        verify(registry).sendToIdentity("GUEST:5", frame);

        fanout.publishEvictIdentity("USER:10", "账号已停用");
        verify(registry).evictLocalIdentity("USER:10", "账号已停用");

        BizAlertNotification alert = sampleAlert(99L);
        fanout.publishAlertNew(10L, alert);
        verify(sseHub).publishAlert(10L, alert);

        fanout.publishAlertUnread(10L, 3L, 1L);
        verify(sseHub).publishUnreadCount(10L, 3L, 1L);
    }

    @Test
    void redisPubSubFanoutDeliversLocallyBroadcastsRemoteAndIgnoresOwnOriginNode() throws Exception {
        ChatWsSessionRegistry registryA = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHubA = mock(AlertSseHub.class);
        InProcessRealtimeFanout localA = new InProcessRealtimeFanout(registryA, sseHubA);

        StringRedisTemplate redisA = mock(StringRedisTemplate.class);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        ScalingProperties propsA = new ScalingProperties();
        propsA.setNodeId("node-A");

        RedisPubSubRealtimeFanout fanoutA = new RedisPubSubRealtimeFanout(localA, redisA, mapper, propsA);

        ChatWsFrame frame = ChatWsFrame.of("MSG_NEW", 100L, Map.of("text", "hello"));
        fanoutA.publishChatFrame(Set.of("USER:1"), frame);

        verify(registryA).sendToIdentity("USER:1", frame);
        org.mockito.ArgumentCaptor<String> jsonCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(redisA).convertAndSend(eq(RedisPubSubRealtimeFanout.CHANNEL_CHAT_FRAME), jsonCaptor.capture());

        // Same node ignores its own message
        fanoutA.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_FRAME, jsonCaptor.getValue());
        verify(registryA, times(1)).sendToIdentity("USER:1", frame);

        // Remote node B delivers the frame to its local registry
        ChatWsSessionRegistry registryB = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHubB = mock(AlertSseHub.class);
        InProcessRealtimeFanout localB = new InProcessRealtimeFanout(registryB, sseHubB);
        ScalingProperties propsB = new ScalingProperties();
        propsB.setNodeId("node-B");
        RedisPubSubRealtimeFanout fanoutB = new RedisPubSubRealtimeFanout(localB, mock(StringRedisTemplate.class), mapper, propsB);

        fanoutB.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_FRAME, jsonCaptor.getValue());
        verify(registryB).sendToIdentity("USER:1", frame);

        // Remote eviction and alert unread fanout
        String evictJson = mapper.writeValueAsString(
                new RedisPubSubRealtimeFanout.EvictEnvelope("node-A", "USER:7", "密码已重置"));
        fanoutB.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_EVICT, evictJson);
        verify(registryB).evictLocalIdentity("USER:7", "密码已重置");

        String unreadJson = mapper.writeValueAsString(
                new RedisPubSubRealtimeFanout.AlertUnreadEnvelope("node-A", 7L, 5L, 2L));
        fanoutB.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_ALERT_UNREAD, unreadJson);
        verify(sseHubB).publishUnreadCount(7L, 5L, 2L);
    }

    @Test
    void redisPubSubFanoutDegradesGracefullyWithoutThrowingWhenRedisFails() {
        ChatWsSessionRegistry registry = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHub = mock(AlertSseHub.class);
        InProcessRealtimeFanout local = new InProcessRealtimeFanout(registry, sseHub);
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        doThrow(new RuntimeException("Redis down")).when(brokenRedis).convertAndSend(anyString(), anyString());

        ScalingProperties props = new ScalingProperties();
        props.setNodeId("node-A");
        RedisPubSubRealtimeFanout fanout = new RedisPubSubRealtimeFanout(local, brokenRedis, new ObjectMapper(), props);

        BizAlertNotification alert = sampleAlert(12L);
        fanout.publishAlertNew(20L, alert);
        // Local SSE still receives it; second call during 30s cooldown skips Redis cleanly
        fanout.publishAlertUnread(20L, 1L, 0L);

        verify(sseHub).publishAlert(20L, alert);
        verify(sseHub).publishUnreadCount(20L, 1L, 0L);
        verify(brokenRedis, times(1)).convertAndSend(anyString(), anyString());
        verify(brokenRedis, never()).convertAndSend(eq(RedisPubSubRealtimeFanout.CHANNEL_ALERT_UNREAD), anyString());
    }

    @Test
    void redisFanoutBeanIsDisabledByDefaultAndAvoidsComponentConditionalOnBeanBug() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules());
            ctx.registerBean(ChatWsSessionRegistry.class, () -> mock(ChatWsSessionRegistry.class));
            ctx.registerBean(AlertSseHub.class, () -> mock(AlertSseHub.class));
            ctx.register(ScalingProperties.class, InProcessRealtimeFanout.class, RedisPubSubRealtimeFanout.class);
            ctx.refresh();

            assertThat(ctx.getBeansOfType(RedisPubSubRealtimeFanout.class)).isEmpty();
            assertThat(ctx.getBean(RealtimeFanout.class)).isInstanceOf(InProcessRealtimeFanout.class);
        }

        assertThat(RedisPubSubRealtimeFanout.class.getAnnotation(ConditionalOnProperty.class)).isNotNull();
        // Must NOT use @ConditionalOnBean on @Component (evaluated before RedisAutoConfiguration)
        assertThat(RedisPubSubRealtimeFanout.class.getAnnotation(ConditionalOnBean.class)).isNull();

        // Missing StringRedisTemplate degrades cleanly to local delivery
        ChatWsSessionRegistry registry = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHub = mock(AlertSseHub.class);
        InProcessRealtimeFanout local = new InProcessRealtimeFanout(registry, sseHub);
        ScalingProperties props = new ScalingProperties();
        props.setNodeId("node-no-redis");
        RedisPubSubRealtimeFanout noRedisFanout = new RedisPubSubRealtimeFanout(
                local, (org.springframework.beans.factory.ObjectProvider<StringRedisTemplate>) null,
                new ObjectMapper(), props);
        noRedisFanout.startListener();
        noRedisFanout.publishAlertUnread(9L, 2L, 1L);
        verify(sseHub).publishUnreadCount(9L, 2L, 1L);
    }

    @Configuration
    @EnableConfigurationProperties(ScalingProperties.class)
    static class EmptyCfg {
    }

    private static BizAlertNotification sampleAlert(Long id) {
        BizAlertNotification n = new BizAlertNotification();
        n.setId(id);
        n.setRecipientUserId(10L);
        n.setTitle("预警");
        n.setContent("内容");
        n.setStatus("UNREAD");
        n.setCreateTime(LocalDateTime.now());
        return n;
    }
}
