package com.jiakao.ydt.agent.graph.runtime;

import java.time.Duration;

/**
 * 一次模型调用在拿到 provider 回复之前就用光了运行剩余 deadline（设计 §12.1）。
 *
 * <p>{@code TracedChatModel} 在<strong>调用前</strong>按
 * {@code min(25s, 剩余预算 × 0.6)} 计算本次 timeout；若算出的额度低于
 * {@link com.jiakao.ydt.agent.graph.model.AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT}
 * （1 秒，即剩余预算低于 {@code ≈1667ms}），就直接以本异常失败、<strong>完全不联系 provider</strong>——
 * 宁可拒绝一次负担不起的调用，也不要开始一次完不成的生成，更不把整份预算孤注一掷地交给一个专家
 * （§12.1 末段：预算不足时优先保证 final author 的一次完整生成）。</p>
 *
 * <p><b>信息边界</b>：只带结构化数值与节点名，<em>不带</em> prompt 原文、模型输出或任何敏感文本；
 * Task 9 的降级映射把本异常归类成 {@code DEGRADED} 出口，并据此写 {@code guardrail_state}。</p>
 */
public class DeadlineExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String graphId;
    private final String agent;
    private final Duration remaining;
    private final Duration minimumViableTimeout;
    private final Duration granted;
    private final boolean timedOut;

    /** 预算不足、调用**未被发起**：算出的额度低于最小可用额度。 */
    public DeadlineExceededException(String graphId,
                                     String agent,
                                     Duration remaining,
                                     Duration minimumViableTimeout) {
        this(graphId, agent, remaining, minimumViableTimeout, Duration.ZERO, false);
    }

    private DeadlineExceededException(String graphId, String agent, Duration remaining,
                                      Duration minimumViableTimeout, Duration granted, boolean timedOut) {
        super(timedOut
                // 2026-09-18：两种失败必须能分开。此前"provider 慢、授出的额度用尽"与"预算不足、
                // 根本不发起"抛的是同一个类型、同一条文案（且 remaining 还是**授出之前**的旧值），
                // 于是排障时会把一次 25 秒超时误读成"剩余 69 秒却拿不到额度"——自相矛盾的数字。
                ? "图 " + graphId + " 的节点 " + agent + " 的模型调用超过了本次授出的 "
                        + granted.toMillis() + "ms 等待窗口（provider 未在窗口内返回；"
                        + "该调用按已消耗处理）"
                : "图 " + graphId + " 的节点 " + agent + " 在剩余 " + remaining.toMillis()
                        + "ms 时未能获得一次可用模型调用额度（最小可用额度 "
                        + minimumViableTimeout.toMillis() + "ms）");
        this.graphId = graphId;
        this.agent = agent;
        this.remaining = remaining;
        this.minimumViableTimeout = minimumViableTimeout;
        this.granted = granted;
        this.timedOut = timedOut;
    }

    /**
     * "授出的等待窗口用尽"这一种失败（{@link com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker}
     * 在超时后抛出）。
     *
     * @param granted 本次授出的等待窗口（{@code min(25s, 剩余 × 0.6)}）
     */
    public static DeadlineExceededException callTimedOut(String graphId, String agent,
                                                        Duration granted, Duration remaining) {
        return new DeadlineExceededException(graphId, agent, remaining, granted, granted, true);
    }

    public String graphId() {
        return graphId;
    }

    public String agent() {
        return agent;
    }

    /** 决策时刻的剩余预算（{@code timedOut} 时它是**授出之前**的值）。 */
    public Duration remaining() {
        return remaining;
    }

    /** 本次授出的等待窗口；只有 {@link #timedOut()} 为真时有意义。 */
    public Duration granted() {
        return granted;
    }

    /** {@code true} = provider 没在授出的窗口内返回；{@code false} = 预算不足、调用未被发起。 */
    public boolean timedOut() {
        return timedOut;
    }

    /**
     * 被击穿的最小可用额度：低于它的调用根本不允许开始
     * （{@link com.jiakao.ydt.agent.graph.model.AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT}）。
     */
    public Duration minimumViableTimeout() {
        return minimumViableTimeout;
    }
}
