package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;

import java.util.Objects;

/**
 * 图运行触发了 §12.1 的某一条护栏（轮次 / 模型调用 / token / 预算）。
 *
 * <p>它是<strong>受控的执行信号</strong>，不是错误出口：节点动作与条件边动作在每一次
 * route/model/tool 步骤之前检查护栏，触发时抛出本异常让图立刻停住，由同一条动作路径返回
 * “去 finalize”的状态更新（条件边动作）或直接携带护栏状态返回（节点动作）。</p>
 *
 * <p>无论走哪条路，{@code AgentGraphRegistry} 都把它映射成显式的
 * {@code DEGRADED} 结果，而<strong>绝不</strong>回退到旧的
 * {@code Planner}/{@code Executor}/{@code Replanner} 编排（不变式 §13.1）。</p>
 *
 * <p><b>信息边界</b>：只带护栏名、节点名与已脱敏的原因文本，不含 prompt、模型输出或任何凭据。</p>
 */
public class GuardrailTripException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String graphId;
    private final String guardrail;
    private final String agent;
    private final String reason;

    public GuardrailTripException(String graphId, String guardrail, String agent, String reason) {
        super("图 " + graphId + " 触发护栏 " + guardrail + "（节点 " + agent + "）: "
                + (reason == null || reason.isBlank() ? "<empty>" : reason));
        this.graphId = Objects.requireNonNull(graphId, "graphId");
        this.guardrail = Objects.requireNonNull(guardrail, "guardrail");
        this.agent = Objects.requireNonNull(agent, "agent");
        this.reason = reason == null ? "" : reason;
    }

    public String graphId() {
        return graphId;
    }

    /** 触发的护栏名：{@code maxRounds}/{@code maxLlmCalls}/{@code maxTotalTokens}/{@code maxDeadline}。 */
    public String guardrail() {
        return guardrail;
    }

    /** 触发点所属节点名。 */
    public String agent() {
        return agent;
    }

    /** 已脱敏的触发原因。 */
    public String reason() {
        return reason;
    }

    /**
     * 便捷工厂：把一次 {@link DeadlineExceededException} 归一成同一形状的护栏出口。
     */
    public static GuardrailTripException budgetExhausted(DeadlineExceededException failure) {
        Objects.requireNonNull(failure, "failure");
        return new GuardrailTripException(failure.graphId(), AgentGraphGuardrail.MAX_DEADLINE,
                failure.agent(), "运行预算不足（剩余 " + failure.remaining().toMillis()
                        + "ms 低于最小可用额度 "
                        + AgentGraphRunContext.MINIMUM_VIABLE_TIMEOUT.toMillis() + "ms）");
    }
}
