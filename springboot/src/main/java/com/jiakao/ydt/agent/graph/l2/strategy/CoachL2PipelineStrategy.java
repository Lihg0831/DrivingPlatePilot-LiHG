package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.coach.CoachAuthorPromptV2;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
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
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Coach L2 execution strategy (supports v2 panoramic monitoring and v1 fallback).
 */
public final class CoachL2PipelineStrategy implements RoleL2ExecutionStrategy {

    private static final Set<String> COACH_V2_DOMAIN_CONSTANTS = Set.of(
            "7", "14", "30", "85", "90", "100");

    private final L2AuthorInvocationSupport support;
    private final CoachStudentDetailCollector coachDetailCollector;
    private final CoachStudentMonitorEngine coachMonitorEngine;
    private final FactGroundedReportComposer factGroundedReportComposer;

    public CoachL2PipelineStrategy(
            L2AuthorInvocationSupport support,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            FactGroundedReportComposer factGroundedReportComposer) {
        this.support = support;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine;
        this.factGroundedReportComposer = factGroundedReportComposer;
    }

    @Override
    public boolean supports(RoleAgentType agentType) {
        return agentType == RoleAgentType.COACH_TEACHING;
    }

    @Override
    public L2GraphExecutionPipeline.L2Outcome execute(RoleExecutionContext ctx) {
        if (support.properties().getGraph() != null
                && support.properties().getGraph().isCoachV2Enabled()
                && coachDetailCollector != null) {
            return executeV2(ctx);
        }
        int periodDays = ctx.request().periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : ctx.request().periodDays();
        String focus = ctx.request().input() == null ? "" : ctx.request().input();
        DeterministicFactSnapshot.RoleFactsSnapshot snapshot = support.collectRoleFactsSnapshot(ctx, periodDays);
        RoleAgentFactBundle bundle = snapshot.bundle();
        if (com.jiakao.ydt.agent.assembly.FactGate.hasNoUsableFacts(ctx.roleScope(), bundle)) {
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
        LocalDate today = effectiveCutoff.toLocalDate();

        support.publishStage(ctx.runId(), roleCode, ctx.definition().graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "coach_v2_facts", null);
        AgentTrajectoryRecorder.SpanHandle factSpan = ctx.recorder().beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, "coach_v2_facts", "coach_student_detail", "教练全景学员事实采集");
        CoachStudentDetailFacts.Snapshot collected;
        try {
            collected = coachDetailCollector.collectForCoach(
                    ctx.roleScope().schoolId(), ctx.roleScope().coachId(), null, periodDays, effectiveCutoff);
            ctx.recorder().endSpan(factSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "",
                    "采集名下学员 " + (collected == null ? 0 : collected.students().size()) + " 人全景事实");
        } catch (RuntimeException ex) {
            ctx.recorder().endSpan(factSpan, AgentTrajectoryEvent.SPAN_FAILED, "FACT_COLLECT", "教练事实采集失败");
            throw ex;
        }

        final CoachStudentDetailFacts.Snapshot snapshot = collected != null
                ? collected
                : new CoachStudentDetailFacts.Snapshot(
                        ctx.roleScope().schoolId(), ctx.roleScope().coachId(), null,
                        periodDays, effectiveCutoff, List.of());
        CoachStudentMonitorEngine.MonitorReport report =
                coachMonitorEngine.evaluate(snapshot, ctx.analysisType(), today);
        RoleAgentFactBundle factBundle = buildCoachV2FactBundle(ctx.analysisType(), snapshot, report, today);
        AgentGraphDefinition.Expert finalAuthor = L2AuthorInvocationSupport.finalAuthorOf(ctx.definition());

        if (snapshot.isEmpty()) {
            String noDataMarkdown = L2FallbackTextCatalog.coachV2NoDataMarkdown();
            BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleCoachV2(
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
                support.businessDashboardAssembler().assembleCoachV2(
                        snapshot, report, ctx.analysisType(), "", List.of()));

        if (ctx.analysisType().usesKnowledge()
                || L2GraphExecutionPipeline.containsDrivingKnowledgeKeyword(focus)) {
            support.publishStage(ctx.runId(), roleCode, ctx.definition().graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult =
                support.conditionalKnowledgeSearchNode().evaluateForRole(
                        ctx.analysisType(), focus, factBundle, AgentGraphExecutionService.DEFAULT_TOP_K,
                        support.ragSearchService(), support.ragContextAssembler(), ctx.recorder());
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        L2AuthorInvocationSupport.AuthorOutcome authorOutcome;
        if (support.isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forCoach(
                    ctx.analysisType(), snapshot, report, focus, ragResult);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = support.factGroundedPromptFactory().buildPrompt(
                    catalog, focus, ctx.roleScope().scopeLabel(), ragResult.snippets(), "");
            authorOutcome = support.invokeFactGroundedAuthor(
                    ctx.runId(), ctx.definition(), finalAuthor, roleCode, catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeCoachV2(snapshot, report, catalog, sanitized),
                    ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());
        } else {
            ToolResultProjector.DistilledFacts distilled = support.toolResultProjector().projectCoachV2Facts(
                    snapshot, report, ctx.analysisType(), ragResult);
            boolean structuredMode = support.isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(ctx.definition().graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildCoachV2AuthorPrompt(
                    structuredMode, focus, effectiveCutoff, ctx.roleScope().scopeLabel(), distilled, ragResult);

            authorOutcome = support.invokeAuthorWithPrompt(
                    ctx.runId(), ctx.definition(), finalAuthor, roleCode, structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, knowledgeEvidence, periodDays,
                    Set.of(), COACH_V2_DOMAIN_CONSTANTS,
                    () -> L2FallbackTextCatalog.coachV2FallbackMarkdown(snapshot, report),
                    ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());
        }

        boolean anyDegraded = authorOutcome.degraded();
        BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleCoachV2(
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
                ragResult.sources().isEmpty() ? baseline.sources() : ragResult.sources(),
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

    private StablePrefixPromptBuilder.StablePrefixPrompt buildCoachV2AuthorPrompt(
            boolean structuredMode,
            String focus,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        String jsonSchema = structuredMode
                ? StructuredAuthorContract.jsonSchemaInstruction(
                        StructuredAuthorContract.COACH_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)
                : "";
        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());
        String ragText = ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()
                ? "" : String.join("\n", ragResult.snippets());
        return support.promptBuilder().build(new StablePrefixPromptBuilder.BuildRequest(
                StructuredAuthorContract.CONTRACT_V2,
                CoachAuthorPromptV2.SYSTEM_PROMPT,
                List.of(
                        "仅逐字引用服务端事实中的学员姓名、训练阶段、模拟考试成绩、真实考试次数/挂科次数、培训学时与停滞天数；",
                        "严禁虚构不存在的学员或自行计算求和/均值/百分比；",
                        "所有跟进建议保持只读教学指导口吻，严禁声称已自动执行写操作或直接修改数据库状态；",
                        "涉及多名学员时用 Markdown 列表逐条换行，末节以中文句末标点收尾。"),
                jsonSchema,
                focus == null || focus.isBlank() ? "全面评估名下学员学情、实考风险与下一步带教计划" : focus,
                "本次分析范围内",
                factCutoffAt == null ? "" : factCutoffAt.toString(),
                scopeNote,
                factsMap,
                ragText,
                ""));
    }

    private RoleAgentFactBundle buildCoachV2FactBundle(
            RoleAgentAnalysisType analysisType,
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            LocalDate today) {
        LocalDateTime asOf = snapshot.dataAsOf();
        List<RoleAgentFactRows.CoachStudentRiskRow> risks = new ArrayList<>();
        List<RoleAgentFactRows.TheoryPracticeRow> theoryRows = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();
        Set<String> seenExamStatuses = new LinkedHashSet<>();

        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_total_students", "COUNT", report.totalStudents(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_high_risk", "COUNT", report.highCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_medium_risk", "COUNT", report.mediumCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_normal", "COUNT", report.normalCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_unqualified", "COUNT", report.unqualifiedCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_mock_unqualified", "COUNT", report.mockUnqualifiedCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_repeat_exam_blocked", "COUNT", report.repeatExamBlockedCount(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow("coach_stalled", "COUNT", report.stalledCount(), asOf));
        report.stageDistribution().forEach((stage, cnt) -> {
            if (cnt != null && cnt > 0) {
                aggregates.add(new RoleAgentFactRows.AggregateRow("stage_distribution", "STAGE_" + stage, cnt, asOf));
            }
        });

        for (CoachStudentDetailFacts.StudentPortrait p : snapshot.students()) {
            CoachStudentDetailFacts.SubjectMockStats primaryMock = p.learningStage() == 4
                    ? p.subject4Mock()
                    : (p.subject1Mock().hasHistory() ? p.subject1Mock() : p.subject4Mock());
            String trainSubj = p.recent14dSubject3Trainings() > 0 ? "SUBJECT3"
                    : (p.recent14dSubject2Trainings() > 0 ? "SUBJECT2" : null);
            risks.add(new RoleAgentFactRows.CoachStudentRiskRow(
                    p.studentId(),
                    p.displayName(),
                    p.learningStage(),
                    p.lastAppointmentAt(),
                    p.lastTrainingDate(),
                    trainSubj,
                    primaryMock.latestScore(),
                    p.latestRealExamStatus(),
                    true,
                    asOf));
            if (p.latestRealExamStatus() != null && !p.latestRealExamStatus().isBlank()) {
                seenExamStatuses.add(p.latestRealExamStatus());
            }

            List<Integer> breakdown = new ArrayList<>();
            addBoundedInt(breakdown, p.learningStage());
            addBoundedInt(breakdown, p.subject1Mock().attempts());
            addBoundedInt(breakdown, p.subject1Mock().latestScore());
            addBoundedInt(breakdown, p.subject1Mock().wrongQuestionCount());
            addBoundedInt(breakdown, p.subject1Mock().stubbornWrongCount());
            addBoundedInt(breakdown, p.subject4Mock().attempts());
            addBoundedInt(breakdown, p.subject4Mock().latestScore());
            addBoundedInt(breakdown, p.subject4Mock().wrongQuestionCount());
            addBoundedInt(breakdown, p.subject4Mock().stubbornWrongCount());
            for (CoachStudentDetailFacts.SubjectRealExamStats ex : p.realExams()) {
                addBoundedInt(breakdown, ex.attempts());
                addBoundedInt(breakdown, ex.failCount());
                addBoundedInt(breakdown, ex.passCount());
                addBoundedInt(breakdown, ex.latestScore());
                if (ex.latestStatus() != null && !ex.latestStatus().isBlank()) {
                    seenExamStatuses.add(ex.latestStatus());
                }
            }
            addBoundedInt(breakdown, p.recent14dTrainingCount());
            addBoundedInt(breakdown, p.recent14dSubject2Trainings());
            addBoundedInt(breakdown, p.recent14dSubject3Trainings());
            addBoundedInt(breakdown, p.windowTrainingCount());
            addBoundedInt(breakdown, p.upcomingAppointmentCount());
            addBoundedInt(breakdown, p.daysSinceLastActivity());
            if (p.upcomingExamDate() != null && today != null) {
                long d = ChronoUnit.DAYS.between(today, p.upcomingExamDate());
                if (d >= 0 && d <= 365) {
                    addBoundedInt(breakdown, (int) d);
                }
            }
            List<Integer> safeBreakdown = breakdown.size() > 128 ? breakdown.subList(0, 128) : breakdown;

            theoryRows.add(new RoleAgentFactRows.TheoryPracticeRow(
                    p.studentId(), p.displayName(), 1,
                    p.subject1Mock().attempts(),
                    p.subject1Mock().averageScore() == null ? null : BigDecimal.valueOf(p.subject1Mock().averageScore()),
                    p.subject1Mock().latestScore(),
                    p.subject1Mock().passRate() == null ? null : BigDecimal.valueOf(p.subject1Mock().passRate()),
                    p.subject1Mock().wrongQuestionCount(),
                    p.subject1Mock().wrongQuestionCount(),
                    safeBreakdown,
                    p.subject1Mock().lastMockAt(),
                    asOf));
            if (p.subject4Mock().hasHistory() || p.subject4Mock().wrongQuestionCount() > 0) {
                theoryRows.add(new RoleAgentFactRows.TheoryPracticeRow(
                        p.studentId(), p.displayName(), 4,
                        p.subject4Mock().attempts(),
                        p.subject4Mock().averageScore() == null ? null : BigDecimal.valueOf(p.subject4Mock().averageScore()),
                        p.subject4Mock().latestScore(),
                        p.subject4Mock().passRate() == null ? null : BigDecimal.valueOf(p.subject4Mock().passRate()),
                        p.subject4Mock().wrongQuestionCount(),
                        p.subject4Mock().wrongQuestionCount(),
                        safeBreakdown,
                        p.subject4Mock().lastMockAt(),
                        asOf));
            }
            if (p.recent14dTrainingHours() > 0) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "training_hours_14d",
                        BigDecimal.valueOf(p.recent14dTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (p.windowTrainingHours() > 0) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "training_hours_window",
                        BigDecimal.valueOf(p.windowTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (p.averageTrainingScore() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "training_avg_score",
                        BigDecimal.valueOf(p.averageTrainingScore()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
        }
        for (String st : seenExamStatuses) {
            aggregates.add(new RoleAgentFactRows.AggregateRow("coach_exam_status_present", st, 1, asOf));
        }

        return new RoleAgentFactBundle(
                analysisType == null ? RoleAgentAnalysisType.STUDENT_RISK_REVIEW : analysisType,
                risks, List.of(), aggregates, theoryRows, List.of(), List.of(), asOf);
    }

    private static void addBoundedInt(List<Integer> target, Integer value) {
        if (value != null && value >= 0 && value <= 100_000) {
            target.add(value);
        }
    }
}
