package com.jiakao.ydt.ai.history;

import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.trajectory.DatabaseTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Agent 运行记录门面服务（SPEC-06 FR-06-05 / T6-5）。
 *
 * <p>保留既有全部公开契约、事务边界与静态上下文入口，底层职责已拆分至
 * {@link AgentRunCreationService}、{@link AgentRunQueryService}、
 * {@link AgentRunLifecycleService} 与 {@link AgentRunTrajectoryWriter}。</p>
 */
@Service
public class AiAgentRunService {

    /** 运行状态的公开闭集（{@link #list} 的可选 {@code status} 过滤只接受这四个）。 */
    public static final Set<String> STATUSES =
            Set.of("RUNNING", "SUCCEEDED", "DEGRADED", "FAILED");

    /** "服务中断导致没跑成"的稳定 {@code error_type}。 */
    public static final String FAILURE_INTERRUPTED = "Interrupted";

    /** 与 {@link #FAILURE_INTERRUPTED} 配套的固定文案（绝不回显内部异常文本）。 */
    public static final String MESSAGE_INTERRUPTED = "Agent 运行超时或服务中断";

    /** 缺省的 stale 宽限：{@code expires_at = started_at + 运行预算 + 本值}。 */
    public static final long DEFAULT_STALE_GRACE_MILLIS = 60_000L;

    private final AgentRunCreationService creationService;
    private final AgentRunQueryService queryService;
    private final AgentRunLifecycleService lifecycleService;

    @Autowired
    public AiAgentRunService(
            AgentRunCreationService creationService,
            AgentRunQueryService queryService,
            AgentRunLifecycleService lifecycleService,
            AgentRunTrajectoryWriter trajectoryWriter) {
        this.creationService = Objects.requireNonNull(creationService, "creationService");
        this.queryService = Objects.requireNonNull(queryService, "queryService");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService");
        Objects.requireNonNull(trajectoryWriter, "trajectoryWriter");
    }

    /**
     * 生产/单测兼容构造器（Task 13 形状）：按单测传入的 {@link TrajectoryRecorder} 构造内部协作者。
     */
    public AiAgentRunService(
            BizAiAgentRunMapper mapper,
            AiHistoryJsonCodec jsonCodec,
            TrajectoryRecorder trajectoryRecorder) {
        Objects.requireNonNull(mapper, "mapper");
        Objects.requireNonNull(jsonCodec, "jsonCodec");
        Objects.requireNonNull(trajectoryRecorder, "trajectoryRecorder");
        AgentRunTrajectoryWriter writer = new AgentRunTrajectoryWriter(trajectoryRecorder);
        AgentRunLifecycleService lifecycle = new AgentRunLifecycleService(mapper, jsonCodec, writer);
        this.creationService = new AgentRunCreationService(mapper, jsonCodec);
        this.lifecycleService = lifecycle;
        this.queryService = new AgentRunQueryService(
                mapper, jsonCodec, lifecycle, new AgentObservabilityService(mapper, jsonCodec));
    }

    /**
     * 兼容构造器（Task 12 的形状）：使用缺省轨迹策略（数据库 sink 开、JSONL sink 关）。
     */
    public AiAgentRunService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec jsonCodec) {
        this(mapper, jsonCodec, new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph().getTrajectory(), jsonCodec, null, null));
    }

    public static <T> T withPendingQueuedAt(LocalDateTime queuedAt, Supplier<T> action) {
        return AgentRunCreationService.withPendingQueuedAt(queuedAt, action);
    }

    public static AgentRunMetrics currentPendingMetrics() {
        return AgentRunTrajectoryWriter.currentPendingMetrics();
    }

    public static void withPendingMetrics(AgentRunMetrics metrics, Runnable action) {
        AgentRunTrajectoryWriter.withPendingMetrics(metrics, action);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis) {
        return creationService.start(user, agentType, title, request, maxExecutionMillis);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis) {
        return creationService.start(
                user, agentType, title, request, maxExecutionMillis, staleGraceMillis);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId) {
        return creationService.start(
                user, agentType, title, request, maxExecutionMillis, staleGraceMillis, graphId);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId,
            AgentModelRunPin modelPin) {
        return creationService.start(
                user, agentType, title, request, maxExecutionMillis, staleGraceMillis, graphId, modelPin);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId,
            AgentModelRunPin modelPin,
            LocalDateTime queuedAt) {
        return creationService.start(
                user, agentType, title, request, maxExecutionMillis, staleGraceMillis,
                graphId, modelPin, queuedAt);
    }

    public boolean isRunning(SecurityUser user, long runId) {
        return queryService.isRunning(user, runId);
    }

    @Transactional
    public void complete(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary) {
        lifecycleService.complete(user, runId, result, trace, degraded, summary, null, null, null);
    }

    @Transactional
    public void complete(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory) {
        lifecycleService.complete(
                user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory);
    }

    @Transactional
    public void complete(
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
        lifecycleService.complete(
                user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory, metrics);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            RuntimeException error,
            List<AiAgentToolTrace> trace) {
        lifecycleService.fail(user, runId, error, trace);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace) {
        lifecycleService.fail(user, runId, errorType, safeMessage, trace, null, null);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace,
            String graphId,
            List<AgentTrajectoryEvent> trajectory) {
        lifecycleService.fail(user, runId, errorType, safeMessage, trace, graphId, trajectory);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace,
            String graphId,
            List<AgentTrajectoryEvent> trajectory,
            AgentRunMetrics metrics) {
        lifecycleService.fail(
                user, runId, errorType, safeMessage, trace, graphId, trajectory, metrics);
    }

    @Transactional
    public AiAgentRunListResponse list(
            SecurityUser user,
            String agentType,
            int page,
            int pageSize) {
        return queryService.list(user, agentType, page, pageSize, null);
    }

    @Transactional
    public AiAgentRunListResponse list(
            SecurityUser user,
            String agentType,
            int page,
            int pageSize,
            String status) {
        return queryService.list(user, agentType, page, pageSize, status);
    }

    @Transactional
    public AiAgentRunDetail detail(SecurityUser user, Long runId) {
        return queryService.detail(user, runId);
    }

    @Transactional
    public void delete(SecurityUser user, Long runId) {
        lifecycleService.delete(user, runId);
    }
}
