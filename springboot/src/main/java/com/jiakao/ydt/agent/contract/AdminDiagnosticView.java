package com.jiakao.ydt.agent.contract;

import com.jiakao.ydt.dto.observability.AdminAgentRunObservabilityView;

import java.util.List;

/**
 * 管理员专属诊断视图（SPEC-06 FR-06-01 / §6.1 / AC-06-01）。
 *
 * <p>仅允许在 {@code roleCode == "ADMIN"} 时装配，面向非管理员时恒为 {@code null}。
 * 严格不包含 {@code requestJson}、{@code resultJson}、{@code delivery}、{@code modelBaseUrl}、
 * API Key、JWT、SQL 或完整 Prompt/输出。</p>
 */
public record AdminDiagnosticView(
        Long runId,
        String roleCode,
        String agentType,
        String graphId,
        String status,
        boolean degraded,
        String degradedReasonCode,
        String degradedReasonLabel,
        AdminAgentRunObservabilityView.ModelInfo model,
        AdminAgentRunObservabilityView.MetricsInfo metrics,
        List<AdminAgentRunObservabilityView.SpanView> spans,
        boolean spansTruncated,
        List<String> nodeFlow,
        String errorType,
        String errorMessage) {

    public AdminDiagnosticView {
        spans = spans == null ? List.of() : List.copyOf(spans);
        nodeFlow = nodeFlow == null ? List.of() : List.copyOf(nodeFlow);
    }

    public static AdminDiagnosticView from(AdminAgentRunObservabilityView view, List<String> nodeFlow) {
        if (view == null) {
            return null;
        }
        return new AdminDiagnosticView(
                view.runId(),
                view.roleCode(),
                view.agentType(),
                view.graphId(),
                view.status(),
                view.degraded(),
                view.degradedReasonCode(),
                view.degradedReasonLabel(),
                view.model(),
                view.metrics(),
                view.spans(),
                view.spansTruncated(),
                nodeFlow,
                view.errorType(),
                view.errorMessage());
    }
}
