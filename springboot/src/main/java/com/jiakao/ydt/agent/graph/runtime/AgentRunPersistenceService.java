package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * Agent 运行终态持久化与 SSE 终态事件发布服务（SPEC-06 FR-06-05 / §10 / T6-5）。
 *
 * <p>集中负责持久化 Span 记录、观测指标快照采集、{@code completeRunSafely}/{@code failRunSafely}
 * （含轨迹编码失败降级为 {@code null} 轨迹重放兜底）、异步放弃收尾以及 SSE 终态唤醒。</p>
 */
@Slf4j
@Service
public class AgentRunPersistenceService {

    private final AiAgentRunService runService;
    private final AgentRunEventHub eventHub;

    @Autowired
    public AgentRunPersistenceService(
            AiAgentRunService runService,
            ObjectProvider<AgentRunEventHub> eventHub) {
        this(runService, eventHub == null ? null : eventHub.getIfAvailable());
    }

    public AgentRunPersistenceService(AiAgentRunService runService, AgentRunEventHub eventHub) {
        this.runService = Objects.requireNonNull(runService, "runService");
        this.eventHub = eventHub;
    }

    public boolean isRunning(SecurityUser user, long runId) {
        return user != null && runId > 0 && runService.isRunning(user, runId);
    }

    public void persistSuccess(
            SecurityUser user,
            long runId,
            String roleCode,
            String graphId,
            Object result,
            List<AiAgentToolTrace> traces,
            boolean degraded,
            String summary,
            AgentOrchestration orchestration,
            AgentTrajectoryRecorder recorder,
            String degradedReasonCode,
            long runStartNanos) {
        persistSuccess(user, runId, roleCode, graphId, result, traces, degraded, summary,
                orchestration, recorder, degradedReasonCode, runStartNanos, "持久化运行结果");
    }

    public void persistSuccess(
            SecurityUser user,
            long runId,
            String roleCode,
            String graphId,
            Object result,
            List<AiAgentToolTrace> traces,
            boolean degraded,
            String summary,
            AgentOrchestration orchestration,
            AgentTrajectoryRecorder recorder,
            String degradedReasonCode,
            long runStartNanos,
            String spanSummary) {
        String effectiveSpanSummary = (spanSummary == null || spanSummary.isBlank()) ? "持久化运行结果" : spanSummary;
        AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", effectiveSpanSummary);
        recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", effectiveSpanSummary);
        AgentRunMetrics metrics = collectMetricsSafely(runId, recorder, degraded, degradedReasonCode);
        List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
        completeRunSafely(user, runId, result, traces, degraded, summary, graphId, orchestration, persistedEvents, metrics);
        publishCompleted(runId, roleCode, graphId,
                degraded ? "DEGRADED" : "SUCCEEDED",
                degraded, elapsedMillisSince(runStartNanos));
    }

    public void persistFailure(
            SecurityUser user,
            long runId,
            String roleCode,
            String graphId,
            AgentTrajectoryRecorder recorder,
            ClassifiedFailure classified,
            List<AiAgentToolTrace> traces) {
        AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化失败状态");
        recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化失败状态");
        String errorCode = classified == null ? AgentGraphExecutionService.CODE_AGENT_FAILURE : classified.runErrorCode();
        String safeMessage = classified == null || classified.userMessage().isBlank()
                ? "Agent 执行失败" : classified.userMessage();
        AgentRunMetrics metrics = collectMetricsSafely(runId, recorder, true, errorCode);
        List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
        try {
            failRunSafely(user, runId, errorCode, safeMessage, traces, graphId, persistedEvents, metrics);
        } finally {
            publishFailed(runId, roleCode, graphId, safeMessage);
        }
    }

    public void abandon(AgentGraphExecutionService.Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        try {
            runService.fail(prepared.user(), prepared.runId(),
                    AiAgentRunService.FAILURE_INTERRUPTED, AiAgentRunService.MESSAGE_INTERRUPTED,
                    List.of(), prepared.graphId(), null);
        } finally {
            publishFailed(prepared.runId(),
                    prepared.user() == null ? null : prepared.user().getRoleCode(),
                    prepared.graphId(), AiAgentRunService.MESSAGE_INTERRUPTED);
        }
    }

    public void completeRunSafely(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory,
            AgentRunMetrics metrics) {
        try {
            AiAgentRunService.withPendingMetrics(metrics, () -> runService.complete(
                    user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory));
        } catch (BusinessException ex) {
            if (trajectory != null && isTrajectoryPersistenceError(ex)) {
                log.warn("ai_agent_trajectory_persist_fallback runId={} reason=trajectory_encode_failed", runId);
                AiAgentRunService.withPendingMetrics(metrics, () -> runService.complete(
                        user, runId, result, trace, degraded, summary, graphId, orchestration, null));
                return;
            }
            throw ex;
        }
    }

    public void failRunSafely(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace,
            String graphId,
            List<AgentTrajectoryEvent> trajectory,
            AgentRunMetrics metrics) {
        try {
            AiAgentRunService.withPendingMetrics(metrics, () -> runService.fail(
                    user, runId, errorType, safeMessage, trace, graphId, trajectory));
        } catch (BusinessException ex) {
            if (trajectory != null && isTrajectoryPersistenceError(ex)) {
                log.warn("ai_agent_trajectory_persist_fallback runId={} reason=trajectory_encode_failed", runId);
                AiAgentRunService.withPendingMetrics(metrics, () -> runService.fail(
                        user, runId, errorType, safeMessage, trace, graphId, null));
                return;
            }
            throw ex;
        }
    }

    public AgentRunMetrics collectMetricsSafely(
            long runId, AgentTrajectoryRecorder recorder, boolean degraded, String rawReasonCode) {
        try {
            return recorder.metricsSnapshot(degraded, rawReasonCode);
        } catch (RuntimeException ex) {
            log.warn("ai_agent_metrics_collection_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
            return null;
        }
    }

    public List<AgentTrajectoryEvent> persistedEventsSafely(long runId, AgentTrajectoryRecorder recorder) {
        try {
            return recorder.persistedEvents();
        } catch (RuntimeException ex) {
            log.warn("ai_agent_trajectory_collection_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
            return null;
        }
    }

    public void publishCompleted(
            long runId, String roleCode, String graphId, String status, boolean degraded, long durationMs) {
        if (eventHub != null) {
            eventHub.publishCompleted(runId, roleCode, graphId, status, degraded, durationMs);
        }
    }

    public void publishFailed(long runId, String roleCode, String graphId, String safeMessage) {
        if (eventHub != null) {
            eventHub.publishFailed(runId, roleCode, graphId, safeMessage);
        }
    }

    private static boolean isTrajectoryPersistenceError(BusinessException ex) {
        String msg = ex.getMessage();
        return msg != null && msg.contains("Agent 轨迹");
    }

    private static long elapsedMillisSince(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
