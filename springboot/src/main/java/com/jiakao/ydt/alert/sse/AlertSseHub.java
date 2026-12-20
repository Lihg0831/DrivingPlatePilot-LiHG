package com.jiakao.ydt.alert.sse;

import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.common.exception.BusinessException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 进程内有界站内预警与提醒 SSE 推送中心（适配 -Xmx448m 基线）。
 *
 * <ul>
 *   <li>全局最多 {@value #MAX_TOTAL_CONNECTIONS} 个并发连接，单用户最多 {@value #MAX_CONNECTIONS_PER_USER} 个连接；</li>
 *   <li>单一轻量守护调度线程每 25 秒发送心跳；</li>
 *   <li>全部推送异常隔离，绝不影响业务主流程。</li>
 * </ul>
 */
@Slf4j
@Component
public class AlertSseHub {

    public static final int MAX_TOTAL_CONNECTIONS = 128;
    public static final int MAX_CONNECTIONS_PER_USER = 2;
    public static final long EMITTER_TIMEOUT_MILLIS = 300_000L;
    public static final long HEARTBEAT_INTERVAL_MILLIS = 25_000L;

    public static final String EVENT_CONNECTED = "connected";
    public static final String EVENT_HEARTBEAT = "heartbeat";
    public static final String EVENT_ALERT_NEW = "alert.new";
    public static final String EVENT_ALERT_UNREAD = "alert.unread";

    @FunctionalInterface
    interface EmitterFactory {
        SseEmitter create(long timeoutMillis);
    }

    private final int maxTotalConnections;
    private final int maxConnectionsPerUser;
    private final long emitterTimeoutMillis;
    private final ScheduledExecutorService heartbeatScheduler;
    private final boolean ownsScheduler;
    private final EmitterFactory emitterFactory;
    private final ScheduledFuture<?> heartbeatTask;

    private final Object connectionLock = new Object();
    private int totalConnections;
    private final Map<Long, Set<Subscriber>> subscribersByUser = new ConcurrentHashMap<>();
    private final Set<Subscriber> allSubscribers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    @Autowired
    public AlertSseHub() {
        this(MAX_TOTAL_CONNECTIONS, MAX_CONNECTIONS_PER_USER, EMITTER_TIMEOUT_MILLIS,
                HEARTBEAT_INTERVAL_MILLIS, newHeartbeatScheduler(), true, SseEmitter::new);
    }

    AlertSseHub(
            int maxTotalConnections,
            int maxConnectionsPerUser,
            long emitterTimeoutMillis,
            long heartbeatIntervalMillis,
            ScheduledExecutorService heartbeatScheduler,
            boolean ownsScheduler,
            EmitterFactory emitterFactory) {
        this.maxTotalConnections = Math.max(1, maxTotalConnections);
        this.maxConnectionsPerUser = Math.max(1, maxConnectionsPerUser);
        this.emitterTimeoutMillis = Math.max(1_000L, emitterTimeoutMillis);
        this.heartbeatScheduler = Objects.requireNonNull(heartbeatScheduler, "heartbeatScheduler");
        this.ownsScheduler = ownsScheduler;
        this.emitterFactory = Objects.requireNonNull(emitterFactory, "emitterFactory");
        long interval = Math.max(1_000L, heartbeatIntervalMillis);
        this.heartbeatTask = heartbeatScheduler.scheduleAtFixedRate(
                this::sendHeartbeats, interval, interval, TimeUnit.MILLISECONDS);
    }

    private static ScheduledExecutorService newHeartbeatScheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "alert-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    public SseEmitter subscribe(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        if (closed.get()) {
            throw new BusinessException(503, "实时提醒通道暂不可用");
        }
        SseEmitter emitter;
        Subscriber subscriber;
        synchronized (connectionLock) {
            Set<Subscriber> userSet = subscribersByUser.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet());
            if (totalConnections >= maxTotalConnections || userSet.size() >= maxConnectionsPerUser) {
                throw new BusinessException(503, "实时提醒连接已达上限，将自动切换轮询刷新");
            }
            emitter = emitterFactory.create(emitterTimeoutMillis);
            subscriber = new Subscriber(userId, emitter);
            userSet.add(subscriber);
            allSubscribers.add(subscriber);
            totalConnections++;
        }

        emitter.onCompletion(() -> unregister(subscriber));
        emitter.onTimeout(() -> {
            unregister(subscriber);
            completeQuietly(emitter);
        });
        emitter.onError(err -> unregister(subscriber));

        sendRaw(subscriber, EVENT_CONNECTED, Map.of("ts", System.currentTimeMillis()));
        return emitter;
    }

    public void publishAlert(Long recipientUserId, BizAlertNotification notification) {
        if (recipientUserId == null || notification == null || closed.get()) {
            return;
        }
        Set<Subscriber> targets = subscribersByUser.get(recipientUserId);
        if (targets == null || targets.isEmpty()) {
            return;
        }
        Map<String, Object> payload = toPayload(notification);
        for (Subscriber sub : List.copyOf(targets)) {
            if (!sendRaw(sub, EVENT_ALERT_NEW, payload)) {
                unregister(sub);
                completeQuietly(sub.emitter);
            }
        }
    }

    public void publishUnreadCount(Long recipientUserId, long unreadCount, long highUnreadCount) {
        if (recipientUserId == null || closed.get()) {
            return;
        }
        Set<Subscriber> targets = subscribersByUser.get(recipientUserId);
        if (targets == null || targets.isEmpty()) {
            return;
        }
        Map<String, Object> payload = Map.of(
                "unreadCount", Math.max(0L, unreadCount),
                "highUnreadCount", Math.max(0L, highUnreadCount));
        for (Subscriber sub : List.copyOf(targets)) {
            if (!sendRaw(sub, EVENT_ALERT_UNREAD, payload)) {
                unregister(sub);
                completeQuietly(sub.emitter);
            }
        }
    }

    public int activeConnectionCount() {
        synchronized (connectionLock) {
            return totalConnections;
        }
    }

    void sendHeartbeats() {
        try {
            Map<String, Object> payload = Map.of("ts", System.currentTimeMillis());
            for (Subscriber sub : List.copyOf(allSubscribers)) {
                if (sub.closed.get()) {
                    continue;
                }
                if (!sendRaw(sub, EVENT_HEARTBEAT, payload)) {
                    unregister(sub);
                    completeQuietly(sub.emitter);
                }
            }
        } catch (Throwable ex) {
            log.debug("alert_sse_heartbeat_error errorType={}", ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            heartbeatTask.cancel(false);
        } catch (RuntimeException ignored) {
        }
        if (ownsScheduler) {
            heartbeatScheduler.shutdownNow();
        }
        for (Subscriber sub : List.copyOf(allSubscribers)) {
            unregister(sub);
            completeQuietly(sub.emitter);
        }
    }

    private void unregister(Subscriber subscriber) {
        if (!subscriber.closed.compareAndSet(false, true)) {
            return;
        }
        synchronized (connectionLock) {
            if (allSubscribers.remove(subscriber)) {
                totalConnections = Math.max(0, totalConnections - 1);
            }
            Set<Subscriber> userSet = subscribersByUser.get(subscriber.userId);
            if (userSet != null) {
                userSet.remove(subscriber);
                if (userSet.isEmpty()) {
                    subscribersByUser.remove(subscriber.userId, userSet);
                }
            }
        }
    }

    private boolean sendRaw(Subscriber subscriber, String eventName, Map<String, Object> payload) {
        synchronized (subscriber.sendLock) {
            if (subscriber.closed.get()) {
                return false;
            }
            try {
                subscriber.emitter.send(SseEmitter.event().name(eventName).data(payload));
                return true;
            } catch (IOException | RuntimeException ex) {
                log.debug("alert_sse_send_failed userId={} event={} errorType={}",
                        subscriber.userId, eventName, ex.getClass().getSimpleName());
                return false;
            }
        }
    }

    private static Map<String, Object> toPayload(BizAlertNotification n) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", n.getId());
        map.put("alertType", n.getAlertType());
        map.put("ruleCode", n.getRuleCode());
        map.put("severity", n.getSeverity());
        map.put("targetType", n.getTargetType());
        map.put("targetId", n.getTargetId());
        map.put("targetName", n.getTargetName());
        map.put("title", n.getTitle());
        map.put("content", n.getContent());
        map.put("actionPath", n.getActionPath());
        map.put("status", n.getStatus());
        map.put("createTime", n.getCreateTime() == null ? null : n.getCreateTime().toString());
        return map;
    }

    private static void completeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
        }
    }

    private static final class Subscriber {
        private final long userId;
        private final SseEmitter emitter;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Object sendLock = new Object();

        private Subscriber(long userId, SseEmitter emitter) {
            this.userId = userId;
            this.emitter = emitter;
        }
    }
}
