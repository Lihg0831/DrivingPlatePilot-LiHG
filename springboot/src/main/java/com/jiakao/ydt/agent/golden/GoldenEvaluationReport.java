package com.jiakao.ydt.agent.golden;

import java.util.List;
import java.util.Map;

/**
 * 黄金集评测汇总报告（序列化输出为 {@code summary.json} 并渲染 {@code report.md}）。
 */
public record GoldenEvaluationReport(
        String datasetVersion,
        String mode,
        int concurrency,
        String realModelStatus,
        String realModelReason,
        int totalCases,
        Map<String, Integer> roleCounts,
        int evaluatedNonUnauthorizedCases,
        int passedCases,
        int failedCases,
        double factConsistencyRate,
        double sectionCompletenessRate,
        double degradationRate,
        double emptyStateAccuracy,
        int unauthorizedPassCount,
        LatencySummary latency,
        TokenSummary providerTokens,
        TokenSummary estimateTokens,
        FirstFeedbackSummary firstFeedback,
        Map<String, Object> resourceMetrics,
        List<CaseEvaluation> caseResults) {

    public boolean overallPassed() {
        return failedCases == 0 && unauthorizedPassCount == 0 && totalCases > 0;
    }

    public record LatencyMetric(
            int sampleSize,
            Long p50Ms,
            Long p95Ms,
            String statusLabel) {
    }

    public record LatencySummary(
            LatencyMetric endToEnd,
            LatencyMetric finalAuthor,
            LatencyMetric expert) {
    }

    public record TokenSummary(
            int successfulTaskCount,
            Double avgInputTokens,
            Double avgOutputTokens,
            Double avgCachedTokens,
            Double avgTotalTokens,
            Double avgLlmCalls,
            Double avgToolCalls) {
    }

    public record FirstFeedbackSummary(
            int sampleSize,
            Long medianMs,
            Double meanMs,
            String statusLabel) {
    }

    public record CaseEvaluation(
            String id,
            String role,
            String category,
            long runId,
            String status,
            boolean passed,
            List<String> failureReasons,
            String inputSummary,
            long durationMs) {
    }
}
