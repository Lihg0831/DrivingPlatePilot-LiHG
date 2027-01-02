package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecord;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Agent 运行状态机服务（SPEC-06 FR-06-05 / T6-5）。
 *
 * <p>管理 {@code RUNNING -> SUCCEEDED/DEGRADED/FAILED} 终态收敛、历史删除、
 * 过期运行回收（含旧 RUNNING 行的 {@code graph_id} 尽力补写）以及指标字段的 schema-lag 降级。</p>
 */
@Slf4j
@Service
public class AgentRunLifecycleService {

    private static final String RUNNING = AgentRunCreationService.RUNNING;
    private static final String FAILED = "FAILED";

    private final BizAiAgentRunMapper mapper;
    private final AiHistoryJsonCodec jsonCodec;
    private final AgentRunTrajectoryWriter trajectoryWriter;

    private volatile boolean graphColumnsAvailable = true;

    public AgentRunLifecycleService(
            BizAiAgentRunMapper mapper,
            AiHistoryJsonCodec jsonCodec,
            AgentRunTrajectoryWriter trajectoryWriter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
        this.trajectoryWriter = Objects.requireNonNull(trajectoryWriter, "trajectoryWriter");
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
        AgentRunMetrics pendingMetrics = AgentRunTrajectoryWriter.consumePendingMetrics();
        complete(user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory, pendingMetrics);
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
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        BizAiAgentRun running = requireRunning(owner, runId);
        AgentRunCreationService.allowedAgentType(owner, running.getAgentType());
        LocalDateTime completedAt = LocalDateTime.now();

        BizAiAgentRun patch = completionPatch(running, completedAt);
        patch.setStatus(degraded ? "DEGRADED" : "SUCCEEDED");
        patch.setDegraded(degraded);
        patch.setResultJson(jsonCodec.writeAgentResult(result, orchestration));
        patch.setToolTraceJson(jsonCodec.writeToolTrace(trace == null ? List.of() : trace));
        patch.setSummary(AgentRunCreationService.nullableBoundedText(summary, 512));
        applyMetrics(patch, metrics);
        TrajectoryRecord trajectoryRecord = trajectoryWriter.applyGraphFields(
                patch, runId, running, graphId, trajectory);
        updateRunningWithMetricsFallback(owner, runId, patch);
        trajectoryWriter.mirrorAfterCommit(trajectoryRecord);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            RuntimeException error,
            List<AiAgentToolTrace> trace) {
        if (error == null) {
            throw new BusinessException("Agent 失败原因不能为空");
        }
        fail(user, runId, error.getClass().getSimpleName(), error.getMessage(), trace, null, null);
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
        AgentRunMetrics pendingMetrics = AgentRunTrajectoryWriter.consumePendingMetrics();
        fail(user, runId, errorType, safeMessage, trace, graphId, trajectory, pendingMetrics);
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
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        BizAiAgentRun running = requireRunning(owner, runId);
        AgentRunCreationService.allowedAgentType(owner, running.getAgentType());
        LocalDateTime completedAt = LocalDateTime.now();

        BizAiAgentRun patch = completionPatch(running, completedAt);
        patch.setStatus(FAILED);
        patch.setDegraded(false);
        patch.setToolTraceJson(jsonCodec.writeToolTrace(trace == null ? List.of() : trace));
        String boundedType = AgentRunCreationService.boundedText(errorType, 64, "AgentFailure")
                .replaceAll("[^A-Za-z0-9_:-]", "_");
        patch.setErrorType(boundedType);
        patch.setErrorMessage(AgentRunCreationService.nullableBoundedText(
                safeMessage == null || safeMessage.isBlank() ? "Agent 执行失败" : safeMessage, 512));
        applyMetrics(patch, metrics);
        TrajectoryRecord trajectoryRecord = trajectoryWriter.applyGraphFields(
                patch, runId, running, graphId, trajectory);
        updateRunningWithMetricsFallback(owner, runId, patch);
        trajectoryWriter.mirrorAfterCommit(trajectoryRecord);
    }

    @Transactional
    public void delete(SecurityUser user, Long runId) {
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        recoverStale(owner);
        if (runId == null) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
        if (isRunning(owner, runId)) {
            throw new BusinessException("本次分析仍在进行中，无法删除");
        }
        if (mapper.delete(new LambdaQueryWrapper<BizAiAgentRun>()
                .eq(BizAiAgentRun::getId, runId)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode())) != 1) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
    }

    void recoverStale(AgentRunCreationService.Owner owner) {
        backfillStaleGraphIds(owner);

        LocalDateTime now = LocalDateTime.now();
        BizAiAgentRun patch = new BizAiAgentRun();
        patch.setStatus(FAILED);
        patch.setDegraded(false);
        patch.setErrorType(AiAgentRunService.FAILURE_INTERRUPTED);
        patch.setErrorMessage(AiAgentRunService.MESSAGE_INTERRUPTED);
        patch.setCompletedAt(now);
        patch.setUpdateTime(now);
        mapper.update(
                patch,
                new LambdaUpdateWrapper<BizAiAgentRun>()
                        .eq(BizAiAgentRun::getUserId, owner.userId())
                        .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                        .eq(BizAiAgentRun::getStatus, RUNNING)
                        .lt(BizAiAgentRun::getExpiresAt, now)
                        .setSql("duration_ms = TIMESTAMPDIFF(MICROSECOND, started_at, NOW(3)) / 1000"));
    }

    private void backfillStaleGraphIds(AgentRunCreationService.Owner owner) {
        if (!graphColumnsAvailable) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        List<BizAiAgentRun> pending;
        try {
            pending = mapper.selectList(
                    new LambdaQueryWrapper<BizAiAgentRun>()
                            .select(BizAiAgentRun::getId, BizAiAgentRun::getRequestJson)
                            .eq(BizAiAgentRun::getUserId, owner.userId())
                            .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                            .eq(BizAiAgentRun::getStatus, RUNNING)
                            .isNull(BizAiAgentRun::getGraphId)
                            .lt(BizAiAgentRun::getExpiresAt, now));
        } catch (BadSqlGrammarException missingGraphColumn) {
            if (!AgentRunCreationService.graphColumnsAbsent(missingGraphColumn)) {
                throw missingGraphColumn;
            }
            graphColumnsAvailable = false;
            log.warn("ai_agent_run_backfill_disabled reason=graph_columns_missing"
                    + " migration=database/migrations/V20260916__agent_graph_trajectory.sql"
                    + " detail={}；补写本次及之后永久跳过（本进程内只探测一次），列表与详情照常返回",
                    missingGraphColumn.getMostSpecificCause().getMessage());
            return;
        }
        if (pending == null || pending.isEmpty()) {
            return;
        }
        Map<String, List<Long>> runIdsByGraph = new LinkedHashMap<>();
        for (BizAiAgentRun row : pending) {
            if (row == null || row.getId() == null) {
                continue;
            }
            String graphId = graphIdOf(row.getRequestJson());
            if (graphId != null) {
                runIdsByGraph.computeIfAbsent(graphId, ignored -> new ArrayList<>()).add(row.getId());
            }
        }
        runIdsByGraph.forEach((graphId, runIds) -> {
            BizAiAgentRun patch = new BizAiAgentRun();
            patch.setGraphId(graphId);
            mapper.update(
                    patch,
                    new LambdaUpdateWrapper<BizAiAgentRun>()
                            .in(BizAiAgentRun::getId, runIds)
                            .eq(BizAiAgentRun::getUserId, owner.userId())
                            .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                            .eq(BizAiAgentRun::getStatus, RUNNING)
                            .isNull(BizAiAgentRun::getGraphId));
        });
    }

    private String graphIdOf(String requestJson) {
        JsonNode tree;
        try {
            tree = jsonCodec.readTree(requestJson, "Agent 历史记录");
        } catch (BusinessException unreadable) {
            return null;
        }
        if (tree == null || !tree.isObject()) {
            return null;
        }
        JsonNode graphId = tree.get("graphId");
        if (graphId == null || !graphId.isTextual() || graphId.asText().isBlank()) {
            return null;
        }
        return graphId.asText().trim();
    }

    private boolean isRunning(AgentRunCreationService.Owner owner, long runId) {
        return mapper.selectOne(AgentRunCreationService.ownerRun(owner, runId)
                .eq(BizAiAgentRun::getStatus, RUNNING)) != null;
    }

    private BizAiAgentRun requireRunning(AgentRunCreationService.Owner owner, long runId) {
        BizAiAgentRun row = mapper.selectOne(AgentRunCreationService.ownerRun(owner, runId)
                .eq(BizAiAgentRun::getStatus, RUNNING));
        if (row == null) {
            throw new BusinessException("Agent 运行不存在或已结束");
        }
        return row;
    }

    private void updateRunningWithMetricsFallback(
            AgentRunCreationService.Owner owner,
            long runId,
            BizAiAgentRun patch) {
        try {
            updateRunning(owner, runId, patch);
        } catch (BadSqlGrammarException missingMetricColumn) {
            if (!hasAnyMetricField(patch) || !AgentRunCreationService.graphColumnsAbsent(missingMetricColumn)) {
                throw missingMetricColumn;
            }
            log.warn("ai_agent_metrics_persist_fallback runId={} reason=metrics_columns_missing detail={}",
                    runId, missingMetricColumn.getMostSpecificCause().getMessage());
            clearMetrics(patch);
            updateRunning(owner, runId, patch);
        }
    }

    private void updateRunning(AgentRunCreationService.Owner owner, long runId, BizAiAgentRun patch) {
        if (mapper.update(
                patch,
                new LambdaUpdateWrapper<BizAiAgentRun>()
                        .eq(BizAiAgentRun::getId, runId)
                        .eq(BizAiAgentRun::getUserId, owner.userId())
                        .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                        .eq(BizAiAgentRun::getStatus, RUNNING)) != 1) {
            throw new BusinessException("Agent 运行不存在或已结束");
        }
    }

    private static void applyMetrics(BizAiAgentRun patch, AgentRunMetrics metrics) {
        if (metrics == null) {
            return;
        }
        patch.setQueueWaitMs(metrics.queueWaitMs());
        patch.setFirstFeedbackMs(metrics.firstFeedbackMs());
        patch.setLlmCalls(metrics.llmCalls());
        patch.setToolCalls(metrics.toolCalls());
        patch.setInputTokens(metrics.inputTokens());
        patch.setOutputTokens(metrics.outputTokens());
        patch.setCachedTokens(metrics.cachedTokens());
        patch.setUsageSource(AgentRunCreationService.boundedNullable(metrics.usageSource(), 16));
        patch.setDegradedReasonCode(AgentRunCreationService.boundedNullable(metrics.degradedReasonCode(), 64));
    }

    private static boolean hasAnyMetricField(BizAiAgentRun patch) {
        return patch.getQueuedAt() != null
                || patch.getQueueWaitMs() != null
                || patch.getFirstFeedbackMs() != null
                || patch.getLlmCalls() != null
                || patch.getToolCalls() != null
                || patch.getInputTokens() != null
                || patch.getOutputTokens() != null
                || patch.getCachedTokens() != null
                || patch.getUsageSource() != null
                || patch.getDegradedReasonCode() != null
                || patch.getLeaseOwner() != null
                || patch.getLeaseHeartbeatAt() != null
                || patch.getLeaseExpiresAt() != null;
    }

    private static void clearMetrics(BizAiAgentRun patch) {
        patch.setQueuedAt(null);
        patch.setQueueWaitMs(null);
        patch.setFirstFeedbackMs(null);
        patch.setLlmCalls(null);
        patch.setToolCalls(null);
        patch.setInputTokens(null);
        patch.setOutputTokens(null);
        patch.setCachedTokens(null);
        patch.setUsageSource(null);
        patch.setDegradedReasonCode(null);
        patch.setLeaseOwner(null);
        patch.setLeaseHeartbeatAt(null);
        patch.setLeaseExpiresAt(null);
    }

    private static BizAiAgentRun completionPatch(BizAiAgentRun running, LocalDateTime completedAt) {
        BizAiAgentRun patch = new BizAiAgentRun();
        patch.setCompletedAt(completedAt);
        patch.setDurationMs(durationMillis(running.getStartedAt(), completedAt));
        patch.setUpdateTime(completedAt);
        return patch;
    }

    private static long durationMillis(LocalDateTime startedAt, LocalDateTime completedAt) {
        if (startedAt == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(startedAt, completedAt).toMillis());
    }
}
