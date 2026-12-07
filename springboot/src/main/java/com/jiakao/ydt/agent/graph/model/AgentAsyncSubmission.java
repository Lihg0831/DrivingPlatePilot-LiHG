package com.jiakao.ydt.agent.graph.model;

import java.util.Objects;

/**
 * 一次<strong>已受理</strong>的异步图运行的对外句柄（设计 §8.4 的异步提交响应形状）。
 *
 * <p>SPEC-02A FR-2A-10：短窗去重命中仍处于 {@code RUNNING} 的已有运行时，
 * 返回已有 {@code runId} 并显式标记 {@code deduplicated = true}。</p>
 *
 * @param runId        运行记录 ID（{@code biz_ai_agent_run.id}）
 * @param status       受理时的状态，永远是 {@value #STATUS_RUNNING}
 * @param graphId      服务端选定的图 ID
 * @param deduplicated 是否命中短窗去重并返回已有运行
 */
public record AgentAsyncSubmission(long runId, String status, String graphId, boolean deduplicated) {

    /** 受理即运行中；终态只能通过运行详情读到。 */
    public static final String STATUS_RUNNING = "RUNNING";

    /** 只带运行 ID 与图 ID 的便利构造器（状态固定为 {@value #STATUS_RUNNING}，deduplicated=false）。 */
    public AgentAsyncSubmission(long runId, String graphId) {
        this(runId, STATUS_RUNNING, graphId, false);
    }

    /** 三参兼容构造器（deduplicated=false）。 */
    public AgentAsyncSubmission(long runId, String status, String graphId) {
        this(runId, status, graphId, false);
    }

    public AgentAsyncSubmission {
        if (runId <= 0) {
            throw new IllegalArgumentException("异步提交的 runId 必须为正数，实际为 " + runId);
        }
        Objects.requireNonNull(graphId, "graphId");
        if (graphId.isBlank()) {
            throw new IllegalArgumentException("异步提交必须带上服务端选定的图 ID");
        }
        status = status == null || status.isBlank() ? STATUS_RUNNING : status;
    }
}
