package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalogBuilders;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedReportComposer;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Admin governance L2 execution strategy (fact-grounded v2 and v1 fallback; aggregate-only, zero PII).
 */
public final class AdminL2PipelineStrategy implements RoleL2ExecutionStrategy {

    private static final Set<String> ADMIN_META_CONSTANTS = Set.of("7", "14", "30", "60", "90");
    private static final Pattern PLAIN_GOAL_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

    private final L2AuthorInvocationSupport support;
    private final AdminGovernanceMonitorEngine adminMonitorEngine;
    private final FactGroundedReportComposer factGroundedReportComposer;

    public AdminL2PipelineStrategy(
            L2AuthorInvocationSupport support,
            AdminGovernanceMonitorEngine adminMonitorEngine,
            FactGroundedReportComposer factGroundedReportComposer) {
        this.support = support;
        this.adminMonitorEngine = adminMonitorEngine;
        this.factGroundedReportComposer = factGroundedReportComposer;
    }

    @Override
    public boolean supports(RoleAgentType agentType) {
        return agentType == RoleAgentType.ADMIN_GOVERNANCE;
    }

    @Override
    public L2GraphExecutionPipeline.L2Outcome execute(RoleExecutionContext ctx) {
        int periodDays = ctx.request().periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : ctx.request().periodDays();
        String focus = ctx.request().input() == null ? "" : ctx.request().input();

        DeterministicFactSnapshot.RoleFactsSnapshot snapshot = support.collectRoleFactsSnapshot(ctx, periodDays);
        RoleAgentFactBundle bundle = snapshot.bundle();
        if (FactGate.hasNoUsableFacts(ctx.roleScope(), bundle)) {
            return support.buildRoleNoDataOutcome(ctx, bundle, snapshot);
        }

        RoleAgentAnalysisResponse baseline = support.roleResultAssembler().assemble(
                ctx.runId(), ctx.roleScope(), ctx.analysisType(), bundle, snapshot.steps());
        AgentGraphDefinition.Expert finalAuthor = L2AuthorInvocationSupport.finalAuthorOf(ctx.definition());

        if (support.isAdminV2Enabled() && support.isFactGroundedEnabled()) {
            return executeV2FactGrounded(ctx, focus, periodDays, finalAuthor, snapshot, bundle, baseline);
        }

        return support.executeRoleV1AfterFacts(
                ctx, periodDays, focus, finalAuthor, snapshot, bundle, baseline,
                buildAdminDataAllowedNumbers(focus, periodDays),
                buildAdminMetaAllowedNumbers(focus, periodDays));
    }

    private L2GraphExecutionPipeline.L2Outcome executeV2FactGrounded(
            RoleExecutionContext ctx,
            String focus,
            int periodDays,
            AgentGraphDefinition.Expert finalAuthor,
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot,
            RoleAgentFactBundle bundle,
            RoleAgentAnalysisResponse baseline) {
        String roleCode = ctx.definition().roleCode();
        AdminGovernanceReport adminReport = adminMonitorEngine.evaluate(ctx.analysisType(), bundle, periodDays);
        support.publishDashboardPreview(ctx.runId(), roleCode, ctx.definition().graphId(),
                support.businessDashboardAssembler().assembleAdminV2(
                        ctx.analysisType(), bundle, adminReport, "", List.of()));

        FactCatalog catalog = FactCatalogBuilders.forAdmin(ctx.analysisType(), bundle, adminReport, focus);
        StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = support.factGroundedPromptFactory().buildPrompt(
                catalog, focus, ctx.roleScope().scopeLabel(), List.of(), "");

        L2AuthorInvocationSupport.AuthorOutcome authorOutcome = support.invokeFactGroundedAuthor(
                ctx.runId(), ctx.definition(), finalAuthor, roleCode, catalog, fgPrompt,
                sanitized -> factGroundedReportComposer.composeAdmin(
                        ctx.analysisType(), bundle, adminReport, catalog, sanitized),
                ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());

        boolean anyDegraded = snapshot.degraded() || authorOutcome.degraded();
        BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleAdminV2(
                ctx.analysisType(), bundle, adminReport, authorOutcome.headline(), authorOutcome.plainActions());

        String summary = !authorOutcome.headline().isBlank()
                ? authorOutcome.headline() : dashboard.statusBadge().headline();
        String resultState = anyDegraded && "ANALYZED".equals(baseline.resultState())
                ? "PARTIAL" : baseline.resultState();
        List<String> caveats = L2AuthorInvocationSupport.mergeCaveats(baseline.dataCaveats(), snapshot.degraded());

        RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                baseline.runId(),
                baseline.agentType(),
                baseline.analysisType(),
                resultState,
                baseline.degraded() || anyDegraded,
                baseline.scopeLabel(),
                baseline.generatedAt(),
                summary,
                baseline.priorities(),
                baseline.recommendations(),
                null,
                caveats,
                baseline.sources(),
                baseline.steps(),
                baseline.situation(),
                baseline.facts(),
                baseline.coverage(),
                baseline.warnings(),
                authorOutcome.delivery(),
                authorOutcome.graphResult().orchestration(),
                dashboard);

        String reasonCode = L2AuthorInvocationSupport.resolveReasonCode(
                anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2GraphExecutionPipeline.L2Outcome(
                authorOutcome.graphResult(), authorOutcome.assembly(), bundle, null, response, reasonCode);
    }

    private static Set<String> buildAdminDataAllowedNumbers(String focus, int periodDays) {
        LinkedHashSet<String> allowed = new LinkedHashSet<>();
        allowed.add(String.valueOf(periodDays));
        if (focus != null && !focus.isBlank()) {
            Matcher m = PLAIN_GOAL_NUMBER.matcher(focus);
            while (m.find()) {
                allowed.add(m.group());
            }
        }
        return Set.copyOf(allowed);
    }

    private static Set<String> buildAdminMetaAllowedNumbers(String focus, int periodDays) {
        LinkedHashSet<String> allowed = new LinkedHashSet<>(ADMIN_META_CONSTANTS);
        allowed.addAll(buildAdminDataAllowedNumbers(focus, periodDays));
        return Set.copyOf(allowed);
    }
}
