package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StudentAuthorPromptV2;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalogBuilders;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedReportComposer;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.student.StudentDiagnosticEngine;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.student.StudentPlanBudgetCalculator;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.security.SecurityUser;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Student L2 pipeline strategy (v1 and v2 portrait/budget/fact-grounded).
 */
public final class StudentL2PipelineStrategy {

    private static final int MAX_GOAL_CODE_POINTS = 200;
    private static final Set<String> STUDENT_V2_DOMAIN_CONSTANTS = Set.of("90", "95", "100", "45", "2");
    private static final Pattern PLAIN_GOAL_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final List<String> FACT_NAME_PREFIXES =
            List.of("学员", "教练", "老师", "家长", "校长", "驾校");

    private final L2AuthorInvocationSupport support;
    private final StudentDiagnosticEngine diagnosticEngine;
    private final StudentPlanBudgetCalculator budgetCalculator;
    private final FactGroundedReportComposer factGroundedReportComposer;

    public StudentL2PipelineStrategy(
            L2AuthorInvocationSupport support,
            StudentDiagnosticEngine diagnosticEngine,
            StudentPlanBudgetCalculator budgetCalculator,
            FactGroundedReportComposer factGroundedReportComposer) {
        this.support = support;
        this.diagnosticEngine = diagnosticEngine;
        this.budgetCalculator = budgetCalculator;
        this.factGroundedReportComposer = factGroundedReportComposer;
    }

    public L2GraphExecutionPipeline.L2Outcome execute(
            long runId,
            SecurityUser user,
            AgentGraphRequest request,
            StudentAgentScopeResolver.StudentScope studentScope,
            AgentGraphDefinition definition,
            DrivingAgentToolRegistry drivingTools,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            String contractVersion,
            List<String> sharedWritingContract) {
        if (support.properties().getGraph() != null && support.properties().getGraph().isStudentV2Enabled()) {
            return executeV2(
                    runId, user, request, studentScope, definition, drivingTools,
                    runModel, recorder, deadlineNanos, factCutoffAt);
        }
        int subject = request.subject() == null ? 1 : request.subject();
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        int topK = request.topK() == null ? AgentGraphExecutionService.DEFAULT_TOP_K : request.topK();
        String goal = (request.input() == null || request.input().isBlank())
                ? (request.goal() == null ? "" : request.goal()) : request.input();

        DrivingAgentToolContext toolCtx = new DrivingAgentToolContext(
                user, new DrivingAgentRequest(subject, periodDays, goal, topK), Map.of());

        support.publishStage(runId, "STUDENT", definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                support.deterministicFactCollector().collectStudentFacts(
                        studentScope, toolCtx, drivingTools, recorder, remainingBeforeFacts.toMillis(), factCutoffAt);

        RoleAgentFactBundle factBundle = buildStudentFactBundle(user, subject, snapshot);
        AgentGraphDefinition.Expert finalAuthor = L2AuthorInvocationSupport.finalAuthorOf(definition);

        if (FactGate.hasNoUsableFacts(snapshot)) {
            String noDataMarkdown = L2FallbackTextCatalog.studentNoDataMarkdown(subject);
            BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleStudent(
                    snapshot, subject, "", List.of());
            AgentOrchestration orch = new AgentOrchestration(
                    definition.graphId(), "STUDENT", 0, 0, 0L, 0L, 0L,
                    finalAuthor.name(), "", snapshot.degraded(),
                    snapshot.degraded() ? DeterministicFactCollector.PARTIAL_FACTS_CAVEAT : "");
            AgentGraphResult graphResult = new AgentGraphResult(
                    definition.graphId(),
                    snapshot.degraded() ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                    noDataMarkdown, orch, recorder.events());
            AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                    graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");

            DrivingAgentResponse response = new DrivingAgentResponse(
                    subject,
                    dashboard.statusBadge().headline(),
                    snapshot.degraded(),
                    true,
                    snapshot.examStats(),
                    snapshot.wrongBook(),
                    List.of(),
                    snapshot.steps(),
                    0,
                    ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);
            response.attachDelivery(noDataMarkdown, dashboard.statusBadge().headline(), snapshot.degraded())
                    .attachRunId(runId)
                    .attachOrchestration(orch)
                    .attachDashboard(dashboard);
            return new L2GraphExecutionPipeline.L2Outcome(graphResult, assembly, factBundle, response, null,
                    snapshot.degraded() ? "PARTIAL_FACTS" : null);
        }

        support.publishDashboardPreview(runId, "STUDENT", definition.graphId(),
                support.businessDashboardAssembler().assembleStudent(snapshot, subject, "", List.of()));

        DrivingAgentTool knowledgeTool = drivingTools.names().contains(DrivingKnowledgeTool.NAME)
                ? drivingTools.require(DrivingKnowledgeTool.NAME) : null;
        if (!L2GraphExecutionPipeline.deriveStudentQuery(
                support.conditionalKnowledgeSearchNode(), snapshot, goal).isBlank()) {
            support.publishStage(runId, "STUDENT", definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult =
                support.conditionalKnowledgeSearchNode().evaluateForStudentTool(
                        user, subject, periodDays, topK, goal, snapshot, knowledgeTool,
                        support.ragContextAssembler(), recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        ToolResultProjector.DistilledFacts distilled =
                support.toolResultProjector().projectStudentFacts(snapshot, ragResult);

        L2AuthorInvocationSupport.AuthorOutcome authorOutcome = support.invokeAuthor(
                runId, definition, finalAuthor, "STUDENT",
                goal, "本次分析范围内", factCutoffAt, "仅限当前登录学员本人的只读练习与错题数据",
                distilled, ragResult, factBundle, knowledgeEvidence, periodDays,
                contractVersion, sharedWritingContract,
                () -> L2FallbackTextCatalog.studentFallbackMarkdown(subject, snapshot),
                runModel, recorder, deadlineNanos);

        BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleStudent(
                snapshot, subject, authorOutcome.headline(), authorOutcome.plainActions());

        boolean anyDegraded = snapshot.degraded() || ragResult.degraded() || authorOutcome.degraded();
        String advice = !authorOutcome.headline().isBlank()
                ? authorOutcome.headline() : dashboard.statusBadge().headline();

        DrivingAgentResponse response = new DrivingAgentResponse(
                subject,
                advice,
                anyDegraded,
                !snapshot.examStats().hasHistory(),
                snapshot.examStats(),
                snapshot.wrongBook(),
                ragResult.sources(),
                snapshot.steps(),
                1,
                ragResult.knowledgeStatus());
        response.attachDelivery(authorOutcome.delivery(), advice, anyDegraded)
                .attachRunId(runId)
                .attachOrchestration(authorOutcome.graphResult().orchestration())
                .attachDashboard(dashboard);

        String reasonCode = L2AuthorInvocationSupport.resolveReasonCode(
                anyDegraded, authorOutcome, snapshot.degraded(), ragResult.degraded());
        return new L2GraphExecutionPipeline.L2Outcome(
                authorOutcome.graphResult(), authorOutcome.assembly(), factBundle, response, null, reasonCode);
    }

    private L2GraphExecutionPipeline.L2Outcome executeV2(
            long runId,
            SecurityUser user,
            AgentGraphRequest request,
            StudentAgentScopeResolver.StudentScope studentScope,
            AgentGraphDefinition definition,
            DrivingAgentToolRegistry drivingTools,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt) {
        int subject = request.subject() == null ? 1 : request.subject();
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        int topK = request.topK() == null ? AgentGraphExecutionService.DEFAULT_TOP_K : request.topK();
        String rawGoal = (request.input() == null || request.input().isBlank())
                ? (request.goal() == null ? "" : request.goal()) : request.input();
        String cleanedGoal = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(
                        DrivingAdviceAgentService.sanitizeStudentGoal(rawGoal)));
        String sanitizedGoal = cleanedGoal.codePointCount(0, cleanedGoal.length()) > MAX_GOAL_CODE_POINTS
                ? cleanedGoal.substring(0, cleanedGoal.offsetByCodePoints(0, MAX_GOAL_CODE_POINTS))
                : cleanedGoal;
        StudentPreferences prefs = request.studentPreferences();

        DrivingAgentToolContext toolCtx = new DrivingAgentToolContext(
                user, new DrivingAgentRequest(subject, periodDays, sanitizedGoal, topK, prefs), Map.of());

        support.publishStage(runId, "STUDENT", definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                support.deterministicFactCollector().collectStudentFacts(
                        studentScope, toolCtx, drivingTools, recorder, remainingBeforeFacts.toMillis(), factCutoffAt);

        LocalDate today = factCutoffAt == null ? LocalDate.now() : factCutoffAt.toLocalDate();
        StudentDiagnosticSummary diagnostic = diagnosticEngine.diagnose(subject, snapshot, prefs, today);
        StudentPlanBudget budget = budgetCalculator.calculate(subject, snapshot, diagnostic, prefs);
        RoleAgentFactBundle factBundle = buildStudentFactBundleV2(user, subject, snapshot, diagnostic);
        AgentGraphDefinition.Expert finalAuthor = L2AuthorInvocationSupport.finalAuthorOf(definition);

        if (FactGate.hasNoUsableFacts(snapshot)) {
            String noDataMarkdown = L2FallbackTextCatalog.studentV2NoDataMarkdown(
                    subject, snapshot, diagnostic, budget, prefs, sanitizedGoal);
            BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleStudentV2(
                    snapshot, diagnostic, budget, prefs, subject, "", List.of());
            AgentOrchestration orch = new AgentOrchestration(
                    definition.graphId(), "STUDENT", 0, 0, 0L, 0L, 0L,
                    finalAuthor.name(), "", snapshot.degraded(),
                    snapshot.degraded() ? DeterministicFactCollector.PARTIAL_FACTS_CAVEAT : "");
            AgentGraphResult graphResult = new AgentGraphResult(
                    definition.graphId(),
                    snapshot.degraded() ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                    noDataMarkdown, orch, recorder.events());
            AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                    graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");

            DrivingAgentResponse response = new DrivingAgentResponse(
                    subject,
                    dashboard.statusBadge().headline(),
                    snapshot.degraded(),
                    true,
                    snapshot.examStats(),
                    snapshot.wrongBook(),
                    List.of(),
                    snapshot.steps(),
                    0,
                    ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);
            response.attachDelivery(noDataMarkdown, dashboard.statusBadge().headline(), snapshot.degraded())
                    .attachRunId(runId)
                    .attachOrchestration(orch)
                    .attachDashboard(dashboard)
                    .attachContractVersion(StructuredAuthorContract.CONTRACT_V2)
                    .attachPlanBudget(budget);
            return new L2GraphExecutionPipeline.L2Outcome(graphResult, assembly, factBundle, response, null,
                    snapshot.degraded() ? "PARTIAL_FACTS" : null);
        }

        support.publishDashboardPreview(runId, "STUDENT", definition.graphId(),
                support.businessDashboardAssembler().assembleStudentV2(
                        snapshot, diagnostic, budget, prefs, subject, "", List.of()));

        DrivingAgentTool knowledgeTool = drivingTools.names().contains(DrivingKnowledgeTool.NAME)
                ? drivingTools.require(DrivingKnowledgeTool.NAME) : null;
        if (!support.conditionalKnowledgeSearchNode()
                .deriveStudentQuery(snapshot, sanitizedGoal, prefs, diagnostic).isBlank()) {
            support.publishStage(runId, "STUDENT", definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult =
                support.conditionalKnowledgeSearchNode().evaluateForStudentTool(
                        user, subject, periodDays, topK, sanitizedGoal, prefs, diagnostic, snapshot,
                        knowledgeTool, support.ragContextAssembler(), recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        L2AuthorInvocationSupport.AuthorOutcome authorOutcome;
        if (support.isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forStudent(
                    subject, snapshot, diagnostic, budget, prefs, sanitizedGoal, ragResult);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = support.factGroundedPromptFactory().buildPrompt(
                    catalog,
                    formatStudentCustomRequest(sanitizedGoal, prefs),
                    "仅限当前登录学员本人的只读练习、错题、收藏标记、报考与练车记录",
                    ragResult.snippets(),
                    studentReportStyleHint(prefs));
            authorOutcome = support.invokeFactGroundedAuthor(
                    runId, definition, finalAuthor, "STUDENT", catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeStudentV2(
                            subject, snapshot, diagnostic, budget, prefs, sanitizedGoal, catalog, sanitized),
                    runModel, recorder, deadlineNanos);
        } else {
            ToolResultProjector.DistilledFacts distilled = support.toolResultProjector().projectStudentFacts(
                    snapshot, diagnostic, budget, prefs, ragResult);

            boolean structuredMode = support.isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(definition.graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildStudentV2AuthorPrompt(
                    structuredMode, sanitizedGoal, prefs, factCutoffAt, distilled, ragResult);

            Set<String> diagnosisAllowedNumbers = buildStudentV2DiagnosisNumbers(diagnostic, snapshot);
            Set<String> effectiveBudgetNumbers = buildStudentV2BudgetNumbers(budget, sanitizedGoal);

            authorOutcome = support.invokeAuthorWithPrompt(
                    runId, definition, finalAuthor, "STUDENT", structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, knowledgeEvidence, periodDays,
                    diagnosisAllowedNumbers, effectiveBudgetNumbers,
                    () -> L2FallbackTextCatalog.studentV2FallbackMarkdown(
                            subject, snapshot, diagnostic, budget, prefs, sanitizedGoal),
                    runModel, recorder, deadlineNanos);
        }

        BusinessDashboardView dashboard = support.businessDashboardAssembler().assembleStudentV2(
                snapshot, diagnostic, budget, prefs, subject, authorOutcome.headline(), authorOutcome.plainActions());

        boolean anyDegraded = snapshot.degraded() || authorOutcome.degraded();
        String advice = !authorOutcome.headline().isBlank()
                ? authorOutcome.headline() : dashboard.statusBadge().headline();

        DrivingAgentResponse response = new DrivingAgentResponse(
                subject,
                advice,
                anyDegraded,
                !snapshot.examStats().hasHistory(),
                snapshot.examStats(),
                snapshot.wrongBook(),
                ragResult.sources(),
                snapshot.steps(),
                1,
                ragResult.knowledgeStatus());
        response.attachDelivery(authorOutcome.delivery(), advice, anyDegraded)
                .attachRunId(runId)
                .attachOrchestration(authorOutcome.graphResult().orchestration())
                .attachDashboard(dashboard)
                .attachContractVersion(StructuredAuthorContract.CONTRACT_V2)
                .attachPlanBudget(budget);

        String reasonCode = L2AuthorInvocationSupport.resolveReasonCode(
                anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2GraphExecutionPipeline.L2Outcome(
                authorOutcome.graphResult(), authorOutcome.assembly(), factBundle, response, null, reasonCode);
    }

    private StablePrefixPromptBuilder.StablePrefixPrompt buildStudentV2AuthorPrompt(
            boolean structuredMode,
            String sanitizedGoal,
            StudentPreferences prefs,
            LocalDateTime factCutoffAt,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        String roleDefinition = structuredMode
                ? StudentAuthorPromptV2.systemPrompt()
                : StudentAuthorPromptV2.systemPrompt()
                + "\n\n直接输出 Markdown 报告时，请严格按顺序包含以下 6 个二级标题章节："
                + "## 学情诊断与现状定位、## 针对你的备考要求、## 薄弱环节深度拆解、"
                + "## 分阶段量化备考排期、## 专项练习与防丢分技巧、## 下一步行动。";
        String jsonSchema = structuredMode
                ? StructuredAuthorContract.jsonSchemaInstruction(
                        StructuredAuthorContract.STUDENT_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)
                : "";
        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());

        String ragText = ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()
                ? ""
                : String.join("\n", ragResult.snippets());
        String alertNote = distilled.caveats().isEmpty() ? "" : String.join("；", distilled.caveats());

        return support.promptBuilder().build(new StablePrefixPromptBuilder.BuildRequest(
                StudentAuthorPromptV2.CONTRACT_VERSION,
                roleDefinition,
                StudentAuthorPromptV2.writingContract(),
                jsonSchema,
                formatStudentCustomRequest(sanitizedGoal, prefs),
                "本次分析范围内",
                factCutoffAt == null ? "" : factCutoffAt.toString(),
                "仅限当前登录学员本人的只读练习、错题、收藏标记、报考与练车记录",
                factsMap,
                ragText,
                alertNote));
    }

    private static Set<String> buildStudentV2DiagnosisNumbers(
            StudentDiagnosticSummary diagnostic,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot) {
        LinkedHashSet<String> allowed = new LinkedHashSet<>(diagnostic.diagnosticTimingNumbers());
        allowed.addAll(STUDENT_V2_DOMAIN_CONSTANTS);
        if (snapshot != null && snapshot.progressContext() != null) {
            allowed.add("30");
        }
        return Set.copyOf(allowed);
    }

    private static Set<String> buildStudentV2BudgetNumbers(StudentPlanBudget budget, String sanitizedGoal) {
        LinkedHashSet<String> allowed = new LinkedHashSet<>(budget.allowedBudgetNumbers());
        allowed.addAll(STUDENT_V2_DOMAIN_CONSTANTS);
        if (sanitizedGoal != null && !sanitizedGoal.isBlank()) {
            Matcher m = PLAIN_GOAL_NUMBER.matcher(sanitizedGoal);
            while (m.find()) {
                allowed.add(m.group());
            }
        }
        return Set.copyOf(allowed);
    }

    private static String formatStudentCustomRequest(String sanitizedGoal, StudentPreferences prefs) {
        StringBuilder sb = new StringBuilder();
        sb.append("<student_custom_request>\n");
        String safeGoal = DrivingAdviceAgentService.sanitizeStudentGoal(sanitizedGoal);
        if (!safeGoal.isBlank()) {
            sb.append("学员备考目标：").append(safeGoal).append('\n');
        } else {
            sb.append("学员备考目标：提升理论考试通过率\n");
        }
        if (prefs != null && !prefs.isEmpty()) {
            String prefSummary = prefs.toChineseSummary();
            if (!prefSummary.isBlank()) {
                sb.append("结构化偏好：").append(prefSummary).append('\n');
            }
        }
        sb.append("</student_custom_request>");
        return sb.toString();
    }

    private static String studentReportStyleHint(StudentPreferences prefs) {
        if (prefs == null || prefs.reportStyle() == null || prefs.reportStyle().isBlank()) {
            return "";
        }
        return switch (prefs.reportStyle().trim().toUpperCase(Locale.ROOT)) {
            case "CONCISE" -> "精简干练，直接给重点结论与高频行动。";
            case "ENCOURAGING" -> "温暖鼓励，肯定进步并给出清晰正向抓手。";
            default -> "清晰详实，讲透薄弱成因与可执行练习动作。";
        };
    }

    private RoleAgentFactBundle buildStudentFactBundle(
            SecurityUser user,
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot) {
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        StudentProfileTool.Result profile = snapshot.profile();
        LocalDateTime asOf = snapshot.factCutoffAt();

        List<RoleAgentFactRows.TheoryPracticeRow> theoryRows = new ArrayList<>();
        theoryRows.add(studentTheoryRow(user, subject, stats, wrongBook,
                AgentGraphExecutionService.STUDENT_FACT_DISPLAY_NAME, asOf));
        String learnerName = learnerFactDisplayName(profile == null ? "" : profile.displayName());
        if (!learnerName.isEmpty() && !learnerName.equalsIgnoreCase(AgentGraphExecutionService.STUDENT_FACT_DISPLAY_NAME)) {
            theoryRows.add(studentTheoryRow(user, subject, stats, wrongBook, learnerName, asOf));
        }

        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();
        if (wrongBook != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "wrong_book_question_count", "SUBJECT", wrongBook.questionCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "wrong_book_wrong_times", "SUBJECT", wrongBook.totalWrongTimes(), asOf));
            wrongBook.typeCounts().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null) {
                    aggregates.add(new RoleAgentFactRows.AggregateRow("wrong_book_type_count", k, v, asOf));
                }
            });
            wrongBook.chapterCounts().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null) {
                    aggregates.add(new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", k, v, asOf));
                }
            });
        }

        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), aggregates, theoryRows, List.of(), snapshot.caveats(), asOf);
    }

    private RoleAgentFactBundle buildStudentFactBundleV2(
            SecurityUser user,
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic) {
        RoleAgentFactBundle base = buildStudentFactBundle(user, subject, snapshot);
        LocalDateTime asOf = snapshot.factCutoffAt();
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        StudentQuestionActionTool.Result actions = snapshot.questionActions();
        StudentProgressContextTool.Result progress = snapshot.progressContext();

        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>(base.aggregates());
        if (wrongBook != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "stubborn_wrong_count", "COUNT", wrongBook.stubbornQuestionCount(), asOf));
            if (!wrongBook.chapterCounts().isEmpty()) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "wrong_book_topic_groups", "COUNT", wrongBook.chapterCounts().size(), asOf));
            }
            wrongBook.stubbornChapterCounts().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null) {
                    aggregates.add(new RoleAgentFactRows.AggregateRow("stubborn_topic_count", k, v, asOf));
                }
            });
        }
        if (stats.highestScore() != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow("highest_score", "SCORE", stats.highestScore(), asOf));
        }
        if (stats.lowestScore() != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow("lowest_score", "SCORE", stats.lowestScore(), asOf));
        }
        if (stats.recentPassStreak() > 0) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "recent_pass_streak", "COUNT", stats.recentPassStreak(), asOf));
        }
        if (diagnostic.averageSecondsPerQuestion() != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "average_seconds_per_question", "SECONDS", diagnostic.averageSecondsPerQuestion(), asOf));
        }
        if (diagnostic.fullExamAverageDurationMinutes() != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "full_exam_avg_duration_minutes", "MINUTES",
                    diagnostic.fullExamAverageDurationMinutes(), asOf));
        }
        if (actions != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow("favorite_count", "COUNT", actions.favoriteCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow("marked_count", "COUNT", actions.markedCount(), asOf));
        }
        if (progress != null) {
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "upcoming_appointment_count", "COUNT", progress.upcomingAppointmentCount(), asOf));
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "recent_training_count", "COUNT", progress.recentTrainingCount(), asOf));
            if (progress.recentTrainingHours() != null
                    && progress.recentTrainingHours().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal norm = progress.recentTrainingHours().stripTrailingZeros();
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "recent_training_hours", norm.toPlainString(), progress.recentTrainingCount(), asOf));
            }
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "past_rejected_registration_count",
                    progress.pastRejectedRegistrationCount() > 0 ? "REJECTED" : "NONE",
                    progress.pastRejectedRegistrationCount(), asOf));
            if (!progress.upcomingExamStatus().isBlank()) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "upcoming_exam_registration", progress.upcomingExamStatus(), 1, asOf));
            }
        }
        return new RoleAgentFactBundle(
                base.analysisType(),
                base.studentRisks(),
                base.coachLoads(),
                aggregates,
                base.theoryPractice(),
                base.coachReviews(),
                base.caveats(),
                asOf);
    }

    private static RoleAgentFactRows.TheoryPracticeRow studentTheoryRow(
            SecurityUser user, int subject, MockExamStatsTool.Stats stats,
            WrongBookTool.Result wrongBook, String displayName, LocalDateTime now) {
        List<Integer> breakdown = new ArrayList<>();
        if (wrongBook != null) {
            wrongBook.typeCounts().values().stream().filter(Objects::nonNull).forEach(breakdown::add);
            wrongBook.chapterCounts().values().stream().filter(Objects::nonNull).forEach(breakdown::add);
        }
        return new RoleAgentFactRows.TheoryPracticeRow(
                user.getId(), displayName, subject,
                stats.examCount(), BigDecimal.valueOf(stats.averageScore()), stats.latestScore(),
                BigDecimal.valueOf(stats.passRate()),
                wrongBook == null ? 0 : wrongBook.totalWrongTimes(),
                wrongBook == null ? 0 : wrongBook.questionCount(),
                breakdown, null, now);
    }

    private static String learnerFactDisplayName(String serverDisplayName) {
        if (serverDisplayName == null || serverDisplayName.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(serverDisplayName)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (redacted.isEmpty() || redacted.contains("[已隐藏]")) {
            return "";
        }
        for (String prefix : FACT_NAME_PREFIXES) {
            if (redacted.startsWith(prefix)) {
                return redacted;
            }
        }
        return "学员" + redacted;
    }
}
