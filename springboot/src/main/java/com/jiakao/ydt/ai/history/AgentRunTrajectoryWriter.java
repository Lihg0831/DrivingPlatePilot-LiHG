package com.jiakao.ydt.ai.history;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecord;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.entity.BizAiAgentRun;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;

/**
 * Agent 轨迹与运行指标写入协作者（SPEC-06 FR-06-05 / T6-5）。
 *
 * <p>负责将脱敏后的 {@link AgentTrajectoryEvent} 编码写入终态补丁，
 * 并在事务提交后镜像到非事务性 sink（JSONL / 轮次日志），同时维护线程绑定的待写指标上下文。</p>
 */
@Component
public class AgentRunTrajectoryWriter {

    private static final int MAX_GRAPH_ID_CHARS = 64;
    private static final ThreadLocal<AgentRunMetrics> PENDING_METRICS = new ThreadLocal<>();

    private final TrajectoryRecorder trajectoryRecorder;

    public AgentRunTrajectoryWriter(TrajectoryRecorder trajectoryRecorder) {
        this.trajectoryRecorder = Objects.requireNonNull(trajectoryRecorder, "trajectoryRecorder");
    }

    public static AgentRunMetrics currentPendingMetrics() {
        return PENDING_METRICS.get();
    }

    public static AgentRunMetrics consumePendingMetrics() {
        AgentRunMetrics metrics = PENDING_METRICS.get();
        PENDING_METRICS.remove();
        return metrics;
    }

    public static void withPendingMetrics(AgentRunMetrics metrics, Runnable action) {
        Objects.requireNonNull(action, "action");
        AgentRunMetrics previous = PENDING_METRICS.get();
        if (metrics == null) {
            PENDING_METRICS.remove();
        } else {
            PENDING_METRICS.set(metrics);
        }
        try {
            action.run();
        } finally {
            if (previous == null) {
                PENDING_METRICS.remove();
            } else {
                PENDING_METRICS.set(previous);
            }
        }
    }

    /**
     * 将图 ID 与脱敏轨迹编码写入终态补丁（{@code null} 表示调用方不提供，不覆盖已有列值）。
     */
    public TrajectoryRecord applyGraphFields(
            BizAiAgentRun patch,
            long runId,
            BizAiAgentRun running,
            String graphId,
            List<AgentTrajectoryEvent> trajectory) {
        Objects.requireNonNull(patch, "patch");
        Objects.requireNonNull(running, "running");
        String resolvedGraphId = boundedGraphId(graphId);
        patch.setGraphId(resolvedGraphId);
        if (trajectory == null) {
            return null;
        }
        String recordGraphId = resolvedGraphId != null ? resolvedGraphId : running.getGraphId();
        TrajectoryRecord record = new TrajectoryRecord(
                runId,
                recordGraphId == null ? "" : recordGraphId,
                running.getRoleCode(),
                running.getAgentType(),
                patch.getStatus(),
                Boolean.TRUE.equals(patch.getDegraded()),
                trajectory);
        String payload = trajectoryRecorder.encode(record);
        if (payload != null && !payload.isEmpty()) {
            patch.setTrajectoryJson(payload);
        }
        return record;
    }

    /**
     * 非事务性 sink 的写入时机：终态 {@code UPDATE} 提交之后；无事务同步时立即写入。
     */
    public void mirrorAfterCommit(TrajectoryRecord trajectory) {
        if (trajectory == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    trajectoryRecorder.mirror(trajectory);
                }
            });
            return;
        }
        trajectoryRecorder.mirror(trajectory);
    }

    public static String boundedGraphId(String graphId) {
        String normalized = normalizeWhitespace(graphId);
        if (normalized.isEmpty()) {
            return null;
        }
        return normalized.length() <= MAX_GRAPH_ID_CHARS
                ? normalized : normalized.substring(0, MAX_GRAPH_ID_CHARS);
    }

    static String normalizeWhitespace(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
    }
}
