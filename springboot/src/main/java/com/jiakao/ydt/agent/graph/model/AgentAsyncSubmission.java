package com.jiakao.ydt.agent.graph.model;

import java.util.Objects;

/**
 * 一次<strong>已受理</strong>的异步图运行的对外句柄（设计 §8.4 的异步提交响应形状）。
 *
 * <p>它在运行记录已经落库（{@code RUNNING}）之后、任务真正执行之前产生，因此字段只有三样：
 * 运行 ID、固定状态 {@value #STATUS_RUNNING}、以及服务端选定的图 ID。结果、交付物与轨迹一律
 * 通过运行详情读取，绝不在这里复制一份。</p>
 *
 * <p><b>不是幂等键</b>：每次提交都是独立运行记录，本记录不会被复用或合并
 * （设计 §9.2"不做请求内容幂等合并"）。</p>
 *
 * @param runId   运行记录 ID（{@code biz_ai_agent_run.id}）
 * @param status  受理时的状态，永远是 {@value #STATUS_RUNNING}
 * @param graphId 服务端选定的图 ID
 */
public record AgentAsyncSubmission(long runId, String status, String graphId) {

    /** 受理即运行中；终态只能通过运行详情读到。 */
    public static final String STATUS_RUNNING = "RUNNING";

    /** 只带运行 ID 与图 ID 的便利构造器（状态固定为 {@value #STATUS_RUNNING}）。 */
    public AgentAsyncSubmission(long runId, String graphId) {
        this(runId, STATUS_RUNNING, graphId);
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
