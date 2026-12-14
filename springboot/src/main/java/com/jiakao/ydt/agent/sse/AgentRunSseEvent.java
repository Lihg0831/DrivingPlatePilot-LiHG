package com.jiakao.ydt.agent.sse;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;

import java.time.Instant;
import java.util.Objects;

/**
 * SPEC-04 FR-04-07：单次 Agent 运行的不可变 SSE 内部事件模型。
 *
 * <p>对外写出时必须经过 {@link AgentRunProgressMapper#toPayload(AgentRunSseEvent, String)} 按角色投影：
 * 非管理员严禁暴露 {@code graphId} 与 {@code internalNode}。</p>
 */
public record AgentRunSseEvent(
        String eventName,
        long runId,
        String roleCode,
        String graphId,
        String stage,
        String internalNode,
        String status,
        Boolean degraded,
        Long durationMs,
        String message,
        long seq,
        String at,
        BusinessDashboardView dashboardPreview) {

    public static final String EVENT_RUN_ACCEPTED = "run.accepted";
    public static final String EVENT_STAGE_PROGRESS = "stage.progress";
    public static final String EVENT_DASHBOARD_PREVIEW = "dashboard.preview";
    public static final String EVENT_NODE_STARTED = "node.started";
    public static final String EVENT_NODE_COMPLETED = "node.completed";
    public static final String EVENT_AUTHOR_STARTED = "author.started";
    public static final String EVENT_RUN_COMPLETED = "run.completed";
    public static final String EVENT_RUN_FAILED = "run.failed";
    public static final String EVENT_HEARTBEAT = "heartbeat";

    public static final String STAGE_ACCEPTED = "ACCEPTED";
    public static final String STAGE_COLLECTING_FACTS = "COLLECTING_FACTS";
    public static final String STAGE_KNOWLEDGE_SEARCH = "KNOWLEDGE_SEARCH";
    public static final String STAGE_GENERATING_REPORT = "GENERATING_REPORT";
    public static final String STAGE_VERIFYING = "VERIFYING";
    public static final String STAGE_COMPLETED = "COMPLETED";
    public static final String STAGE_FAILED = "FAILED";

    public AgentRunSseEvent(
            String eventName,
            long runId,
            String roleCode,
            String graphId,
            String stage,
            String internalNode,
            String status,
            Boolean degraded,
            Long durationMs,
            String message,
            long seq,
            String at) {
        this(eventName, runId, roleCode, graphId, stage, internalNode,
                status, degraded, durationMs, message, seq, at, null);
    }

    public AgentRunSseEvent {
        Objects.requireNonNull(eventName, "eventName");
        if (eventName.isBlank()) {
            throw new IllegalArgumentException("eventName 不能为空");
        }
        roleCode = roleCode == null ? "" : roleCode.trim();
        graphId = graphId == null ? "" : graphId.trim();
        stage = stage == null ? "" : stage.trim();
        internalNode = internalNode == null ? "" : internalNode.trim();
        status = status == null ? "" : status.trim();
        message = message == null ? "" : message;
        at = (at == null || at.isBlank()) ? Instant.now().toString() : at.trim();
    }

    public boolean isTerminal() {
        return EVENT_RUN_COMPLETED.equals(eventName) || EVENT_RUN_FAILED.equals(eventName);
    }
}
