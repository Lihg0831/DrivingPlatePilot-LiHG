package com.jiakao.ydt.agent.observability;

import java.time.LocalDateTime;

/**
 * 一次 Agent 运行的终端聚合观测指标（SPEC-03 T3-1 / T3-3, FR-03-02, FR-03-03）。
 *
 * <p>历史行或未采集字段保持 {@code null}，绝不伪造 {@code 0}（如阻塞运行的 {@code firstFeedbackMs}
 * 或 provider 未上报时的 {@code cachedTokens}）。</p>
 */
public record AgentRunMetrics(
        LocalDateTime queuedAt,
        Long queueWaitMs,
        Long firstFeedbackMs,
        Integer llmCalls,
        Integer toolCalls,
        Long inputTokens,
        Long outputTokens,
        Long cachedTokens,
        String usageSource,
        String degradedReasonCode) {

    public static AgentRunMetrics empty() {
        return new AgentRunMetrics(null, null, null, null, null, null, null, null, null, null);
    }

    public AgentRunMetrics withQueuedAt(LocalDateTime queuedAtValue) {
        return new AgentRunMetrics(
                queuedAtValue, queueWaitMs, firstFeedbackMs, llmCalls, toolCalls,
                inputTokens, outputTokens, cachedTokens, usageSource, degradedReasonCode);
    }
}
