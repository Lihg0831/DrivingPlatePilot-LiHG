package com.jiakao.ydt.agent.contract;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.dto.AiSource;

import java.util.List;
import java.util.Locale;

/**
 * 四角色统一内部双层结果契约（SPEC-06 FR-06-01 / §6.1 / AC-06-01）。
 *
 * <p>正式区隔「业务通俗视图」（{@link BusinessDashboardView}，面向全部四角色）
 * 与「管理员诊断视图」（{@link AdminDiagnosticView}，仅 {@code ADMIN} 装配）。
 * 紧凑构造器在结构上强制：当 {@code !"ADMIN".equalsIgnoreCase(roleCode)} 时，
 * {@code adminDiagnostics} 恒为 {@code null}。</p>
 */
public record AgentAnalysisOutcome(
        long runId,
        String roleCode,
        String agentType,
        String graphId,
        OutcomeState state,
        BusinessDashboardView dashboard,
        Delivery delivery,
        FactView facts,
        List<String> caveats,
        AdminDiagnosticView adminDiagnostics,
        FailureView failure) {

    public AgentAnalysisOutcome {
        roleCode = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        agentType = agentType == null ? "" : agentType.trim();
        graphId = graphId == null ? "" : graphId.trim();
        state = state == null ? OutcomeState.SUCCEEDED : state;
        delivery = delivery == null ? Delivery.emptyDelivery() : delivery;
        facts = facts == null ? FactView.empty() : facts;
        caveats = caveats == null ? List.of() : List.copyOf(caveats);
        if (!"ADMIN".equalsIgnoreCase(roleCode)) {
            adminDiagnostics = null;
        }
    }

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(roleCode);
    }

    public boolean isDegraded() {
        return state == OutcomeState.DEGRADED;
    }

    public boolean isNoData() {
        return state == OutcomeState.NO_DATA;
    }

    public boolean isFailed() {
        return state == OutcomeState.FAILED;
    }

    /**
     * 交付物视图（短摘要与完整 Markdown 正文）。
     */
    public record Delivery(
            String summary,
            String markdown,
            boolean empty) {

        public Delivery {
            summary = summary == null ? "" : summary;
            markdown = markdown == null ? "" : markdown;
        }

        public static Delivery of(String summary, String markdown) {
            String safeSummary = summary == null ? "" : summary;
            String safeMarkdown = markdown == null ? "" : markdown;
            return new Delivery(safeSummary, safeMarkdown, safeMarkdown.isBlank() && safeSummary.isBlank());
        }

        public static Delivery emptyDelivery() {
            return new Delivery("", "", true);
        }
    }

    /**
     * 服务端只读事实投影视图（保留学员无 {@code analysisType} 的业务差异）。
     */
    public record FactView(
            String analysisType,
            RoleAgentPublicFacts publicFacts,
            RoleAgentCoverage coverage,
            List<AiSource> sources,
            List<String> warnings) {

        public FactView {
            analysisType = analysisType == null ? "" : analysisType;
            publicFacts = publicFacts == null ? RoleAgentPublicFacts.empty() : publicFacts;
            coverage = coverage == null ? RoleAgentCoverage.empty() : coverage;
            sources = sources == null ? List.of() : List.copyOf(sources);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public static FactView empty() {
            return new FactView("", RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(), List.of(), List.of());
        }
    }
}
