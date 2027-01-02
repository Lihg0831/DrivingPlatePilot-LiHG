package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalogBuilders;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedReportComposer;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.school.SchoolAuthorPromptV2;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * School L2 execution strategy (supports v2 coach quality monitoring and v1 fallback).
 */
public final class SchoolL2PipelineStrategy implements RoleL2ExecutionStrategy {

    private static final Set<String> SCHOOL_V2_DOMAIN_CONSTANTS = Set.of(
            "3.5", "4", "4.0", "12", "14", "18", "30", "40", "90", "100");

    private final L2AuthorInvocationSupport support;
    private final SchoolCoachQualityCollector schoolQualityCollector;
    private final SchoolCoachMonitorEngine schoolMonitorEngine;
    private final FactGroundedReportComposer factGroundedReportComposer;

    public SchoolL2PipelineStrategy(
            L2AuthorInvocationSupport support,
            SchoolCoachQualityCollector schoolQualityCollector,
            SchoolCoachMonitorEngine schoolMonitorEngine,
            FactGroundedReportComposer factGroundedReportComposer) {
        this.support = support;
        this.schoolQualityCollector = schoolQualityCollector;
        this.schoolMonitorEngine = schoolMonitorEngine;
        this.factGroundedReportComposer = factGroundedReportComposer;
    }

    @Override
    public boolean supports(RoleAgentType agentType) {
        return agentType == RoleAgentType.SCHOOL_OPERATION;
    }

    @Override
    public L2GraphExecutionPipeline.L2Outcome execute(RoleExecutionContext ctx) {
        if (support.properties().getGraph() != null
                && support.properties().getGraph().isSchoolV2Enabled()
                && schoolQualityCollector != null) {
            return executeV2(ctx);
        }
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
        return support.executeRoleV1AfterFacts(
                ctx, periodDays, focus, finalAuthor, snapshot, bundle, baseline, Set.of(), Set.of());
    }

    private L2GraphExecutionPipeline.L2Outcome executeV2(RoleExecutionContext ctx) {
        int periodDays = ctx.request().periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : ctx.request().periodDays();
        String roleCode = ctx.definition().roleCode();
        String focus = ctx.request().input() == null ? "" : ctx.request().input();
        LocalDateTime effectiveCutoff = ctx.factCutoffAt() == null ? LocalDateTime.now() : ctx.factCutoffAt();

        support.publishStage(ctx.runId(), roleCode, ctx.definition().graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "school_v2_facts", null);
        AgentTrajectoryRecorder.SpanHandle factSpan = ctx.recorder().beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, "school_v2_facts", "school_coach_quality", "驾校教练多维质量事实采集");
        SchoolCoachQualityFacts.Snapshot collected;
        try {
            collected = schoolQualityCollector.collectForSchool(
                    ctx.roleScope().schoolId(), periodDays, effectiveCutoff);
            ctx.recorder().endSpan(factSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "",
                    "采集本校在职教练 " + (collected == null ? 0 : collected.coaches().size()) + " 名多维事实");
        } catch (RuntimeException ex) {
            ctx.recorder().endSpan(factSpan, AgentTrajectoryEvent.SPAN_FAILED, "FACT_COLLECT", "驾校教练事实采集失败");
            throw ex;
        }

        final SchoolCoachQualityFacts.Snapshot snapshot = collected != null
                ? collected
                : new SchoolCoachQualityFacts.Snapshot(
                        ctx.roleScope().schoolId(), periodDays, effectiveCutoff, List.of(), 0, Map.of());
        SchoolCoachMonitorEngine.MonitorReport report = schoolMonitorEngine.evaluate(snapshot, ctx.analysisType());
        RoleAgentFactBundle factBundle = buildSchoolV2FactBundle(ctx.analysisType(), snapshot, report);
        AgentGraphDefinition.Expert finalAuthor = L2AuthorInvocationSupport.finalAuthorOf(ctx.definition());

        if (snapshot.isEmpty()) {
            String noDataMarkdown = L2FallbackTextCatalog.schoolV2NoDataMarkdown(snapshot.unassignedStudentCount());
            BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleSchoolV2(
                    snapshot, report, ctx.analysisType(), "", List.of());
            RoleAgentAnalysisResponse baseline = support.roleResultAssembler().assemble(
                    ctx.runId(), ctx.roleScope(), ctx.analysisType(), factBundle, List.of());
            AgentOrchestration orch = new AgentOrchestration(
                    ctx.definition().graphId(), roleCode, 0, 0, 0L, 0L, 0L,
                    finalAuthor.name(), "", false, "");
            AgentGraphResult graphResult = new AgentGraphResult(
                    ctx.definition().graphId(), AgentGraphResult.STATUS_COMPLETED,
                    noDataMarkdown, orch, ctx.recorder().events());
            AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                    graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");
            RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                    baseline.runId(), baseline.agentType(), baseline.analysisType(), "NO_DATA", false,
                    baseline.scopeLabel(), baseline.generatedAt(), dashboard.statusBadge().headline(),
                    List.of(), baseline.recommendations(), null, baseline.dataCaveats(), List.of(),
                    baseline.steps(), baseline.situation(), baseline.facts(), baseline.coverage(),
                    baseline.warnings(), noDataMarkdown, orch, dashboard);
            return new L2GraphExecutionPipeline.L2Outcome(graphResult, assembly, factBundle, null, response, null);
        }

        RoleAgentAnalysisResponse baseline = support.roleResultAssembler().assemble(
                ctx.runId(), ctx.roleScope(), ctx.analysisType(), factBundle, List.of());
        support.publishDashboardPreview(ctx.runId(), roleCode, ctx.definition().graphId(),
                support.businessDashboardAssembler().assembleSchoolV2(
                        snapshot, report, ctx.analysisType(), "", List.of()));

        L2AuthorInvocationSupport.AuthorOutcome authorOutcome;
        if (support.isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forSchool(ctx.analysisType(), snapshot, report, focus);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = support.factGroundedPromptFactory().buildPrompt(
                    catalog, focus, ctx.roleScope().scopeLabel(), List.of(), "");
            authorOutcome = support.invokeFactGroundedAuthor(
                    ctx.runId(), ctx.definition(), finalAuthor, roleCode, catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeSchoolV2(snapshot, report, catalog, sanitized),
                    ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());
        } else {
            ToolResultProjector.DistilledFacts distilled = support.toolResultProjector().projectSchoolV2Facts(
                    snapshot, report, ctx.analysisType());
            boolean structuredMode = support.isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(ctx.definition().graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildSchoolV2AuthorPrompt(
                    structuredMode, focus, effectiveCutoff, ctx.roleScope().scopeLabel(), distilled);

            List<String> reviewSnippetCitations = snapshot.coaches().stream()
                    .filter(Objects::nonNull)
                    .flatMap(c -> c.recentLowStarSnippets().stream())
                    .filter(s -> s != null && !s.isBlank())
                    .distinct()
                    .toList();
            RoleAgentNarrativeVerifier.KnowledgeEvidence schoolReviewEvidence = reviewSnippetCitations.isEmpty()
                    ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                    : new RoleAgentNarrativeVerifier.KnowledgeEvidence(reviewSnippetCitations);

            authorOutcome = support.invokeAuthorWithPrompt(
                    ctx.runId(), ctx.definition(), finalAuthor, roleCode, structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, schoolReviewEvidence, periodDays,
                    Set.of(), SCHOOL_V2_DOMAIN_CONSTANTS,
                    () -> L2FallbackTextCatalog.schoolV2FallbackMarkdown(snapshot, report),
                    ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());
        }

        boolean anyDegraded = authorOutcome.degraded();
        BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleSchoolV2(
                snapshot, report, ctx.analysisType(), authorOutcome.headline(), authorOutcome.plainActions());

        String summary = !authorOutcome.headline().isBlank()
                ? authorOutcome.headline() : dashboard.statusBadge().headline();
        String resultState = anyDegraded ? "PARTIAL" : "ANALYZED";

        RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                baseline.runId(),
                baseline.agentType(),
                baseline.analysisType(),
                resultState,
                anyDegraded,
                baseline.scopeLabel(),
                baseline.generatedAt(),
                summary,
                baseline.priorities(),
                baseline.recommendations(),
                null,
                baseline.dataCaveats(),
                baseline.sources(),
                baseline.steps(),
                baseline.situation(),
                baseline.facts(),
                baseline.coverage(),
                baseline.warnings(),
                authorOutcome.delivery(),
                authorOutcome.graphResult().orchestration(),
                dashboard);

        String reasonCode = L2AuthorInvocationSupport.resolveReasonCode(anyDegraded, authorOutcome, false, false);
        return new L2GraphExecutionPipeline.L2Outcome(
                authorOutcome.graphResult(), authorOutcome.assembly(), factBundle, null, response, reasonCode);
    }

    private StablePrefixPromptBuilder.StablePrefixPrompt buildSchoolV2AuthorPrompt(
            boolean structuredMode,
            String focus,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled) {
        String jsonSchema = structuredMode
                ? StructuredAuthorContract.jsonSchemaInstruction(
                        StructuredAuthorContract.SCHOOL_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)
                : "";
        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());
        return support.promptBuilder().build(new StablePrefixPromptBuilder.BuildRequest(
                StructuredAuthorContract.CONTRACT_V2,
                SchoolAuthorPromptV2.SYSTEM_PROMPT,
                List.of(
                        "仅逐字引用服务端事实中的教练姓名、评价星级、差评数量、在训学员数、停滞学员数、培训次数与学时、同科复考学员数及通过率；",
                        "严禁虚构不存在的教练或自行计算求和/均值/百分比；",
                        "所有督导与整改建议保持管理指导口吻，严禁声称系统已自动修改数据库或执行审批写操作；",
                        "涉及多位教练时用 Markdown 列表逐条换行，末节以中文句末标点收尾。"),
                jsonSchema,
                focus == null || focus.isBlank() ? "全面评估本校教练评价、学员数量、学员进度与同科复考情况" : focus,
                "本次分析范围内",
                factCutoffAt == null ? "" : factCutoffAt.toString(),
                scopeNote,
                factsMap,
                "",
                ""));
    }

    private RoleAgentFactBundle buildSchoolV2FactBundle(
            RoleAgentAnalysisType analysisType,
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report) {
        LocalDateTime asOf = snapshot.dataAsOf();
        List<RoleAgentFactRows.CoachLoadRow> loads = new ArrayList<>();
        List<RoleAgentFactRows.CoachReviewRow> reviews = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();

        aggregates.add(new RoleAgentFactRows.AggregateRow("school_total_coaches", "COUNT", report.totalCoaches(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_high_alert_coaches", "COUNT", report.highCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_medium_alert_coaches", "COUNT", report.mediumCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_normal_coaches", "COUNT", report.normalCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_alert_coaches", "COUNT", report.alertCoachCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_active_students", "COUNT", report.totalActiveStudents(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_unassigned_students", "COUNT", snapshot.unassignedStudentCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_repeat_exam_students", "COUNT", report.totalRepeatExamStudents(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_low_rating_coaches", "COUNT", report.lowRatingCoachCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_repeat_exam_coaches", "COUNT", report.repeatExamCoachCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_low_student_coaches", "COUNT", report.lowStudentCoachCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("school_overload_coaches", "COUNT", report.overloadCoachCount(), asOf));
        if (report.schoolAverageStars() != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "school_avg_stars",
                    BigDecimal.valueOf(report.schoolAverageStars()).stripTrailingZeros().toPlainString(), 1, asOf));
        }
        snapshot.enrollmentStatusCounts().forEach((st, cnt) -> {
            if (st != null && cnt != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow("enrollment_status", st, cnt, asOf));
            }
        });

        for (SchoolCoachQualityFacts.CoachPortrait c : snapshot.coaches()) {
            loads.add(new RoleAgentFactRows.CoachLoadRow(
                    c.coachId(), c.displayName(), c.activeStudentCount(),
                    c.upcomingAppointmentCount(), c.recent14dTrainingCount(), asOf));
            BigDecimal avgStars = c.averageCoachStars() == null ? null : BigDecimal.valueOf(c.averageCoachStars());
            BigDecimal recStars = c.recentAverageCoachStars() == null
                    ? null : BigDecimal.valueOf(c.recentAverageCoachStars());
            reviews.add(new RoleAgentFactRows.CoachReviewRow(
                    c.coachId(), c.displayName(), c.reviewCount(), avgStars, recStars, asOf));

            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_total_students", String.valueOf(c.totalStudentCount()), c.totalStudentCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_graduated_students", String.valueOf(c.graduatedStudentCount()), c.graduatedStudentCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_stalled_students", String.valueOf(c.stalledStudentCount()), c.stalledStudentCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_low_star_reviews", String.valueOf(c.lowStarReviewCount()), c.lowStarReviewCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_repeat_exam_students", String.valueOf(c.repeatExamStudentCount()), c.repeatExamStudentCount(), asOf));
            if (c.activeStudentCount() > 0 && c.stalledStudentCount() > 0) {
                int pct = (int) Math.round(c.stalledRatio() * 100.0);
                aggregates.add(new RoleAgentFactRows.AggregateRow("coach_stalled_pct", pct + "%", c.stalledStudentCount(), asOf));
            }
            for (SchoolCoachQualityFacts.SubjectRepeatSummary rs : c.repeatSubjectBreakdown()) {
                aggregates.add(new RoleAgentFactRows.AggregateRow("coach_repeat_subject", rs.examSubject(), rs.studentCount(), asOf));
            }
            if (c.recent14dTrainingHours() > 0) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_training_hours_14d",
                        BigDecimal.valueOf(c.recent14dTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (c.realExamPassRate() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_real_exam_pass_rate",
                        BigDecimal.valueOf(c.realExamPassRate()).stripTrailingZeros().toPlainString() + "%",
                        c.realExamTotalCount(), asOf));
                aggregates.add(new RoleAgentFactRows.AggregateRow("coach_real_exam_pass_count", "PASSED", c.realExamPassCount(), asOf));
            }
            if (c.theoryAverageScore() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_theory_avg_score",
                        BigDecimal.valueOf(c.theoryAverageScore()).stripTrailingZeros().toPlainString(),
                        c.theoryMockAttempts(), asOf));
            }
            if (c.theoryPassRate() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_theory_pass_rate",
                        BigDecimal.valueOf(c.theoryPassRate()).stripTrailingZeros().toPlainString() + "%",
                        c.theoryMockAttempts(), asOf));
            }
        }
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "school_exam_status_present", "FAILED", report.totalRepeatExamStudents(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "school_exam_status_present", "PASSED", 0, asOf));

        return new RoleAgentFactBundle(
                analysisType == null ? RoleAgentAnalysisType.OPERATIONS_PULSE : analysisType,
                List.of(), loads, aggregates, List.of(), reviews, List.of(), asOf);
    }
}
