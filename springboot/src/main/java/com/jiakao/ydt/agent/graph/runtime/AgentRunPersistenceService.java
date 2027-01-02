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
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.observability.AiObservabilityMetrics;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AiObservabilityMetrics observabilityMetrics;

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

    public void setFinopsServices(FinopsUsageService finopsUsageService, FinopsModelTierRouter finopsModelTierRouter) {
        this.finopsUsageService = finopsUsageService;
        this.finopsModelTierRouter = finopsModelTierRouter;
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
        long durationMs = elapsedMillisSince(runStartNanos);
        recordFinopsUsageSafely(user, runId, roleCode, recorder, metrics, durationMs);
        String finalStatus = degraded ? "DEGRADED" : "SUCCEEDED";
        if (observabilityMetrics != null) {
            String orchestrationTag = orchestration != null && !orchestration.graphId().isBlank()
                    ? orchestration.graphId()
                    : (graphId == null || graphId.isBlank() ? "UNKNOWN" : graphId);
            observabilityMetrics.recordAgentRun(
                    roleCode,
                    orchestrationTag,
                    finalStatus,
                    degraded,
                    durationMs);
            if (metrics != null && metrics.firstFeedbackMs() != null) {
                observabilityMetrics.recordLlmTtft(
                        "ROLE_AGENT_" + (roleCode == null || roleCode.isBlank() ? "UNKNOWN" : roleCode),
                        recorder == null ? "UNKNOWN" : recorder.graphModel(),
                        metrics.firstFeedbackMs());
            }
        }
        publishCompleted(runId, roleCode, graphId,
                finalStatus,
                degraded, durationMs);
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
        long origin = recorder == null ? 0L : recorder.timelineOriginNanos();
        long durationMs = origin == 0L ? 0L : elapsedMillisSince(origin);
        try {
            failRunSafely(user, runId, errorCode, safeMessage, traces, graphId, persistedEvents, metrics);
            recordFinopsUsageSafely(user, runId, roleCode, recorder, metrics, durationMs);
            if (observabilityMetrics != null) {
                String orchestrationTag = (graphId == null || graphId.isBlank()) ? "UNKNOWN" : graphId;
                observabilityMetrics.recordAgentRun(roleCode, orchestrationTag, "FAILED", false, durationMs);
            }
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
            String roleCode = prepared.user() == null ? null : prepared.user().getRoleCode();
            if (observabilityMetrics != null) {
                long durationMs = prepared.enqueuedNanos() != null && prepared.enqueuedNanos() > 0L
                        ? elapsedMillisSince(prepared.enqueuedNanos())
                        : (prepared.queueWaitMs() != null ? Math.max(0L, prepared.queueWaitMs()) : 0L);
                observabilityMetrics.recordAgentRun(roleCode, prepared.graphId(), "INTERRUPTED", false, durationMs);
            }
            publishFailed(prepared.runId(),
                    roleCode,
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

    private void recordFinopsUsageSafely(
            SecurityUser user,
            long runId,
            String roleCode,
            AgentTrajectoryRecorder recorder,
            AgentRunMetrics metrics,
            long fallbackDurationMs) {
        if (finopsUsageService == null || recorder == null) {
            return;
        }
        try {
            String effectiveRole = FinopsFeatureCode.normalizeRole(roleCode);
            String featureCode = FinopsFeatureCode.forRoleAgent(effectiveRole);
            Long userId = user == null ? null : user.getId();
            Long schoolId = user == null ? null : user.getSchoolId();

            record GroupKey(String modelName, String usageSource) {}
            final class GroupAcc {
                long inputTokens;
                long outputTokens;
                long cachedTokens;
                boolean anyCached;
                long durationMs;
                boolean anyRoute;
            }

            Map<GroupKey, GroupAcc> groups = new LinkedHashMap<>();
            List<AgentTrajectoryEvent> events = recorder.events();
            if (events != null) {
                for (AgentTrajectoryEvent event : events) {
                    if (event == null) {
                        continue;
                    }
                    String eventType = event.event();
                    if (!AgentTrajectoryEvent.ROUTE.equals(eventType)
                            && !AgentTrajectoryEvent.MODEL.equals(eventType)) {
                        continue;
                    }
                    String modelName = (event.model() == null || event.model().isBlank())
                            ? (recorder.graphModel() == null || recorder.graphModel().isBlank()
                                    ? "default" : recorder.graphModel())
                            : event.model().trim();
                    String usageSource = normalizeUsageSource(event.usageSource());
                    GroupAcc acc = groups.computeIfAbsent(
                            new GroupKey(modelName, usageSource), ignored -> new GroupAcc());
                    acc.inputTokens += Math.max(0L, event.promptTokens());
                    acc.outputTokens += Math.max(0L, event.completionTokens());
                    if (event.cachedTokens() != null) {
                        acc.cachedTokens += Math.max(0L, event.cachedTokens());
                        acc.anyCached = true;
                    }
                    acc.durationMs += Math.max(0L, event.durationMs());
                    if (AgentTrajectoryEvent.ROUTE.equals(eventType)) {
                        acc.anyRoute = true;
                    }
                }
            }

            if (!groups.isEmpty()) {
                for (Map.Entry<GroupKey, GroupAcc> entry : groups.entrySet()) {
                    GroupKey key = entry.getKey();
                    GroupAcc acc = entry.getValue();
                    String tierLevel = resolveTierLevel(key.modelName(), featureCode, acc.anyRoute);
                    boolean routed = isRoutedModel(key.modelName(), recorder.graphModel(), acc.anyRoute);
                    finopsUsageService.recordCall(
                            effectiveRole,
                            userId,
                            schoolId,
                            featureCode,
                            runId > 0 ? runId : null,
                            inferProviderType(key.modelName()),
                            key.modelName(),
                            tierLevel,
                            routed,
                            acc.inputTokens,
                            acc.outputTokens,
                            acc.anyCached ? acc.cachedTokens : null,
                            key.usageSource(),
                            acc.durationMs > 0 ? acc.durationMs : fallbackDurationMs);
                }
                return;
            }

            if (metrics != null && metrics.llmCalls() != null && metrics.llmCalls() > 0) {
                long inTok = metrics.inputTokens() == null ? 0L : Math.max(0L, metrics.inputTokens());
                long outTok = metrics.outputTokens() == null ? 0L : Math.max(0L, metrics.outputTokens());
                if (inTok > 0L || outTok > 0L) {
                    String modelName = recorder.graphModel() == null || recorder.graphModel().isBlank()
                            ? "default" : recorder.graphModel();
                    String tierLevel = resolveTierLevel(modelName, featureCode, false);
                    finopsUsageService.recordCall(
                            effectiveRole,
                            userId,
                            schoolId,
                            featureCode,
                            runId > 0 ? runId : null,
                            inferProviderType(modelName),
                            modelName,
                            tierLevel,
                            false,
                            inTok,
                            outTok,
                            metrics.cachedTokens(),
                            normalizeUsageSource(metrics.usageSource()),
                            fallbackDurationMs);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("ai_agent_finops_record_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
        }
    }

    private String resolveTierLevel(String modelName, String featureCode, boolean anyRoute) {
        if (anyRoute && FinopsModelTierRouter.isGeminiModelName(modelName)) {
            return FinopsTierLevel.LIGHT.name();
        }
        if (finopsModelTierRouter != null) {
            return finopsModelTierRouter.inferTierFromModelName(modelName, featureCode).name();
        }
        return FinopsFeatureCode.defaultTierFor(featureCode).name();
    }

    private boolean isRoutedModel(String modelName, String graphModel, boolean anyRoute) {
        if (finopsModelTierRouter == null || !finopsModelTierRouter.isTieringActive()) {
            return false;
        }
        if (graphModel != null && !graphModel.isBlank() && !Objects.equals(modelName, graphModel)) {
            return true;
        }
        return FinopsModelTierRouter.isGeminiModelName(modelName) && (anyRoute || finopsModelTierRouter.isTieringActive());
    }

    private static String inferProviderType(String modelName) {
        if (FinopsModelTierRouter.isGeminiModelName(modelName)) {
            return "OPENAI_COMPATIBLE";
        }
        if (modelName != null && modelName.toLowerCase(Locale.ROOT).contains("qwen")) {
            return "DASHSCOPE_NATIVE";
        }
        return "OPENAI_COMPATIBLE";
    }

    private static String normalizeUsageSource(String raw) {
        if (raw == null || raw.isBlank()) {
            return FinopsUsageService.USAGE_ESTIMATE;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (FinopsUsageService.USAGE_PROVIDER.equals(upper)
                || FinopsUsageService.USAGE_ESTIMATE.equals(upper)
                || FinopsUsageService.USAGE_MIXED.equals(upper)) {
            return upper;
        }
        return FinopsUsageService.USAGE_ESTIMATE;
    }

    private static boolean isTrajectoryPersistenceError(BusinessException ex) {
        String msg = ex.getMessage();
        return msg != null && msg.contains("Agent 轨迹");
    }

    private static long elapsedMillisSince(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
