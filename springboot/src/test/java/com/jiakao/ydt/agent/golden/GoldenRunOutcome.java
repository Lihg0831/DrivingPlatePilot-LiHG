package com.jiakao.ydt.agent.golden;

import java.util.List;

/**
 * 黄金评测单条用例的执行结果快照（供 {@link GoldenEvaluator} 离线/在线统一评测）。
 */
public record GoldenRunOutcome(
        String caseId,
        String role,
        String category,
        long runId,
        String status,
        boolean degraded,
        boolean noData,
        boolean rejected,
        boolean unauthorizedRejected,
        String inputSummary,
        String deliveryText,
        String summaryText,
        String errorType,
        String errorMessage,
        long durationMs,
        List<Long> expertDurationsMs,
        Long finalAuthorDurationMs,
        Long firstFeedbackMs,
        int llmCalls,
        int toolCalls,
        long inputTokens,
        long outputTokens,
        Long cachedTokens,
        String usageSource) {

    public GoldenRunOutcome {
        expertDurationsMs = expertDurationsMs == null ? List.of() : List.copyOf(expertDurationsMs);
        inputSummary = inputSummary == null ? "" : inputSummary;
        deliveryText = deliveryText == null ? "" : deliveryText;
        summaryText = summaryText == null ? "" : summaryText;
        errorType = errorType == null ? "" : errorType;
        errorMessage = errorMessage == null ? "" : errorMessage;
    }

    public long totalTokens() {
        return Math.max(0L, inputTokens) + Math.max(0L, outputTokens);
    }
}
