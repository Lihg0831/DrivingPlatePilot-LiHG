package com.jiakao.ydt.agent.sse;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.common.exception.BusinessException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SPEC-04 FR-04-07 / NFR-04-03 / AC-04-05 / AC-04-09：进程内有界 Agent SSE 实时进度中心。
 *
 * <p>资源与可靠性不变量（面向 {@code -Xmx448m} 生产基线）：</p>
 * <ul>
 *   <li>全局最多 {@value #MAX_TOTAL_CONNECTIONS} 个并发连接，单用户最多 {@value #MAX_CONNECTIONS_PER_USER} 个连接；</li>
 *   <li>所有连接共用单一轻量守护调度线程（{@code agent-sse-heartbeat}，零每连接线程），每 15 秒发送心跳并回收过期缓冲；</li>
 *   <li>运行进入终态后立即向订阅者发送终态事件、关闭 {@link SseEmitter} 并立刻清理该 runId 的内存事件缓冲；</li>
 *   <li>所有 {@code publish*} 调用完全异常隔离，绝不会因 SSE 写入或客户端断线影响主分析任务。</li>
 * </ul>
 */
@Slf4j
@Component
public class AgentRunEventHub {

    public static final int MAX_TOTAL_CONNECTIONS = 128;
    public static final int MAX_CONNECTIONS_PER_USER = 4;
    public static final long EMITTER_TIMEOUT_MILLIS = 120_000L;
    public static final long HEARTBEAT_INTERVAL_MILLIS = 15_000L;

    private static final int MAX_BUFFERED_EVENTS_PER_RUN = 32;
    private static final int MAX_TRACKED_RUN_STATES = 256;
    private static final long STALE_RUN_BUFFER_TTL_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final String CAPACITY_EXCEEDED_MESSAGE = "实时进度连接已达上限，请稍后或使用轮询查看";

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
    private final Map<Long, Integer> perUserConnections = new ConcurrentHashMap<>();

    private final Set<Subscriber> activeSubscribers = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, RunState> runStates = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    @Autowired
    public AgentRunEventHub() {
        this(MAX_TOTAL_CONNECTIONS, MAX_CONNECTIONS_PER_USER, EMITTER_TIMEOUT_MILLIS,
                HEARTBEAT_INTERVAL_MILLIS, newHeartbeatScheduler(), true, SseEmitter::new);
    }

    AgentRunEventHub(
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
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agent-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 订阅指定运行的实时进度事件流（身份与归属必须在进入本方法前由 Controller + Service 校验）。
     */
    public SseEmitter subscribe(
            Long runId,
            Long userId,
            String roleCode,
            String currentStatus,
            boolean degraded,
            long durationMs,
            String graphId,
            String safeErrorMessage) {
        if (runId == null || runId <= 0 || userId == null) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
        if (closed.get()) {
            throw new BusinessException(503, CAPACITY_EXCEEDED_MESSAGE);
        }

        if (isTerminalStatus(currentStatus)) {
            checkCapacitySnapshot(userId);
            return emitImmediateTerminal(runId, roleCode, currentStatus, degraded, durationMs, graphId, safeErrorMessage);
        }

        acquireConnectionSlot(userId);
        SseEmitter emitter;
        try {
            emitter = emitterFactory.create(emitterTimeoutMillis);
        } catch (RuntimeException ex) {
            releaseConnectionSlot(userId);
            throw ex;
        }

        Subscriber subscriber = new Subscriber(runId, userId, roleCode == null ? "" : roleCode.trim(), emitter);
        activeSubscribers.add(subscriber);
        emitter.onCompletion(() -> unregister(subscriber));
        emitter.onTimeout(() -> {
            unregister(subscriber);
            completeQuietly(emitter);
        });
        emitter.onError(err -> unregister(subscriber));

        List<AgentRunSseEvent> replay;
        boolean replayEndedTerminal = false;
        RunState state = runStates.computeIfAbsent(runId, id -> new RunState());
        synchronized (state) {
            state.lastTouchedNanos = System.nanoTime();
            replay = List.copyOf(state.buffer);
            if (state.terminal) {
                replayEndedTerminal = true;
            } else {
                state.subscribers.add(subscriber);
            }
        }

        for (AgentRunSseEvent buffered : replay) {
            if (!deliver(subscriber, buffered)) {
                return emitter;
            }
            if (buffered.isTerminal()) {
                replayEndedTerminal = true;
            }
        }

        if (replayEndedTerminal) {
            unregister(subscriber);
            completeQuietly(emitter);
        }
        return emitter;
    }

    public void publishAccepted(Long runId, String roleCode, String graphId) {
        publishEvent(runId, AgentRunSseEvent.EVENT_RUN_ACCEPTED, roleCode, graphId,
                AgentRunSseEvent.STAGE_ACCEPTED, "", null, null, null, "", false);
    }

    public void publishStageProgress(Long runId, String roleCode, String graphId,
                                     String stage, String internalNode, Long durationMs) {
        publishEvent(runId, AgentRunSseEvent.EVENT_STAGE_PROGRESS, roleCode, graphId,
                stage, internalNode, null, null, durationMs, "", false);
    }

    public void publishAuthorStarted(Long runId, String roleCode, String graphId, String authorNode) {
        publishEvent(runId, AgentRunSseEvent.EVENT_AUTHOR_STARTED, roleCode, graphId,
                AgentRunSseEvent.STAGE_GENERATING_REPORT, authorNode, null, null, null, "", false, null);
    }

    public void publishDashboardPreview(Long runId, String roleCode, String graphId,
                                        BusinessDashboardView preview) {
        if (preview == null) {
            return;
        }
        publishEvent(runId, AgentRunSseEvent.EVENT_DASHBOARD_PREVIEW, roleCode, graphId,
                AgentRunSseEvent.STAGE_GENERATING_REPORT, "", null, null, null, "", false, preview);
    }

    public void publishCompleted(Long runId, String roleCode, String graphId,
                                 String status, boolean degraded, long durationMs) {
        String normalizedStatus = (status == null || status.isBlank())
                ? (degraded ? "DEGRADED" : "SUCCEEDED")
                : status.trim().toUpperCase(Locale.ROOT);
        publishEvent(runId, AgentRunSseEvent.EVENT_RUN_COMPLETED, roleCode, graphId,
                AgentRunSseEvent.STAGE_COMPLETED, "", normalizedStatus, degraded,
                Math.max(0L, durationMs), "", true);
    }

    public void publishFailed(Long runId, String roleCode, String graphId, String safeErrorMessage) {
        publishEvent(runId, AgentRunSseEvent.EVENT_RUN_FAILED, roleCode, graphId,
                AgentRunSseEvent.STAGE_FAILED, "", "FAILED", false, null,
                safeErrorMessage == null ? "" : safeErrorMessage, true);
    }

    public int activeConnectionCount() {
        synchronized (connectionLock) {
            return totalConnections;
        }
    }

    int trackedRunCount() {
        return runStates.size();
    }

    void sendHeartbeats() {
        try {
            Map<String, Object> payload = Map.of("ts", System.currentTimeMillis());
            for (Subscriber subscriber : List.copyOf(activeSubscribers)) {
                if (subscriber.closed.get()) {
                    continue;
                }
                if (!sendRaw(subscriber, AgentRunSseEvent.EVENT_HEARTBEAT, payload)) {
                    unregister(subscriber);
                    completeQuietly(subscriber.emitter);
                }
            }
            evictStaleRunBuffers();
        } catch (Throwable ex) {
            log.debug("agent_sse_heartbeat_sweep_failed errorType={}", ex.getClass().getSimpleName());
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
        for (Subscriber subscriber : List.copyOf(activeSubscribers)) {
            unregister(subscriber);
            completeQuietly(subscriber.emitter);
        }
        runStates.clear();
        synchronized (connectionLock) {
            totalConnections = 0;
            perUserConnections.clear();
        }
    }

    // ------------------------------------------------------------------
    // Internal dispatch & lifecycle helpers
    // ------------------------------------------------------------------

    private void publishEvent(
            Long runId,
            String eventName,
            String roleCode,
            String graphId,
            String stage,
            String internalNode,
            String status,
            Boolean degraded,
            Long durationMs,
            String message,
            boolean terminal) {
        publishEvent(runId, eventName, roleCode, graphId, stage, internalNode,
                status, degraded, durationMs, message, terminal, null);
    }

    private void publishEvent(
            Long runId,
            String eventName,
            String roleCode,
            String graphId,
            String stage,
            String internalNode,
            String status,
            Boolean degraded,
            Long durationMs,
            String message,
            boolean terminal,
            BusinessDashboardView dashboardPreview) {
        if (runId == null || runId <= 0 || closed.get()) {
            return;
        }
        try {
            RunState state = acquireRunStateForPublish(runId);
            if (state == null) {
                return;
            }
            AgentRunSseEvent event;
            List<Subscriber> targets;
            synchronized (state) {
                if (state.terminal) {
                    return;
                }
                long seq = state.seq.incrementAndGet();
                event = new AgentRunSseEvent(
                        eventName, runId, roleCode, graphId, stage, internalNode,
                        status, degraded, durationMs, message, seq, Instant.now().toString(),
                        dashboardPreview);
                state.lastTouchedNanos = System.nanoTime();
                appendBounded(state.buffer, event);
                targets = List.copyOf(state.subscribers);
                if (terminal) {
                    state.terminal = true;
                    state.subscribers.clear();
                    state.buffer.clear();
                    runStates.remove(runId, state);
                }
            }

            for (Subscriber subscriber : targets) {
                deliver(subscriber, event);
                if (terminal) {
                    unregister(subscriber);
                    completeQuietly(subscriber.emitter);
                }
            }
        } catch (Throwable ex) {
            log.debug("agent_sse_publish_ignored runId={} event={} errorType={}",
                    runId, eventName, ex.getClass().getSimpleName());
        }
    }

    private RunState acquireRunStateForPublish(Long runId) {
        RunState existing = runStates.get(runId);
        if (existing != null) {
            return existing;
        }
        if (runStates.size() >= MAX_TRACKED_RUN_STATES) {
            evictStaleRunBuffers();
            if (runStates.size() >= MAX_TRACKED_RUN_STATES) {
                evictOneIdleRunBuffer();
            }
        }
        return runStates.computeIfAbsent(runId, id -> new RunState());
    }

    private SseEmitter emitImmediateTerminal(
            long runId,
            String roleCode,
            String currentStatus,
            boolean degraded,
            long durationMs,
            String graphId,
            String safeErrorMessage) {
        SseEmitter emitter = emitterFactory.create(emitterTimeoutMillis);
        boolean failed = "FAILED".equalsIgnoreCase(currentStatus);
        String eventName = failed ? AgentRunSseEvent.EVENT_RUN_FAILED : AgentRunSseEvent.EVENT_RUN_COMPLETED;
        String stage = failed ? AgentRunSseEvent.STAGE_FAILED : AgentRunSseEvent.STAGE_COMPLETED;
        String normalizedStatus = currentStatus == null ? "" : currentStatus.trim().toUpperCase(Locale.ROOT);

        AgentRunSseEvent event = new AgentRunSseEvent(
                eventName, runId, roleCode, graphId, stage, "",
                normalizedStatus, degraded, Math.max(0L, durationMs),
                failed ? safeErrorMessage : "", 1L, Instant.now().toString());
        Map<String, Object> payload = AgentRunProgressMapper.toPayload(event, roleCode);
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload));
        } catch (IOException | RuntimeException ex) {
            log.debug("agent_sse_terminal_send_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
        } finally {
            completeQuietly(emitter);
        }
        return emitter;
    }

    private boolean deliver(Subscriber subscriber, AgentRunSseEvent event) {
        Map<String, Object> payload = AgentRunProgressMapper.toPayload(event, subscriber.roleCode);
        if (!sendRaw(subscriber, event.eventName(), payload)) {
            unregister(subscriber);
            completeQuietly(subscriber.emitter);
            return false;
        }
        return true;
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
                log.debug("agent_sse_send_failed runId={} event={} errorType={}",
                        subscriber.runId, eventName, ex.getClass().getSimpleName());
                return false;
            }
        }
    }

    private void checkCapacitySnapshot(Long userId) {
        synchronized (connectionLock) {
            int userCount = perUserConnections.getOrDefault(userId, 0);
            if (totalConnections >= maxTotalConnections || userCount >= maxConnectionsPerUser) {
                throw new BusinessException(503, CAPACITY_EXCEEDED_MESSAGE);
            }
        }
    }

    private void acquireConnectionSlot(Long userId) {
        synchronized (connectionLock) {
            int userCount = perUserConnections.getOrDefault(userId, 0);
            if (totalConnections >= maxTotalConnections || userCount >= maxConnectionsPerUser) {
                throw new BusinessException(503, CAPACITY_EXCEEDED_MESSAGE);
            }
            totalConnections++;
            perUserConnections.put(userId, userCount + 1);
        }
    }

    private void releaseConnectionSlot(Long userId) {
        synchronized (connectionLock) {
            totalConnections = Math.max(0, totalConnections - 1);
            int remaining = perUserConnections.getOrDefault(userId, 0) - 1;
            if (remaining <= 0) {
                perUserConnections.remove(userId);
            } else {
                perUserConnections.put(userId, remaining);
            }
        }
    }

    private void unregister(Subscriber subscriber) {
        if (!subscriber.closed.compareAndSet(false, true)) {
            return;
        }
        activeSubscribers.remove(subscriber);
        RunState state = runStates.get(subscriber.runId);
        if (state != null) {
            synchronized (state) {
                state.subscribers.remove(subscriber);
            }
        }
        releaseConnectionSlot(subscriber.userId);
    }

    private void evictStaleRunBuffers() {
        long now = System.nanoTime();
        for (Map.Entry<Long, RunState> entry : runStates.entrySet()) {
            RunState state = entry.getValue();
            boolean shouldRemove;
            synchronized (state) {
                shouldRemove = state.terminal
                        || (state.subscribers.isEmpty() && now - state.lastTouchedNanos >= STALE_RUN_BUFFER_TTL_NANOS);
            }
            if (shouldRemove) {
                runStates.remove(entry.getKey(), state);
            }
        }
    }

    private void evictOneIdleRunBuffer() {
        Long oldestRunId = null;
        RunState oldestState = null;
        long oldestTime = Long.MAX_VALUE;
        for (Map.Entry<Long, RunState> entry : runStates.entrySet()) {
            RunState state = entry.getValue();
            synchronized (state) {
                if (state.subscribers.isEmpty() && state.lastTouchedNanos < oldestTime) {
                    oldestTime = state.lastTouchedNanos;
                    oldestRunId = entry.getKey();
                    oldestState = state;
                }
            }
        }
        if (oldestRunId != null && oldestState != null) {
            runStates.remove(oldestRunId, oldestState);
        }
    }

    private static void appendBounded(Deque<AgentRunSseEvent> buffer, AgentRunSseEvent event) {
        while (buffer.size() >= MAX_BUFFERED_EVENTS_PER_RUN) {
            buffer.pollFirst();
        }
        buffer.addLast(event);
    }

    private static boolean isTerminalStatus(String status) {
        if (status == null || status.isBlank()) {
            return false;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        return "SUCCEEDED".equals(normalized) || "DEGRADED".equals(normalized) || "FAILED".equals(normalized);
    }

    private static void completeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // Emitter is already terminal or disconnected.
        }
    }

    private static final class RunState {
        private final AtomicLong seq = new AtomicLong(0L);
        private final Deque<AgentRunSseEvent> buffer = new ArrayDeque<>();
        private final Set<Subscriber> subscribers = ConcurrentHashMap.newKeySet();
        private boolean terminal;
        private long lastTouchedNanos = System.nanoTime();
    }

    private static final class Subscriber {
        private final long runId;
        private final long userId;
        private final String roleCode;
        private final SseEmitter emitter;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Object sendLock = new Object();

        private Subscriber(long runId, long userId, String roleCode, SseEmitter emitter) {
            this.runId = runId;
            this.userId = userId;
            this.roleCode = roleCode;
            this.emitter = emitter;
        }
    }
}
