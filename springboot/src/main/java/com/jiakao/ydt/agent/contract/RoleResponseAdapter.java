package com.jiakao.ydt.agent.contract;

import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 教练 / 驾校 / 管理员角色端兼容响应适配器（SPEC-06 §6.2, T6-1）。
 *
 * <p>只做字段映射，不重新计算任何服务端事实；保持 {@link RoleAgentAnalysisResponse}
 * 对外 JSON 形状 100% 不变，且绝不在公开角色分析响应中透出 {@code adminDiagnostics}。</p>
 */
@Component
public class RoleResponseAdapter {

    public record Context(
            String analysisType,
            String resultState,
            String scopeLabel,
            LocalDateTime generatedAt,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> actions,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation,
            AgentOrchestration orchestration,
            boolean baselineDegraded) {

        public Context {
            priorities = priorities == null ? List.of() : List.copyOf(priorities);
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    public RoleAgentAnalysisResponse adapt(AgentAnalysisOutcome outcome, Context context) {
        return toRoleAgentAnalysisResponse(outcome, context);
    }

    public static RoleAgentAnalysisResponse toRoleAgentAnalysisResponse(
            AgentAnalysisOutcome outcome,
            RoleAgentAnalysisResponse baseline,
            AgentOrchestration orchestration) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(baseline, "baseline");
        return toRoleAgentAnalysisResponse(
                outcome,
                new Context(
                        baseline.analysisType(),
                        baseline.resultState(),
                        baseline.scopeLabel(),
                        baseline.generatedAt(),
                        baseline.priorities(),
                        baseline.recommendations(),
                        null,
                        baseline.steps(),
                        baseline.situation(),
                        orchestration != null ? orchestration : baseline.orchestration(),
                        baseline.degraded()));
    }

    public static RoleAgentAnalysisResponse toRoleAgentAnalysisResponse(
            AgentAnalysisOutcome outcome,
            Context context) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(context, "context");

        boolean degraded = outcome.isDegraded() || outcome.isFailed() || context.baselineDegraded();
        String resultState = resolveResultState(outcome.state(), context.resultState(), degraded);
        String analysisType = !outcome.facts().analysisType().isBlank()
                ? outcome.facts().analysisType() : context.analysisType();
        String summary = resolveSummary(outcome);
        List<String> caveats = outcome.caveats();
        List<String> warnings = outcome.facts().warnings().isEmpty() ? caveats : outcome.facts().warnings();
        Long runId = outcome.runId() > 0 ? outcome.runId() : null;

        return new RoleAgentAnalysisResponse(
                runId,
                outcome.agentType(),
                analysisType,
                resultState,
                degraded,
                context.scopeLabel(),
                context.generatedAt(),
                summary,
                context.priorities(),
                context.recommendations(),
                context.actions(),
                caveats,
                outcome.facts().sources(),
                context.steps(),
                context.situation(),
                outcome.facts().publicFacts(),
                outcome.facts().coverage(),
                warnings,
                outcome.delivery().markdown(),
                context.orchestration(),
                outcome.dashboard());
    }

    private static String resolveResultState(OutcomeState state, String baseState, boolean degraded) {
        if (state == OutcomeState.NO_DATA) {
            return degraded ? "PARTIAL" : "NO_DATA";
        }
        if (state == OutcomeState.FAILED) {
            if (baseState != null && !baseState.isBlank() && !"ANALYZED".equals(baseState)) {
                return baseState;
            }
            return "FAILED";
        }
        if (degraded) {
            if (baseState == null || baseState.isBlank()
                    || "ANALYZED".equals(baseState) || "NO_DATA".equals(baseState)) {
                return "PARTIAL";
            }
            return baseState;
        }
        return (baseState == null || baseState.isBlank()) ? "ANALYZED" : baseState;
    }

    private static String resolveSummary(AgentAnalysisOutcome outcome) {
        if (!outcome.delivery().summary().isBlank()) {
            return outcome.delivery().summary();
        }
        if (outcome.dashboard() != null
                && outcome.dashboard().statusBadge() != null
                && !outcome.dashboard().statusBadge().headline().isBlank()) {
            return outcome.dashboard().statusBadge().headline();
        }
        return "";
    }
}
