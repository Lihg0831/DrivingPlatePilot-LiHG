package com.jiakao.ydt.dto.observability;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理员专属 Agent 运行观测诊断视图（SPEC-03 FR-03-03, FR-03-08, AC-03-07）。
 *
 * <p>严格脱敏与隔离：绝不包含 {@code requestJson}、{@code resultJson}、{@code delivery}、
 * {@code modelBaseUrl}、{@code title}、{@code summary}、API Key、JWT、SQL 或完整 Prompt/输出。</p>
 */
public record AdminAgentRunObservabilityView(
        Long runId,
        String roleCode,
        String agentType,
        String graphId,
        String status,
        boolean degraded,
        String degradedReasonCode,
        String degradedReasonLabel,
        ModelInfo model,
        MetricsInfo metrics,
        List<SpanView> spans,
        boolean spansTruncated,
        String errorType,
        String errorMessage) {

    public AdminAgentRunObservabilityView {
        spans = spans == null ? List.of() : List.copyOf(spans);
    }

    public record ModelInfo(
            String modelName,
            String configSource,
            String scopeCode,
            Integer globalRevision,
            Integer roleRevision) {
    }

    public record MetricsInfo(
            LocalDateTime queuedAt,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            Long queueWaitMs,
            Long firstFeedbackMs,
            Long durationMs,
            Integer llmCalls,
            Integer toolCalls,
            Long inputTokens,
            Long outputTokens,
            Long cachedTokens,
            String usageSource) {
    }

    public record SpanView(
            int seq,
            String spanId,
            String parentSpanId,
            String spanType,
            String event,
            String agent,
            String status,
            Long startedAtMs,
            long durationMs,
            int turn,
            int llmCallIndex,
            int promptTokens,
            int completionTokens,
            String usageSource,
            String toolName,
            String errorCategory,
            String summary,
            boolean degraded) {
    }
}
