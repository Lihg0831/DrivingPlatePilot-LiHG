package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.assembly.DegradationPolicy;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.coach.CoachAuthorPromptV2;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalogBuilders;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedPromptFactory;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedReportComposer;
import com.jiakao.ydt.agent.graph.l2.grounded.InsightSafetyGate;
import com.jiakao.ydt.agent.school.SchoolAuthorPromptV2;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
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
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SPEC-04 FR-04-01 / FR-04-06 / FR-04-10 / T4-4 / T4-5：L2 确定性取证极速编排流水线。
 *
 * <p>执行拓扑：</p>
 * <pre>
 * deterministic_facts (Java 有界并发 ≤ 2, 0 LLM, &lt;500ms)
 *   -&gt; empty_short_circuit (NO_DATA -&gt; 0 LLM)
 *   -&gt; conditional_rag (0–1 调用)
 *   -&gt; tool_result_distillation (ToolResultProjector)
 *   -&gt; stable_prefix_prompt (StablePrefixPromptBuilder)
 *   -&gt; single_structured_author (1 次 LLM, 违规最多重试 1 次, 双失败优雅降级非空中文报告)
 *   -&gt; deterministic_dashboard (BusinessDashboardAssembler, 数值 100% 来源于服务端事实)
 * </pre>
 */
@Slf4j
@Component
public class L2GraphExecutionPipeline {

    private static final String LEGACY_NO_JSON_LINE = "不要输出 JSON，直接用 Markdown 输出。";
    private static final int MAX_GOAL_CODE_POINTS = 200;
    private static final Set<String> STUDENT_V2_DOMAIN_CONSTANTS = Set.of("90", "95", "100", "45", "2");
    private static final Set<String> COACH_V2_DOMAIN_CONSTANTS = Set.of(
            "7", "14", "30", "85", "90", "100");
    private static final Set<String> SCHOOL_V2_DOMAIN_CONSTANTS = Set.of(
            "3.5", "4", "4.0", "12", "14", "18", "30", "40", "90", "100");
    private static final Set<String> ADMIN_META_CONSTANTS = Set.of(
            "7", "14", "30", "60", "90");
    private static final long MIN_TRANSIENT_RETRY_BUDGET_MS = 5_000L;
    private static final Pattern PLAIN_GOAL_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final List<String> FACT_NAME_PREFIXES =
            List.of("学员", "教练", "老师", "家长", "校长", "驾校");

    private final AiAgentProperties properties;
    private final DeterministicFactCollector deterministicFactCollector;
    private final ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode;
    private final ToolResultProjector toolResultProjector;
    private final StructuredAuthorRenderer structuredAuthorRenderer;
    private final BusinessDashboardAssembler businessDashboardAssembler;
    private final RoleAgentResultAssembler roleResultAssembler;
    private final RagContextAssembler ragContextAssembler;
    private final RagSearchService ragSearchService;
    private final RoleAgentNarrativeVerifier verifier;
    private final RoleAgentNarrativeTemplates templates;
    private final AgentRunEventHub eventHub;
    private final StudentDiagnosticEngine diagnosticEngine;
    private final StudentPlanBudgetCalculator budgetCalculator;
    private final CoachStudentDetailCollector coachDetailCollector;
    private final CoachStudentMonitorEngine coachMonitorEngine;
    private final SchoolCoachQualityCollector schoolQualityCollector;
    private final SchoolCoachMonitorEngine schoolMonitorEngine;
    private final AdminGovernanceMonitorEngine adminMonitorEngine;
    private final FactGroundedPromptFactory factGroundedPromptFactory;
    private final InsightSafetyGate insightSafetyGate;
    private final FactGroundedReportComposer factGroundedReportComposer;
    private final StablePrefixPromptBuilder promptBuilder = new StablePrefixPromptBuilder();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;

    @Autowired
    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine,
            ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator,
            ObjectProvider<CoachStudentDetailCollector> coachDetailCollector,
            ObjectProvider<CoachStudentMonitorEngine> coachMonitorEngine,
            ObjectProvider<SchoolCoachQualityCollector> schoolQualityCollector,
            ObjectProvider<SchoolCoachMonitorEngine> schoolMonitorEngine,
            ObjectProvider<AdminGovernanceMonitorEngine> adminMonitorEngine,
            ObjectProvider<FactGroundedPromptFactory> factGroundedPromptFactory,
            ObjectProvider<InsightSafetyGate> insightSafetyGate,
            ObjectProvider<FactGroundedReportComposer> factGroundedReportComposer) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates,
                eventHub == null ? null : eventHub.getIfAvailable(),
                diagnosticEngine == null ? null : diagnosticEngine.getIfAvailable(),
                budgetCalculator == null ? null : budgetCalculator.getIfAvailable(),
                coachDetailCollector == null ? null : coachDetailCollector.getIfAvailable(),
                coachMonitorEngine == null ? null : coachMonitorEngine.getIfAvailable(),
                schoolQualityCollector == null ? null : schoolQualityCollector.getIfAvailable(),
                schoolMonitorEngine == null ? null : schoolMonitorEngine.getIfAvailable(),
                adminMonitorEngine == null ? null : adminMonitorEngine.getIfAvailable(),
                factGroundedPromptFactory == null ? null : factGroundedPromptFactory.getIfAvailable(),
                insightSafetyGate == null ? null : insightSafetyGate.getIfAvailable(),
                factGroundedReportComposer == null ? null : factGroundedReportComposer.getIfAvailable());
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine,
            ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator,
            ObjectProvider<CoachStudentDetailCollector> coachDetailCollector,
            ObjectProvider<CoachStudentMonitorEngine> coachMonitorEngine,
            ObjectProvider<SchoolCoachQualityCollector> schoolQualityCollector,
            ObjectProvider<SchoolCoachMonitorEngine> schoolMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates,
                eventHub == null ? null : eventHub.getIfAvailable(),
                diagnosticEngine == null ? null : diagnosticEngine.getIfAvailable(),
                budgetCalculator == null ? null : budgetCalculator.getIfAvailable(),
                coachDetailCollector == null ? null : coachDetailCollector.getIfAvailable(),
                coachMonitorEngine == null ? null : coachMonitorEngine.getIfAvailable(),
                schoolQualityCollector == null ? null : schoolQualityCollector.getIfAvailable(),
                schoolMonitorEngine == null ? null : schoolMonitorEngine.getIfAvailable(),
                null, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine,
            ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator,
            ObjectProvider<CoachStudentDetailCollector> coachDetailCollector,
            ObjectProvider<CoachStudentMonitorEngine> coachMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates,
                eventHub == null ? null : eventHub.getIfAvailable(),
                diagnosticEngine == null ? null : diagnosticEngine.getIfAvailable(),
                budgetCalculator == null ? null : budgetCalculator.getIfAvailable(),
                coachDetailCollector == null ? null : coachDetailCollector.getIfAvailable(),
                coachMonitorEngine == null ? null : coachMonitorEngine.getIfAvailable(),
                null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine,
            ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates,
                eventHub == null ? null : eventHub.getIfAvailable(),
                diagnosticEngine == null ? null : diagnosticEngine.getIfAvailable(),
                budgetCalculator == null ? null : budgetCalculator.getIfAvailable(),
                null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            ObjectProvider<AgentRunEventHub> eventHub) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates,
                eventHub == null ? null : eventHub.getIfAvailable(),
                null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler,
                ragSearchService == null ? null : ragSearchService.getIfAvailable(),
                verifier, templates, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler, ragSearchService, verifier, templates,
                null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler, ragSearchService, verifier, templates,
                eventHub, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine,
            StudentPlanBudgetCalculator budgetCalculator) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler, ragSearchService, verifier, templates,
                eventHub, diagnosticEngine, budgetCalculator, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine,
            StudentPlanBudgetCalculator budgetCalculator,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler, ragSearchService, verifier, templates,
                eventHub, diagnosticEngine, budgetCalculator, coachDetailCollector, coachMonitorEngine,
                null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine,
            StudentPlanBudgetCalculator budgetCalculator,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            SchoolCoachQualityCollector schoolQualityCollector,
            SchoolCoachMonitorEngine schoolMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode,
                toolResultProjector, structuredAuthorRenderer, businessDashboardAssembler,
                roleResultAssembler, ragContextAssembler, ragSearchService, verifier, templates,
                eventHub, diagnosticEngine, budgetCalculator, coachDetailCollector, coachMonitorEngine,
                schoolQualityCollector, schoolMonitorEngine, null, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine,
            StudentPlanBudgetCalculator budgetCalculator,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            SchoolCoachQualityCollector schoolQualityCollector,
            SchoolCoachMonitorEngine schoolMonitorEngine,
            AdminGovernanceMonitorEngine adminMonitorEngine,
            FactGroundedPromptFactory factGroundedPromptFactory,
            InsightSafetyGate insightSafetyGate,
            FactGroundedReportComposer factGroundedReportComposer) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.deterministicFactCollector = Objects.requireNonNull(deterministicFactCollector, "deterministicFactCollector");
        this.conditionalKnowledgeSearchNode = Objects.requireNonNull(conditionalKnowledgeSearchNode, "conditionalKnowledgeSearchNode");
        this.toolResultProjector = Objects.requireNonNull(toolResultProjector, "toolResultProjector");
        this.structuredAuthorRenderer = Objects.requireNonNull(structuredAuthorRenderer, "structuredAuthorRenderer");
        this.businessDashboardAssembler = Objects.requireNonNull(businessDashboardAssembler, "businessDashboardAssembler");
        this.roleResultAssembler = Objects.requireNonNull(roleResultAssembler, "roleResultAssembler");
        this.ragContextAssembler = Objects.requireNonNull(ragContextAssembler, "ragContextAssembler");
        this.ragSearchService = ragSearchService;
        this.verifier = verifier == null ? new RoleAgentNarrativeVerifier() : verifier;
        this.templates = templates == null ? new RoleAgentNarrativeTemplates() : templates;
        this.eventHub = eventHub;
        this.diagnosticEngine = diagnosticEngine == null ? new StudentDiagnosticEngine() : diagnosticEngine;
        this.budgetCalculator = budgetCalculator == null ? new StudentPlanBudgetCalculator() : budgetCalculator;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine == null ? new CoachStudentMonitorEngine() : coachMonitorEngine;
        this.schoolQualityCollector = schoolQualityCollector;
        this.schoolMonitorEngine = schoolMonitorEngine == null ? new SchoolCoachMonitorEngine() : schoolMonitorEngine;
        this.adminMonitorEngine = adminMonitorEngine == null ? new AdminGovernanceMonitorEngine() : adminMonitorEngine;
        this.factGroundedPromptFactory = factGroundedPromptFactory == null
                ? new FactGroundedPromptFactory() : factGroundedPromptFactory;
        this.insightSafetyGate = insightSafetyGate == null ? new InsightSafetyGate() : insightSafetyGate;
        this.factGroundedReportComposer = factGroundedReportComposer == null
                ? new FactGroundedReportComposer() : factGroundedReportComposer;
    }

    public record L2Outcome(
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            RoleAgentFactBundle facts,
            DrivingAgentResponse studentResponse,
            RoleAgentAnalysisResponse roleResponse,
            String degradedReasonCode) {
    }

    // ------------------------------------------------------------------
    // STUDENT L2 pipeline
    // ------------------------------------------------------------------

    public L2Outcome executeStudent(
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
        if (properties.getGraph() != null && properties.getGraph().isStudentV2Enabled()) {
            return executeStudentV2(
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

        publishStage(runId, "STUDENT", definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot = deterministicFactCollector.collectStudentFacts(
                studentScope, toolCtx, drivingTools, recorder, remainingBeforeFacts.toMillis(), factCutoffAt);

        RoleAgentFactBundle factBundle = buildStudentFactBundle(user, subject, snapshot);
        AgentGraphDefinition.Expert finalAuthor = finalAuthorOf(definition);

        // Empty-facts short-circuit: 0 LLM calls
        if (FactGate.hasNoUsableFacts(snapshot)) {
            String noDataMarkdown = buildStudentNoDataMarkdown(subject);
            BusinessDashboardView dashboard = businessDashboardAssembler.assembleStudent(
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
            return new L2Outcome(graphResult, assembly, factBundle, response, null,
                    snapshot.degraded() ? "PARTIAL_FACTS" : null);
        }

        // Instant deterministic KPI & chart preview over SSE (<100ms after SQL facts, before LLM call)
        publishDashboardPreview(runId, "STUDENT", definition.graphId(),
                businessDashboardAssembler.assembleStudent(snapshot, subject, "", List.of()));

        // Conditional RAG (0-1 call)
        DrivingAgentTool knowledgeTool = drivingTools.names().contains(DrivingKnowledgeTool.NAME)
                ? drivingTools.require(DrivingKnowledgeTool.NAME) : null;
        if (!conditionalKnowledgeSearchNode.deriveStudentQuery(snapshot, goal).isBlank()) {
            publishStage(runId, "STUDENT", definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult = conditionalKnowledgeSearchNode.evaluateForStudentTool(
                user, subject, periodDays, topK, goal, snapshot, knowledgeTool, ragContextAssembler, recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        // Distillation (respecting toolDistillationEnabled)
        ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectStudentFacts(snapshot, ragResult);

        // Author call (1-2 LLM calls max)
        AuthorOutcome authorOutcome = invokeAuthor(
                runId, definition, finalAuthor, "STUDENT",
                goal, "本次分析范围内", factCutoffAt, "仅限当前登录学员本人的只读练习与错题数据",
                distilled, ragResult, factBundle, knowledgeEvidence, periodDays,
                contractVersion, sharedWritingContract,
                () -> buildStudentFallbackMarkdown(subject, snapshot),
                runModel, recorder, deadlineNanos);

        BusinessDashboardView dashboard = businessDashboardAssembler.assembleStudent(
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

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, snapshot.degraded(), ragResult.degraded());
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), factBundle,
                response, null, reasonCode);
    }

    private L2Outcome executeStudentV2(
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

        publishStage(runId, "STUDENT", definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot = deterministicFactCollector.collectStudentFacts(
                studentScope, toolCtx, drivingTools, recorder, remainingBeforeFacts.toMillis(), factCutoffAt);

        LocalDate today = factCutoffAt == null ? LocalDate.now() : factCutoffAt.toLocalDate();
        StudentDiagnosticSummary diagnostic = diagnosticEngine.diagnose(subject, snapshot, prefs, today);
        StudentPlanBudget budget = budgetCalculator.calculate(subject, snapshot, diagnostic, prefs);
        RoleAgentFactBundle factBundle = buildStudentFactBundleV2(user, subject, snapshot, diagnostic);
        AgentGraphDefinition.Expert finalAuthor = finalAuthorOf(definition);

        // Empty-facts short-circuit: 0 LLM calls, yet emits deterministic v2 starter Markdown + starter planBudget
        if (FactGate.hasNoUsableFacts(snapshot)) {
            String noDataMarkdown = buildStudentV2NoDataMarkdown(
                    subject, snapshot, diagnostic, budget, prefs, sanitizedGoal);
            BusinessDashboardView dashboard = businessDashboardAssembler.assembleStudentV2(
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
            return new L2Outcome(graphResult, assembly, factBundle, response, null,
                    snapshot.degraded() ? "PARTIAL_FACTS" : null);
        }

        // Instant deterministic KPI & chart preview over SSE (<100ms after SQL facts, before LLM call)
        publishDashboardPreview(runId, "STUDENT", definition.graphId(),
                businessDashboardAssembler.assembleStudentV2(
                        snapshot, diagnostic, budget, prefs, subject, "", List.of()));

        // Joint Conditional RAG (0-1 call): combines goal keywords + preferences + high-risk overlap + weak chapters
        DrivingAgentTool knowledgeTool = drivingTools.names().contains(DrivingKnowledgeTool.NAME)
                ? drivingTools.require(DrivingKnowledgeTool.NAME) : null;
        if (!conditionalKnowledgeSearchNode.deriveStudentQuery(snapshot, sanitizedGoal, prefs, diagnostic).isBlank()) {
            publishStage(runId, "STUDENT", definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult = conditionalKnowledgeSearchNode.evaluateForStudentTool(
                user, subject, periodDays, topK, sanitizedGoal, prefs, diagnostic, snapshot,
                knowledgeTool, ragContextAssembler, recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        AuthorOutcome authorOutcome;
        if (isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forStudent(
                    subject, snapshot, diagnostic, budget, prefs, sanitizedGoal, ragResult);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = factGroundedPromptFactory.buildPrompt(
                    catalog,
                    formatStudentCustomRequest(sanitizedGoal, prefs),
                    "仅限当前登录学员本人的只读练习、错题、收藏标记、报考与练车记录",
                    ragResult.snippets(),
                    studentReportStyleHint(prefs));
            authorOutcome = invokeFactGroundedAuthor(
                    runId, definition, finalAuthor, "STUDENT", catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeStudentV2(
                            subject, snapshot, diagnostic, budget, prefs, sanitizedGoal, catalog, sanitized),
                    runModel, recorder, deadlineNanos);
        } else {
            // V2 Distillation (portrait + diagnostic + plan budget + RAG + caveats)
            ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectStudentFacts(
                    snapshot, diagnostic, budget, prefs, ragResult);

            boolean structuredMode = isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(definition.graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildStudentV2AuthorPrompt(
                    structuredMode, sanitizedGoal, prefs, factCutoffAt, distilled, ragResult);

            Set<String> diagnosisAllowedNumbers = buildStudentV2DiagnosisNumbers(diagnostic, snapshot);
            Set<String> effectiveBudgetNumbers = buildStudentV2BudgetNumbers(budget, sanitizedGoal);

            authorOutcome = invokeAuthorWithPrompt(
                    runId, definition, finalAuthor, "STUDENT", structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, knowledgeEvidence, periodDays,
                    diagnosisAllowedNumbers, effectiveBudgetNumbers,
                    () -> buildStudentV2FallbackMarkdown(subject, snapshot, diagnostic, budget, prefs, sanitizedGoal),
                    runModel, recorder, deadlineNanos);
        }

        BusinessDashboardView dashboard = businessDashboardAssembler.assembleStudentV2(
                snapshot, diagnostic, budget, prefs, subject, authorOutcome.headline(), authorOutcome.plainActions());

        // ZD-01: Optional RAG unavailability must NOT mark an otherwise healthy v2 student report degraded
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

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), factBundle,
                response, null, reasonCode);
    }

    // ------------------------------------------------------------------
    // ROLE (COACH / SCHOOL / ADMIN) L2 pipeline
    // ------------------------------------------------------------------

    public L2Outcome executeRole(
            long runId,
            AgentScope roleScope,
            RoleAgentAnalysisType analysisType,
            AgentGraphRequest request,
            AgentGraphDefinition definition,
            RoleAgentToolRegistry roleToolRegistry,
            RoleAgentFactCollector fallbackFactCollector,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            String contractVersion,
            List<String> sharedWritingContract) {
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        String roleCode = definition.roleCode();
        String focus = request.input() == null ? "" : request.input();

        if (roleScope.agentType() == RoleAgentType.COACH_TEACHING
                && properties.getGraph() != null
                && properties.getGraph().isCoachV2Enabled()
                && coachDetailCollector != null) {
            return executeCoachV2(
                    runId, roleScope, analysisType, request, definition,
                    runModel, recorder, deadlineNanos, factCutoffAt);
        }
        if (roleScope.agentType() == RoleAgentType.SCHOOL_OPERATION
                && properties.getGraph() != null
                && properties.getGraph().isSchoolV2Enabled()
                && schoolQualityCollector != null) {
            return executeSchoolV2(
                    runId, roleScope, analysisType, request, definition,
                    runModel, recorder, deadlineNanos, factCutoffAt);
        }

        publishStage(runId, roleCode, definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        DeterministicFactSnapshot.RoleFactsSnapshot snapshot = roleToolRegistry != null
                ? deterministicFactCollector.collectRoleFacts(
                        analysisType, roleScope, periodDays, factCutoffAt, roleToolRegistry,
                        recorder, remainingBeforeFacts.toMillis())
                : deterministicFactCollector.collectRoleFacts(
                        analysisType, roleScope, periodDays, factCutoffAt, fallbackFactCollector,
                        recorder, remainingBeforeFacts.toMillis());

        RoleAgentFactBundle bundle = snapshot.bundle();
        AgentGraphDefinition.Expert finalAuthor = finalAuthorOf(definition);
        boolean noUsableFacts = FactGate.hasNoUsableFacts(roleScope, bundle);

        // Empty-facts short-circuit: 0 LLM calls
        if (noUsableFacts) {
            RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                    runId, roleScope, analysisType, bundle, snapshot.steps());
            BusinessDashboardView dashboard = businessDashboardAssembler.assembleRole(
                    roleScope.agentType(), analysisType, bundle, baseline, "", List.of());
            RoleAgentAnalysisResponse response = baseline.withDashboard(dashboard);
            AgentOrchestration orch = new AgentOrchestration(
                    definition.graphId(), roleCode, 0, 0, 0L, 0L, 0L,
                    "", "", response.degraded(), "");
            return new L2Outcome(null, null, bundle, null, response,
                    response.degraded() ? "PARTIAL_FACTS" : null);
        }

        // Assemble deterministic baseline once and push instant KPI & chart preview over SSE (<100ms)
        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, roleScope, analysisType, bundle, snapshot.steps());

        if (roleScope.agentType() == RoleAgentType.ADMIN_GOVERNANCE
                && isAdminV2Enabled()
                && isFactGroundedEnabled()) {
            return executeAdminV2FactGrounded(
                    runId, roleScope, analysisType, focus, periodDays, definition, finalAuthor,
                    snapshot, bundle, baseline, runModel, recorder, deadlineNanos);
        }

        publishDashboardPreview(runId, roleCode, definition.graphId(),
                businessDashboardAssembler.assembleRole(
                        roleScope.agentType(), analysisType, bundle, baseline, "", List.of()));

        // Conditional RAG (0-1 call; SCHOOL & ADMIN always skip)
        if (analysisType.roleAgentType() == RoleAgentType.COACH_TEACHING
                && (analysisType.usesKnowledge() || ConditionalKnowledgeSearchNode.containsDrivingKnowledgeKeyword(focus))) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult = conditionalKnowledgeSearchNode.evaluateForRole(
                analysisType, focus, bundle, AgentGraphExecutionService.DEFAULT_TOP_K,
                ragSearchService, ragContextAssembler, recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        // Distillation
        ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectRoleFacts(roleCode, bundle, ragResult);

        // Author call (1-2 LLM calls max)
        AuthorOutcome authorOutcome = invokeAuthor(
                runId, definition, finalAuthor, roleCode,
                focus, "本次分析范围内", factCutoffAt, roleScope.scopeLabel(),
                distilled, ragResult, bundle, knowledgeEvidence, periodDays,
                contractVersion, sharedWritingContract,
                () -> buildRoleFallbackMarkdown(definition.graphId(), analysisType, bundle),
                runModel, recorder, deadlineNanos);

        boolean anyDegraded = snapshot.degraded() || authorOutcome.degraded();

        BusinessDashboardView dashboard = businessDashboardAssembler.assembleRole(
                roleScope.agentType(), analysisType, bundle, baseline,
                authorOutcome.headline(), authorOutcome.plainActions());

        String summary = !authorOutcome.headline().isBlank() ? authorOutcome.headline() : baseline.summary();
        String resultState = anyDegraded && "ANALYZED".equals(baseline.resultState())
                ? "PARTIAL" : baseline.resultState();
        List<String> caveats = mergeCaveats(baseline.dataCaveats(), snapshot.degraded());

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
                ragResult.sources().isEmpty() ? baseline.sources() : ragResult.sources(),
                baseline.steps(),
                baseline.situation(),
                baseline.facts(),
                baseline.coverage(),
                baseline.warnings(),
                authorOutcome.delivery(),
                authorOutcome.graphResult().orchestration(),
                dashboard);

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), bundle,
                null, response, reasonCode);
    }

    // ------------------------------------------------------------------
    // COACH Agent v2 L2 pipeline (per-subject mocks, real exams, 5 rules, RemindTarget)
    // ------------------------------------------------------------------

    private L2Outcome executeCoachV2(
            long runId,
            AgentScope roleScope,
            RoleAgentAnalysisType analysisType,
            AgentGraphRequest request,
            AgentGraphDefinition definition,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt) {
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        String roleCode = definition.roleCode();
        String focus = request.input() == null ? "" : request.input();
        LocalDateTime effectiveCutoff = factCutoffAt == null ? LocalDateTime.now() : factCutoffAt;
        LocalDate today = effectiveCutoff.toLocalDate();

        publishStage(runId, roleCode, definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "coach_v2_facts", null);
        AgentTrajectoryRecorder.SpanHandle factSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, "coach_v2_facts", "coach_student_detail", "教练全景学员事实采集");
        CoachStudentDetailFacts.Snapshot collected;
        try {
            collected = coachDetailCollector.collectForCoach(
                    roleScope.schoolId(), roleScope.coachId(), null, periodDays, effectiveCutoff);
            recorder.endSpan(factSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "",
                    "采集名下学员 " + (collected == null ? 0 : collected.students().size()) + " 人全景事实");
        } catch (RuntimeException ex) {
            recorder.endSpan(factSpan, AgentTrajectoryEvent.SPAN_FAILED, "FACT_COLLECT", "教练事实采集失败");
            throw ex;
        }

        final CoachStudentDetailFacts.Snapshot snapshot = collected != null
                ? collected
                : new CoachStudentDetailFacts.Snapshot(
                        roleScope.schoolId(), roleScope.coachId(), null, periodDays, effectiveCutoff, List.of());
        CoachStudentMonitorEngine.MonitorReport report = coachMonitorEngine.evaluate(snapshot, analysisType, today);
        RoleAgentFactBundle factBundle = buildCoachV2FactBundle(analysisType, snapshot, report, today);
        AgentGraphDefinition.Expert finalAuthor = finalAuthorOf(definition);

        if (snapshot.isEmpty()) {
            String noDataMarkdown = buildCoachV2NoDataMarkdown();
            BusinessDashboardView dashboard = businessDashboardAssembler.assembleCoachV2(
                    snapshot, report, analysisType, "", List.of());
            RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                    runId, roleScope, analysisType, factBundle, List.of());
            AgentOrchestration orch = new AgentOrchestration(
                    definition.graphId(), roleCode, 0, 0, 0L, 0L, 0L,
                    finalAuthor.name(), "", false, "");
            AgentGraphResult graphResult = new AgentGraphResult(
                    definition.graphId(), AgentGraphResult.STATUS_COMPLETED, noDataMarkdown, orch, recorder.events());
            AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                    graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");
            RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                    baseline.runId(), baseline.agentType(), baseline.analysisType(), "NO_DATA", false,
                    baseline.scopeLabel(), baseline.generatedAt(), dashboard.statusBadge().headline(),
                    List.of(), baseline.recommendations(), null, baseline.dataCaveats(), List.of(),
                    baseline.steps(), baseline.situation(), baseline.facts(), baseline.coverage(),
                    baseline.warnings(), noDataMarkdown, orch, dashboard);
            return new L2Outcome(graphResult, assembly, factBundle, null, response, null);
        }

        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, roleScope, analysisType, factBundle, List.of());
        publishDashboardPreview(runId, roleCode, definition.graphId(),
                businessDashboardAssembler.assembleCoachV2(snapshot, report, analysisType, "", List.of()));

        // Conditional RAG (0-1 call; optional, never degrades healthy report)
        if (analysisType.usesKnowledge() || ConditionalKnowledgeSearchNode.containsDrivingKnowledgeKeyword(focus)) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult = conditionalKnowledgeSearchNode.evaluateForRole(
                analysisType, focus, factBundle, AgentGraphExecutionService.DEFAULT_TOP_K,
                ragSearchService, ragContextAssembler, recorder);
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        AuthorOutcome authorOutcome;
        if (isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forCoach(
                    analysisType, snapshot, report, focus, ragResult);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = factGroundedPromptFactory.buildPrompt(
                    catalog, focus, roleScope.scopeLabel(), ragResult.snippets(), "");
            authorOutcome = invokeFactGroundedAuthor(
                    runId, definition, finalAuthor, roleCode, catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeCoachV2(snapshot, report, catalog, sanitized),
                    runModel, recorder, deadlineNanos);
        } else {
            ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectCoachV2Facts(
                    snapshot, report, analysisType, ragResult);
            boolean structuredMode = isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(definition.graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildCoachV2AuthorPrompt(
                    structuredMode, focus, effectiveCutoff, roleScope.scopeLabel(), distilled, ragResult);

            authorOutcome = invokeAuthorWithPrompt(
                    runId, definition, finalAuthor, roleCode, structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, knowledgeEvidence, periodDays,
                    Set.of(), COACH_V2_DOMAIN_CONSTANTS,
                    () -> buildCoachV2FallbackMarkdown(snapshot, report),
                    runModel, recorder, deadlineNanos);
        }

        boolean anyDegraded = authorOutcome.degraded();
        BusinessDashboardView dashboard = businessDashboardAssembler.assembleCoachV2(
                snapshot, report, analysisType, authorOutcome.headline(), authorOutcome.plainActions());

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

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, false, false);
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), factBundle,
                null, response, reasonCode);
    }

    private StablePrefixPromptBuilder.StablePrefixPrompt buildCoachV2AuthorPrompt(
            boolean structuredMode,
            String focus,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        String roleDef = CoachAuthorPromptV2.SYSTEM_PROMPT;
        String jsonSchema = structuredMode
                ? StructuredAuthorContract.jsonSchemaInstruction(
                        StructuredAuthorContract.COACH_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)
                : "";
        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());
        String ragText = ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()
                ? "" : String.join("\n", ragResult.snippets());
        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
                StructuredAuthorContract.CONTRACT_V2,
                roleDef,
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
                long d = java.time.temporal.ChronoUnit.DAYS.between(today, p.upcomingExamDate());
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
                        "training_hours_14d", BigDecimal.valueOf(p.recent14dTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (p.windowTrainingHours() > 0) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "training_hours_window", BigDecimal.valueOf(p.windowTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (p.averageTrainingScore() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "training_avg_score", BigDecimal.valueOf(p.averageTrainingScore()).stripTrailingZeros().toPlainString(), 1, asOf));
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

    private static String buildCoachV2NoDataMarkdown() {
        return """
                ## 名下学员整体画像

                当前名下暂无在册学员记录，待驾校完成学员分配后系统将自动统计各阶段进度、模拟考试与实考表现。

                ## 不合格与高风险学员诊断

                当前暂无可诊断的学员数据，未发现需立即提醒的异常学员。

                ## 理论与实操分类带教方案

                待绑定在训学员后，系统将按科目一/科目四理论成绩与科目二/科目三实操学时自动生成分层带教建议。

                ## 下一步跟进与提醒计划

                1. 核对「我的学员」页面确认驾校是否已分配名下学员。
                2. 待学员产生模拟考试或练车记录后，再次发起带教诊断获取个性化教学建议。
                3. 保持关注顶栏实时预警铃铛，第一时间跟进新产生的学员风险提醒。
                """.trim();
    }

    private static String buildCoachV2FallbackMarkdown(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report) {
        StringBuilder stageText = new StringBuilder();
        report.stageDistribution().forEach((stage, cnt) -> {
            if (cnt != null && cnt > 0) {
                if (!stageText.isEmpty()) stageText.append("、");
                stageText.append(CoachStudentDetailFacts.stageChineseLabel(stage)).append(cnt).append("人");
            }
        });
        StringBuilder unqualifiedMd = new StringBuilder();
        List<CoachStudentMonitorEngine.StudentFinding> badList = report.findings().stream()
                .filter(CoachStudentMonitorEngine.StudentFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            unqualifiedMd.append("当前名下全部 ").append(report.totalStudents())
                    .append(" 名学员均未触发复考受阻、模考未达标或长期停滞预警，整体进展良好。");
        } else {
            for (CoachStudentMonitorEngine.StudentFinding f : badList) {
                unqualifiedMd.append("- **").append(f.student().displayName())
                        .append("（").append(f.student().stageLabel()).append("）**：")
                        .append(f.combinedReason()).append("；建议").append(f.recommendedAction()).append("。\n");
            }
        }
        return """
                ## 名下学员整体画像

                本次统计覆盖名下在册学员 %d 人（%s），其中高风险待提醒 %d 人、需留意 %d 人、进展良好 %d 人；模考未达标 %d 人、实考复考受阻 %d 人、长期停滞 %d 人。

                ## 不合格与高风险学员诊断

                %s

                ## 理论与实操分类带教方案

                - **理论备考学员（科目一/科目四）**：针对模拟均分未稳达 90 分或错题积压较多的学员，督促其先清理错题本再连续完成全真模拟。
                - **实操及复考学员（科目二/科目三）**：对近期实考未通过或累计参考次数偏多的学员，先复盘失分环节并强化实操练车后再约考。
                - **长期停滞学员**：主动沟通学习进度障碍，协助恢复日常刷题与练车出勤节奏。

                ## 下一步跟进与提醒计划

                1. 优先在上方重点名单中点击「发送提醒」，通知高风险学员开展针对性复练或复盘。
                2. 核对近期临考学员的模拟成绩与近 14 天实操记录，及时安排考前强化。
                3. 持续观察顶栏实时预警与后续模考、实考成绩变化，动态调整带教重点。
                """.formatted(
                report.totalStudents(),
                stageText.isEmpty() ? "在训中" : stageText.toString(),
                report.highCount(), report.mediumCount(), report.normalCount(),
                report.mockUnqualifiedCount(), report.repeatExamBlockedCount(), report.stalledCount(),
                unqualifiedMd.toString().trim()).trim();
    }

    // ------------------------------------------------------------------
    // SCHOOL Agent v2 L2 pipeline (coach reviews, load, repeat exams, 6 rules, RemindTarget)
    // ------------------------------------------------------------------

    private L2Outcome executeSchoolV2(
            long runId,
            AgentScope roleScope,
            RoleAgentAnalysisType analysisType,
            AgentGraphRequest request,
            AgentGraphDefinition definition,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt) {
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        String roleCode = definition.roleCode();
        String focus = request.input() == null ? "" : request.input();
        LocalDateTime effectiveCutoff = factCutoffAt == null ? LocalDateTime.now() : factCutoffAt;

        publishStage(runId, roleCode, definition.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "school_v2_facts", null);
        AgentTrajectoryRecorder.SpanHandle factSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, "school_v2_facts", "school_coach_quality", "驾校教练多维质量事实采集");
        SchoolCoachQualityFacts.Snapshot collected;
        try {
            collected = schoolQualityCollector.collectForSchool(
                    roleScope.schoolId(), periodDays, effectiveCutoff);
            recorder.endSpan(factSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "",
                    "采集本校在职教练 " + (collected == null ? 0 : collected.coaches().size()) + " 名多维事实");
        } catch (RuntimeException ex) {
            recorder.endSpan(factSpan, AgentTrajectoryEvent.SPAN_FAILED, "FACT_COLLECT", "驾校教练事实采集失败");
            throw ex;
        }

        final SchoolCoachQualityFacts.Snapshot snapshot = collected != null
                ? collected
                : new SchoolCoachQualityFacts.Snapshot(
                        roleScope.schoolId(), periodDays, effectiveCutoff, List.of(), 0, Map.of());
        SchoolCoachMonitorEngine.MonitorReport report = schoolMonitorEngine.evaluate(snapshot, analysisType);
        RoleAgentFactBundle factBundle = buildSchoolV2FactBundle(analysisType, snapshot, report);
        AgentGraphDefinition.Expert finalAuthor = finalAuthorOf(definition);

        if (snapshot.isEmpty()) {
            String noDataMarkdown = buildSchoolV2NoDataMarkdown(snapshot.unassignedStudentCount());
            BusinessDashboardView dashboard = businessDashboardAssembler.assembleSchoolV2(
                    snapshot, report, analysisType, "", List.of());
            RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                    runId, roleScope, analysisType, factBundle, List.of());
            AgentOrchestration orch = new AgentOrchestration(
                    definition.graphId(), roleCode, 0, 0, 0L, 0L, 0L,
                    finalAuthor.name(), "", false, "");
            AgentGraphResult graphResult = new AgentGraphResult(
                    definition.graphId(), AgentGraphResult.STATUS_COMPLETED, noDataMarkdown, orch, recorder.events());
            AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                    graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");
            RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                    baseline.runId(), baseline.agentType(), baseline.analysisType(), "NO_DATA", false,
                    baseline.scopeLabel(), baseline.generatedAt(), dashboard.statusBadge().headline(),
                    List.of(), baseline.recommendations(), null, baseline.dataCaveats(), List.of(),
                    baseline.steps(), baseline.situation(), baseline.facts(), baseline.coverage(),
                    baseline.warnings(), noDataMarkdown, orch, dashboard);
            return new L2Outcome(graphResult, assembly, factBundle, null, response, null);
        }

        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, roleScope, analysisType, factBundle, List.of());
        publishDashboardPreview(runId, roleCode, definition.graphId(),
                businessDashboardAssembler.assembleSchoolV2(snapshot, report, analysisType, "", List.of()));

        AuthorOutcome authorOutcome;
        if (isFactGroundedEnabled()) {
            FactCatalog catalog = FactCatalogBuilders.forSchool(analysisType, snapshot, report, focus);
            StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = factGroundedPromptFactory.buildPrompt(
                    catalog, focus, roleScope.scopeLabel(), List.of(), "");
            authorOutcome = invokeFactGroundedAuthor(
                    runId, definition, finalAuthor, roleCode, catalog, fgPrompt,
                    sanitized -> factGroundedReportComposer.composeSchoolV2(snapshot, report, catalog, sanitized),
                    runModel, recorder, deadlineNanos);
        } else {
            ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectSchoolV2Facts(
                    snapshot, report, analysisType);
            boolean structuredMode = isStructuredAuthorEnabled()
                    && StructuredAuthorContract.isSupportedGraph(definition.graphId());
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildSchoolV2AuthorPrompt(
                    structuredMode, focus, effectiveCutoff, roleScope.scopeLabel(), distilled);

            List<String> reviewSnippetCitations = snapshot.coaches().stream()
                    .filter(Objects::nonNull)
                    .flatMap(c -> c.recentLowStarSnippets().stream())
                    .filter(s -> s != null && !s.isBlank())
                    .distinct()
                    .toList();
            RoleAgentNarrativeVerifier.KnowledgeEvidence schoolReviewEvidence = reviewSnippetCitations.isEmpty()
                    ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                    : new RoleAgentNarrativeVerifier.KnowledgeEvidence(reviewSnippetCitations);

            authorOutcome = invokeAuthorWithPrompt(
                    runId, definition, finalAuthor, roleCode, structuredMode,
                    StructuredAuthorContract.CONTRACT_V2, stablePrompt,
                    factBundle, schoolReviewEvidence, periodDays,
                    Set.of(), SCHOOL_V2_DOMAIN_CONSTANTS,
                    () -> buildSchoolV2FallbackMarkdown(snapshot, report),
                    runModel, recorder, deadlineNanos);
        }

        boolean anyDegraded = authorOutcome.degraded();
        BusinessDashboardView dashboard = businessDashboardAssembler.assembleSchoolV2(
                snapshot, report, analysisType, authorOutcome.headline(), authorOutcome.plainActions());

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

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, false, false);
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), factBundle,
                null, response, reasonCode);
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
        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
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
                    "school_avg_stars", BigDecimal.valueOf(report.schoolAverageStars()).stripTrailingZeros().toPlainString(), 1, asOf));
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
            BigDecimal recStars = c.recentAverageCoachStars() == null ? null : BigDecimal.valueOf(c.recentAverageCoachStars());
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
                        "coach_training_hours_14d", BigDecimal.valueOf(c.recent14dTrainingHours()).stripTrailingZeros().toPlainString(), 1, asOf));
            }
            if (c.realExamPassRate() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_real_exam_pass_rate", BigDecimal.valueOf(c.realExamPassRate()).stripTrailingZeros().toPlainString() + "%", c.realExamTotalCount(), asOf));
                aggregates.add(new RoleAgentFactRows.AggregateRow("coach_real_exam_pass_count", "PASSED", c.realExamPassCount(), asOf));
            }
            if (c.theoryAverageScore() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_theory_avg_score", BigDecimal.valueOf(c.theoryAverageScore()).stripTrailingZeros().toPlainString(), c.theoryMockAttempts(), asOf));
            }
            if (c.theoryPassRate() != null) {
                aggregates.add(new RoleAgentFactRows.AggregateRow(
                        "coach_theory_pass_rate", BigDecimal.valueOf(c.theoryPassRate()).stripTrailingZeros().toPlainString() + "%", c.theoryMockAttempts(), asOf));
            }
        }
        // Authorize natural Chinese "未通过"/"通过" via non-FactPair presence category to avoid count collisions
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "school_exam_status_present", "FAILED", report.totalRepeatExamStudents(), asOf));
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "school_exam_status_present", "PASSED", 0, asOf));

        return new RoleAgentFactBundle(
                analysisType == null ? RoleAgentAnalysisType.OPERATIONS_PULSE : analysisType,
                List.of(), loads, aggregates, List.of(), reviews, List.of(), asOf);
    }

    private static String buildSchoolV2NoDataMarkdown(int unassignedStudents) {
        return """
                ## 本校运营与教学总览

                当前本校暂无在职教练记录（待分配教练学员 %d 人），完成教练入驻登记后系统将自动开展多维教学质量监测。

                ## 预警教练多维诊断

                当前暂无可诊断的在职教练记录，未发现需立即整改的预警教练。

                ## 学员进度与同科复考分析

                待教练与在训学员绑定后，系统将自动统计各教练名下学员的同科实考复考情况、模拟考试通过率与学习停滞比例。

                ## 近期督导与整改行动

                1. 前往「账号与教练管理」维护本校在职教练账号信息。
                2. 为新报名学员合理分配带教教练，建立清晰的师徒对应关系。
                3. 保持关注顶栏实时预警铃铛，第一时间收到教练差评或学员复考预警。
                """.formatted(unassignedStudents).trim();
    }

    private static String buildSchoolV2FallbackMarkdown(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report) {
        String avgStarsText = report.schoolAverageStars() == null
                ? "暂无评价记录"
                : BigDecimal.valueOf(report.schoolAverageStars()).stripTrailingZeros().toPlainString() + " 星";
        StringBuilder coachList = new StringBuilder();
        List<SchoolCoachMonitorEngine.CoachFinding> badList = report.findings().stream()
                .filter(SchoolCoachMonitorEngine.CoachFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            coachList.append("当前本校全部 ").append(report.totalCoaches())
                    .append(" 名在职教练在学员评价、在训学员规模与带教推进方面均表现达标。");
        } else {
            for (SchoolCoachMonitorEngine.CoachFinding f : badList) {
                coachList.append("- **").append(f.coach().displayName()).append("**：")
                        .append(f.combinedReason()).append("；建议").append(f.recommendedAction()).append("。\n");
            }
        }
        return """
                ## 本校运营与教学总览

                本校当前共有在职教练 %d 名、在训学员 %d 人（待分配 %d 人），全校教练平均评价 %s；其中高风险预警教练 %d 名、需留意 %d 名、达标良好 %d 名。

                ## 预警教练多维诊断

                %s

                ## 学员进度与同科复考分析

                全校目前共有 %d 名学员存在同一科目多次实考未通过情况（涉及 %d 名教练），同时监测到低评分预警教练 %d 名、生源不足教练 %d 名、高负荷教练 %d 名。

                ## 近期督导与整改行动

                1. 在上方预警教练卡片中点击「提醒教练整改」，第一时间向重点预警教练发送站内督导提醒。
                2. 针对名下多名学员同科复考的教练，核查对应科目的培训排课与考前把关流程。
                3. 结合生源分布与在训人数，统筹优化新报名学员的教练分配方案并持续观察评价变化。
                """.formatted(
                report.totalCoaches(), report.totalActiveStudents(), snapshot.unassignedStudentCount(),
                avgStarsText, report.highCount(), report.mediumCount(), report.normalCount(),
                coachList.toString().trim(),
                report.totalRepeatExamStudents(), report.repeatExamCoachCount(),
                report.lowRatingCoachCount(), report.lowStudentCoachCount(), report.overloadCoachCount()).trim();
    }

    // ------------------------------------------------------------------
    // Core single-author execution + 1-retry + graceful degradation
    // ------------------------------------------------------------------

    private AuthorOutcome invokeAuthor(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            String focusOrGoal,
            String periodDescription,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            String contractVersion,
            List<String> sharedWritingContract,
            java.util.function.Supplier<String> fallbackMarkdownSupplier,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        boolean structuredMode = isStructuredAuthorEnabled()
                && StructuredAuthorContract.isSupportedGraph(definition.graphId());
        StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildAuthorPrompt(
                definition.graphId(), finalAuthor, structuredMode,
                contractVersion, sharedWritingContract,
                focusOrGoal, periodDescription, factCutoffAt, scopeNote,
                distilled, ragResult);
        Set<String> roleDataNumbers = "ADMIN".equalsIgnoreCase(roleCode)
                ? buildAdminDataAllowedNumbers(focusOrGoal, periodDays)
                : Set.of();
        Set<String> roleMetaNumbers = "ADMIN".equalsIgnoreCase(roleCode)
                ? buildAdminMetaAllowedNumbers(focusOrGoal, periodDays)
                : Set.of();
        return invokeAuthorWithPrompt(
                runId, definition, finalAuthor, roleCode, structuredMode,
                StructuredAuthorContract.CONTRACT_V1, stablePrompt,
                factBundle, knowledgeEvidence, periodDays,
                roleDataNumbers, roleMetaNumbers,
                fallbackMarkdownSupplier, runModel, recorder, deadlineNanos);
    }

    private AuthorOutcome invokeAuthorWithPrompt(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            boolean structuredMode,
            String authorContractVersion,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers,
            java.util.function.Supplier<String> fallbackMarkdownSupplier,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        recorder.useRunContext(authorRunContextFor(definition, finalAuthor.name(), remaining));
        recorder.beginTurn(1);
        recorder.useOutputKey(finalAuthor.outputKey());

        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(definition, recorder);
        AgentModelCallScope authorScope = new AgentModelCallScope(
                definition.graphId(), roleCode, finalAuthor.name(),
                AgentTrajectoryEvent.MODEL, recorder, guardrail);

        String rawDraft = "";
        String failureKind = "";
        String failureReason = "";

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.forRoleAgent(roleCode),
                    roleCode,
                    null,
                    null,
                    runId,
                    runModel.getProvider().name(),
                    runModel.getModelName(),
                    "COACH".equalsIgnoreCase(roleCode) || "SCHOOL".equalsIgnoreCase(roleCode) || "ADMIN".equalsIgnoreCase(roleCode)
                            ? "FLAGSHIP" : "STANDARD");
            if (budget.blocked()) {
                failureKind = "FINOPS_BUDGET_EXCEEDED";
                failureReason = budget.fallbackMessage();
            }
        }

        AgentTrajectoryRecorder.SpanHandle authorSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, finalAuthor.name(), "",
                structuredMode ? "L2 结构化作者合成" : "L2 作者合成");
        publishAuthorStarted(runId, roleCode, definition.graphId(), finalAuthor.name());
        String authorSpanStatus = failureKind.isEmpty()
                ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_SKIPPED;
        String authorSpanErr = failureKind.isEmpty() ? "" : failureKind;
        boolean retried = false;
        if (failureKind.isEmpty()) {
            try {
                ChatResponse firstResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                recorder.markFirstFeedbackIfUnset();
                rawDraft = extractText(firstResp);
                if (rawDraft.isBlank() && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    ChatResponse retryBlankResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                    rawDraft = extractText(retryBlankResp);
                }
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                if (isTransientProviderFailure(classified) && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    log.warn("l2_author_first_call_transient_retry graphId={} category={} errorType={}",
                            definition.graphId(), classified.category(), ex.getClass().getSimpleName());
                    try {
                        ChatResponse retryResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                        recorder.markFirstFeedbackIfUnset();
                        rawDraft = extractText(retryResp);
                    } catch (RuntimeException retryEx) {
                        ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = retryClassified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(retryClassified);
                        failureReason = resolveL2FailureReason(retryClassified);
                        log.warn("l2_author_transient_retry_failed graphId={} errorType={}",
                                definition.graphId(), retryEx.getClass().getSimpleName());
                    }
                } else {
                    authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                    authorSpanErr = classified.spanErrorCategory();
                    failureKind = resolveL2FailureKind(classified);
                    failureReason = resolveL2FailureReason(classified);
                    log.warn("l2_author_first_call_failed graphId={} errorType={}",
                            definition.graphId(), ex.getClass().getSimpleName());
                }
            } finally {
                recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "L2 作者首次合成");
            }
        } else {
            recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "FinOps 预算熔断跳过模型调用");
        }

        StructuredAuthorRenderer.RenderResult renderResult = null;
        String violation = "";
        String verifySpanSummary = "L2 校验通过";

        if (failureKind.isEmpty()) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_VERIFYING, finalAuthor.name(), null);
            AgentTrajectoryRecorder.SpanHandle verifySpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor.name(), "", "L2 事实门禁与渲染校验");
            try {
                if (structuredMode) {
                    StructuredAuthorRenderer.PerSectionRenderResult firstPass =
                            structuredAuthorRenderer.renderAndVerifyPerSection(
                                    definition.graphId(), authorContractVersion, rawDraft,
                                    factBundle, knowledgeEvidence, periodDays,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                    Map<String, String> mergedValid = new LinkedHashMap<>(firstPass.validSections());
                    Map<String, String> remainingFailures = new LinkedHashMap<>(firstPass.failedViolations());
                    String safeHeadline = firstPass.headline();
                    List<String> safePlainActions = firstPass.plainActions();
                    String structuralErr = firstPass.structuralError();

                    if (firstPass.allValid()) {
                        renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                definition.graphId(), authorContractVersion, mergedValid,
                                safeHeadline, safePlainActions);
                        if (!renderResult.valid()) {
                            violation = renderResult.violationReason();
                        }
                    }

                    if (renderResult == null || !renderResult.valid()) {
                        retried = true;
                        if (firstPass.structuralOk() && !mergedValid.isEmpty() && !remainingFailures.isEmpty()) {
                            String partialRetryRaw = retryFailedSectionsOnce(
                                    runModel, authorScope, stablePrompt,
                                    definition.graphId(), authorContractVersion,
                                    remainingFailures, factBundle, knowledgeEvidence,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                            Map<String, String> repaired = structuredAuthorRenderer.verifyPartialRetrySections(
                                    definition.graphId(), authorContractVersion, partialRetryRaw,
                                    remainingFailures.keySet(), factBundle, knowledgeEvidence,
                                    periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                            repaired.forEach((k, v) -> {
                                mergedValid.put(k, v);
                                remainingFailures.remove(k);
                            });
                        } else {
                            String firstViolation = !violation.isBlank()
                                    ? violation
                                    : (!structuralErr.isBlank()
                                    ? structuralErr
                                    : String.join("; ", remainingFailures.values()));
                            String retryRaw = retryAuthorOnce(
                                    runModel, authorScope, stablePrompt, firstViolation, rawDraft,
                                    factBundle, knowledgeEvidence, true, planBudgetNumbers);
                            if (!retryRaw.isBlank()) {
                                StructuredAuthorRenderer.PerSectionRenderResult retryPass =
                                        structuredAuthorRenderer.renderAndVerifyPerSection(
                                                definition.graphId(), authorContractVersion, retryRaw,
                                                factBundle, knowledgeEvidence, periodDays,
                                                diagnosticTimingNumbers, planBudgetNumbers);
                                if (retryPass.structuralOk()) {
                                    mergedValid.clear();
                                    mergedValid.putAll(retryPass.validSections());
                                    remainingFailures.clear();
                                    remainingFailures.putAll(retryPass.failedViolations());
                                    safeHeadline = retryPass.headline();
                                    safePlainActions = retryPass.plainActions();
                                    structuralErr = "";
                                } else {
                                    structuralErr = retryPass.structuralError();
                                }
                            }
                        }

                        List<StructuredAuthorContract.SectionSpec> contract =
                                StructuredAuthorContract.sectionsFor(definition.graphId(), authorContractVersion);
                        List<String> missingKeys = new ArrayList<>();
                        for (StructuredAuthorContract.SectionSpec spec : contract) {
                            if (!mergedValid.containsKey(spec.key())) {
                                missingKeys.add(spec.key());
                            }
                        }

                        if (missingKeys.isEmpty()) {
                            renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                    definition.graphId(), authorContractVersion, mergedValid,
                                    safeHeadline, safePlainActions);
                            violation = renderResult.valid() ? "" : renderResult.violationReason();
                        } else if (!mergedValid.isEmpty()
                                && missingKeys.size() <= contract.size() / 2) {
                            // Tier 2 (Unified All-Role Hybrid Authoring): minority section failure -> surgical deterministic patch
                            Map<String, String> fallbackSections = splitMarkdownIntoSections(
                                    definition.graphId(), authorContractVersion, fallbackMarkdownSupplier.get());
                            boolean allPatched = true;
                            for (String missingKey : missingKeys) {
                                String fallbackSec = fallbackSections.get(missingKey);
                                if (fallbackSec == null || fallbackSec.isBlank()) {
                                    allPatched = false;
                                    break;
                                }
                                mergedValid.put(missingKey, fallbackSec);
                            }
                            if (allPatched) {
                                renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                        definition.graphId(), authorContractVersion, mergedValid,
                                        safeHeadline, safePlainActions);
                                if (renderResult.valid()) {
                                    violation = "";
                                    verifySpanSummary = "L2 校验通过（section_patched="
                                            + String.join(",", missingKeys) + "）";
                                } else {
                                    violation = renderResult.violationReason();
                                }
                            } else {
                                violation = !structuralErr.isBlank()
                                        ? structuralErr
                                        : String.join("; ", remainingFailures.values());
                                renderResult = StructuredAuthorRenderer.RenderResult.failed(violation);
                            }
                        } else {
                            // Tier 3: catastrophic failure (0 valid or majority failed after retry) -> DEGRADED
                            violation = !structuralErr.isBlank()
                                    ? structuralErr
                                    : (!remainingFailures.isEmpty()
                                    ? String.join("; ", remainingFailures.values())
                                    : "结构化交付物校验未通过");
                            renderResult = StructuredAuthorRenderer.RenderResult.failed(violation);
                        }
                    }
                } else {
                    renderResult = verifyOutput(false, definition.graphId(), authorContractVersion, rawDraft,
                            factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                    if (!renderResult.valid()) {
                        violation = renderResult.violationReason();
                        retried = true;
                        String retryRaw = retryAuthorOnce(
                                runModel, authorScope, stablePrompt, violation, rawDraft,
                                factBundle, knowledgeEvidence, false, planBudgetNumbers);
                        if (!retryRaw.isBlank()) {
                            StructuredAuthorRenderer.RenderResult retryResult = verifyOutput(
                                    false, definition.graphId(), authorContractVersion, retryRaw,
                                    factBundle, knowledgeEvidence, periodDays,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                            if (retryResult.valid()) {
                                renderResult = retryResult;
                                violation = "";
                            } else {
                                violation = retryResult.violationReason();
                            }
                        }
                    }
                }
                recorder.endSpan(verifySpan,
                        violation.isEmpty() ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_FAILED,
                        violation.isEmpty() ? "" : "VALIDATION",
                        violation.isEmpty() ? verifySpanSummary : "L2 校验未通过，触发降级");
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED,
                        classified.spanErrorCategory(), "L2 校验异常");
                failureKind = resolveL2FailureKind(classified);
                failureReason = resolveL2FailureReason(classified);
            }
        }

        boolean degraded = !failureKind.isEmpty() || renderResult == null || !renderResult.valid();
        String finalDelivery;
        String headline = "";
        List<String> plainActions = List.of();
        String guardrailTripped = "";
        String degradedReason = "";
        String factConstraint = "";

        if (!degraded) {
            finalDelivery = renderResult.markdown();
            headline = renderResult.headline();
            plainActions = renderResult.plainActions();
            AgentModelCallScope finalizeScope = new AgentModelCallScope(
                    definition.graphId(), roleCode, finalAuthor.name(),
                    AgentTrajectoryEvent.FINALIZE, recorder, guardrail);
            runModel.recordFinalize(finalizeScope, finalDelivery);
        } else {
            if (!failureKind.isEmpty()) {
                guardrailTripped = failureKind;
                degradedReason = failureReason;
            } else {
                guardrailTripped = AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT;
                factConstraint = violation.isBlank() ? "结构化交付物校验未通过" : violation;
                degradedReason = templates.deliveryFactConstraintFallback(factConstraint);
            }
            String fallbackBody = fallbackMarkdownSupplier.get();
            finalDelivery = AgentGraphResult.DEGRADE_LABEL + degradedReason + "\n\n" + fallbackBody;
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE, finalAuthor.name(), runModel.getModelName(),
                    "", finalDelivery, guardrailTripped);
        }

        long promptTokens = recorder.providerPromptTokens();
        long completionTokens = recorder.providerCompletionTokens();
        long totalTokens = promptTokens + completionTokens + recorder.estimatedTokens();

        AgentOrchestration orchestration = new AgentOrchestration(
                definition.graphId(),
                roleCode,
                1,
                recorder.llmCallCount(),
                promptTokens,
                completionTokens,
                totalTokens,
                finalAuthor.name(),
                guardrailTripped,
                degraded,
                degradedReason);

        AgentGraphResult graphResult = new AgentGraphResult(
                definition.graphId(),
                degraded ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                finalDelivery,
                orchestration,
                recorder.events());

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                graphResult, AgentCompatibilityFormatter.Narrative.empty(), retried, factConstraint);

        return new AuthorOutcome(
                graphResult, assembly, finalDelivery, headline, plainActions,
                degraded, guardrailTripped, degradedReason);
    }

    private StructuredAuthorRenderer.RenderResult verifyOutput(
            boolean structuredMode,
            String graphId,
            String authorContractVersion,
            String rawOutput,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        if (structuredMode) {
            return structuredAuthorRenderer.renderAndVerify(
                    graphId, authorContractVersion, rawOutput, factBundle, knowledgeEvidence,
                    periodDays, diagnosticTimingNumbers, planBudgetNumbers);
        }
        // Direct Markdown rollback mode (§16.2)
        if (rawOutput == null || rawOutput.isBlank()) {
            return StructuredAuthorRenderer.RenderResult.failed("交付物为空");
        }
        String cleaned = AgentGraphResultAssembler.normalizeDeliveryStructure(
                RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(rawOutput)));
        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(authorContractVersion);
        String violation = studentV2
                ? verifyStudentV2DirectMarkdown(
                        cleaned, factBundle, knowledgeEvidence, periodDays,
                        diagnosticTimingNumbers, planBudgetNumbers)
                : verifier.deliveryViolation(cleaned, factBundle, knowledgeEvidence, periodDays);
        if (!violation.isEmpty()) {
            return StructuredAuthorRenderer.RenderResult.failed(violation);
        }
        if (AgentGraphResultAssembler.isFencedBareList(cleaned)) {
            return StructuredAuthorRenderer.RenderResult.failed("交付物不是完整报告");
        }
        if (StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && !AgentGraphResultAssembler.isCompleteReport(cleaned)) {
            return StructuredAuthorRenderer.RenderResult.failed("学员交付物未写完整");
        }
        return StructuredAuthorRenderer.RenderResult.ok(cleaned, "", List.of());
    }

    private String verifyStudentV2DirectMarkdown(
            String cleanedMarkdown,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        Map<String, String> keyByTitle = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(
                StructuredAuthorContract.STUDENT_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)) {
            keyByTitle.put(spec.title(), spec.key());
        }
        String currentKey = "";
        StringBuilder currentSection = new StringBuilder();
        for (String line : cleanedMarkdown.split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.startsWith("## ")) {
                if (currentSection.length() > 0) {
                    String err = verifyDirectSection(currentKey, currentSection.toString(),
                            factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                    if (!err.isEmpty()) {
                        return err;
                    }
                    currentSection.setLength(0);
                }
                currentKey = keyByTitle.getOrDefault(trimmed.substring(3).strip(), "");
            }
            if (currentSection.length() > 0) {
                currentSection.append('\n');
            }
            currentSection.append(line);
        }
        if (currentSection.length() > 0) {
            return verifyDirectSection(currentKey, currentSection.toString(),
                    factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
        }
        return "";
    }

    private String verifyDirectSection(
            String sectionKey,
            String sectionText,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        Set<String> allowed = StructuredAuthorRenderer.allowedBudgetForStudentV2Section(
                sectionKey, diagnosticTimingNumbers, planBudgetNumbers);
        String violation = verifier.deliveryViolation(
                sectionText, factBundle, knowledgeEvidence, periodDays, allowed);
        return violation.isEmpty() ? "" : (sectionKey.isEmpty() ? violation : "[" + sectionKey + "] " + violation);
    }

    private String retryAuthorOnce(
            TracedChatModel runModel,
            AgentModelCallScope scope,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            String violation,
            String previousRaw,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            boolean structuredMode,
            Set<String> planBudgetNumbers) {
        try {
            String factDigest = AgentGraphResultAssembler.factDigestBlock(
                    verifier.deliveryVocabulary(factBundle, knowledgeEvidence));
            StringBuilder retryUser = new StringBuilder();
            retryUser.append("上一版输出未通过服务端校验：").append(violation).append('\n');
            if (structuredMode) {
                retryUser.append("请严格修正并仅输出合法的完整 JSON 对象，包含全部必需 sections 且不得自创章节，")
                        .append("所有数字逐字照抄服务端事实并保持键值成对匹配，仅使用只读动作。\n");
            } else {
                retryUser.append("请严格修正并输出完整 Markdown 报告，所有数字逐字照抄服务端事实，仅使用只读动作。\n");
            }
            if (planBudgetNumbers != null && !planBudgetNumbers.isEmpty()) {
                retryUser.append("允许在规划与行动分节引用的计划预算数字（weakness_breakdown 节严禁引用；diagnosis_overview 节仅可引用数据库事实与诊断时效数字，严禁混入每日题量配额）：")
                        .append(String.join(", ", planBudgetNumbers))
                        .append('\n');
            }
            if (!factDigest.isBlank()) {
                retryUser.append('\n').append(factDigest).append('\n');
            }
            if (previousRaw != null && !previousRaw.isBlank()) {
                String bounded = previousRaw.length() > 3000 ? previousRaw.substring(0, 3000) : previousRaw;
                retryUser.append("\n上一版输出供修订参考：\n").append(bounded);
            }

            List<Message> messages = List.of(
                    new SystemMessage(stablePrompt.staticSystemPrefix()),
                    new UserMessage(stablePrompt.dynamicUserSuffix()),
                    new UserMessage(retryUser.toString()));
            ChatResponse retryResp = runModel.call(new Prompt(messages), scope);
            return extractText(retryResp);
        } catch (RuntimeException ex) {
            log.warn("l2_author_retry_failed errorType={}", ex.getClass().getSimpleName());
            return "";
        }
    }

    private String retryFailedSectionsOnce(
            TracedChatModel runModel,
            AgentModelCallScope scope,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            String graphId,
            String contractVersion,
            Map<String, String> failedViolations,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        try {
            Map<String, String> titleByKey = new LinkedHashMap<>();
            for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(graphId, contractVersion)) {
                titleByKey.put(spec.key(), spec.title());
            }
            String factDigest = AgentGraphResultAssembler.factDigestBlock(
                    verifier.deliveryVocabulary(factBundle, knowledgeEvidence));
            StringBuilder retryUser = new StringBuilder();
            retryUser.append("仅有以下少数章节未通过服务端校验，请**仅重写这些失败章节**（无需重复已通过的其它章节）：\n");
            failedViolations.forEach((key, reason) -> retryUser
                    .append("- key=`").append(key).append("`（标题：")
                    .append(titleByKey.getOrDefault(key, key)).append("）：").append(reason).append('\n'));
            retryUser.append("请仅输出合法 JSON：{\"sections\": [{\"key\": \"...\", \"title\": \"...\", \"markdown\": \"...\"}]}，")
                    .append("所有数字逐字照抄服务端事实并保持键值成对匹配，仅使用只读动作。\n");
            boolean studentGraph = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId);
            if (diagnosticTimingNumbers != null && !diagnosticTimingNumbers.isEmpty()) {
                retryUser.append(studentGraph
                                ? "诊断节（diagnosis_overview）允许引用的时效与考纲数字："
                                : "允许引用的客观口径数字：")
                        .append(String.join(", ", diagnosticTimingNumbers)).append('\n');
            }
            if (planBudgetNumbers != null && !planBudgetNumbers.isEmpty()) {
                retryUser.append(studentGraph
                                ? "规划与行动节允许引用的计划预算数字（weakness_breakdown 节严禁引用）："
                                : "允许引用的辅助口径数字：")
                        .append(String.join(", ", planBudgetNumbers)).append('\n');
            }
            if (!factDigest.isBlank()) {
                retryUser.append('\n').append(factDigest).append('\n');
            }

            List<Message> messages = List.of(
                    new SystemMessage(stablePrompt.staticSystemPrefix()),
                    new UserMessage(stablePrompt.dynamicUserSuffix()),
                    new UserMessage(retryUser.toString()));
            ChatResponse retryResp = runModel.call(new Prompt(messages), scope);
            return extractText(retryResp);
        } catch (RuntimeException ex) {
            log.warn("l2_author_partial_retry_failed errorType={}", ex.getClass().getSimpleName());
            return "";
        }
    }

    private static Map<String, String> splitMarkdownIntoSections(
            String graphId, String contractVersion, String markdown) {
        Map<String, String> sections = new LinkedHashMap<>();
        if (markdown == null || markdown.isBlank()) {
            return sections;
        }
        Map<String, String> keyByTitle = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(graphId, contractVersion)) {
            keyByTitle.put(spec.title(), spec.key());
        }
        String currentKey = "";
        StringBuilder body = new StringBuilder();
        for (String line : markdown.replace("\r\n", "\n").split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.startsWith("## ")) {
                if (!currentKey.isEmpty() && !body.toString().isBlank()) {
                    sections.put(currentKey, body.toString().trim());
                }
                currentKey = keyByTitle.getOrDefault(trimmed.substring(3).strip(), "");
                body.setLength(0);
                continue;
            }
            if (!currentKey.isEmpty()) {
                if (body.length() > 0) {
                    body.append('\n');
                }
                body.append(line);
            }
        }
        if (!currentKey.isEmpty() && !body.toString().isBlank()) {
            sections.put(currentKey, body.toString().trim());
        }
        return sections;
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

        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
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

    private StablePrefixPromptBuilder.StablePrefixPrompt buildAuthorPrompt(
            String graphId,
            AgentGraphDefinition.Expert finalAuthor,
            boolean structuredMode,
            String contractVersion,
            List<String> sharedWritingContract,
            String focusOrGoal,
            String periodDescription,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        String roleDef = finalAuthor.systemPrompt() == null ? "" : finalAuthor.systemPrompt();
        List<String> effectiveContract = sharedWritingContract == null ? List.of() : sharedWritingContract;
        if (structuredMode) {
            roleDef = roleDef.replace(LEGACY_NO_JSON_LINE, "");
            effectiveContract = effectiveContract.stream()
                    .filter(line -> line != null && !line.contains("不要输出 JSON"))
                    .toList();
        }
        String jsonSchema = structuredMode ? StructuredAuthorContract.jsonSchemaInstruction(graphId) : "";

        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());

        String ragText = ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()
                ? ""
                : String.join("\n", ragResult.snippets());
        String alertNote = distilled.caveats().isEmpty() ? "" : String.join("；", distilled.caveats());

        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
                contractVersion,
                roleDef,
                effectiveContract,
                jsonSchema,
                focusOrGoal,
                periodDescription,
                factCutoffAt == null ? "" : factCutoffAt.toString(),
                scopeNote,
                factsMap,
                ragText,
                alertNote));
    }

    // ------------------------------------------------------------------
    // Student fact bundle & deterministic fallbacks
    // ------------------------------------------------------------------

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

    /**
     * 学员端 v2 事实包：保留 {@code wrong_book_chapter_count} 作为唯一含 {@code chapter} 的聚合类别，
     * 新增画像标量指标一律使用非 {@code chapter} 类别，严防污染 {@code FactPairRule} 章节键值绑定。
     */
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

    private static String buildStudentNoDataMarkdown(int subject) {
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        return """
                ## 每日题量

                当前%s暂无模拟考试与错题记录，建议从常规刷题与一次全真模拟起步，先定位薄弱章节。

                ## 复习频次

                建议保持常规复习节奏，每次模拟后及时核对错题。

                ## 错题类型分布

                当前错题本暂无错题记录，完成练习后系统将自动归类题型分布。

                ## 薄弱章节分布

                当前暂无薄弱章节记录，建议完成一次全真模拟考试以识别重点章节。

                ## 针对性练习动作

                动作：完成一次%s全真模拟并核对错题；目标：建立个人薄弱章节基线；完成标准：完成整套模拟并记录易错点。

                ## 每日练习建议

                第一阶段：按顺序熟悉教材核心考点，时长档位短，完成标准为理解基本交规概念。
                第二阶段：完成专项刷题并将错题加入错题本，时长档位常规，完成标准为错题有明确复盘记录。
                第三阶段：开展全真模拟并核对错因，时长档位常规，完成标准为连续两次稳定达标。

                ## 下一步行动

                1. 开展一次%s全真模拟考试，观察整体掌握情况。
                2. 核对模拟中出现的错题并做好记录留档。
                3. 针对薄弱章节持续复练并比对后续成绩变化。
                """.formatted(subjectLabel, subjectLabel, subjectLabel).trim();
    }

    private static String buildStudentFallbackMarkdown(
            int subject, DeterministicFactSnapshot.StudentFactsSnapshot snapshot) {
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String chapters = wrongBook != null && !wrongBook.chapterCounts().isEmpty()
                ? String.join("、", wrongBook.chapterCounts().keySet())
                : (stats.weakChapters().isEmpty() ? "基础交规章节" : String.join("、", stats.weakChapters()));
        String types = wrongBook != null && !wrongBook.typeCounts().isEmpty()
                ? String.join("、", wrongBook.typeCounts().keySet())
                : (stats.weakQuestionTypes().isEmpty() ? "常见题型" : String.join("、", stats.weakQuestionTypes()));
        return """
                ## 每日题量

                本次分析范围内%s模拟考试共%d次，平均分%s分，通过率%s%%。

                ## 复习频次

                建议保持中档复习频次，按常规节奏分批复练并持续观察成绩趋势。

                ## 错题类型分布

                错题主要集中在%s，请按错题本逐类复练。

                ## 薄弱章节分布

                薄弱章节集中在%s，建议优先巩固高频出错章节。

                ## 针对性练习动作

                动作：复练%s相关错题；目标：优先巩固高频错题章节；完成标准：同类型题能连续两次做对。

                ## 每日练习建议

                第一阶段：复练薄弱章节错题，时长档位常规，完成标准为错题能独立答对。
                第二阶段：复习易错题型考点，时长档位短，完成标准为易混概念不再混淆。
                第三阶段：核对复练记录并观察模拟成绩变化，时长档位常规，完成标准为连续两次答对。

                ## 下一步行动

                1. 核对%s错题记录并确认错因归类。
                2. 针对%s薄弱题型开展专项复练并观察正确率变化。
                3. 持续记录后续模拟考试成绩并做好复盘留档。
                """.formatted(
                subjectLabel, stats.examCount(),
                BigDecimal.valueOf(stats.averageScore()).stripTrailingZeros().toPlainString(),
                BigDecimal.valueOf(stats.passRate()).stripTrailingZeros().toPlainString(),
                types, chapters, chapters, chapters, types).trim();
    }

    private static String buildStudentV2NoDataMarkdown(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal) {
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String countdownDesc = budget.daysToExam() == null
                ? "当前暂未设定具体考期，建议按稳步三阶段推进"
                : "当前距目标考期还有" + budget.daysToExam() + "天，属于" + diagnostic.timePressure().label() + "节奏";
        String prefDesc = (prefs == null || prefs.isEmpty())
                ? "默认按每日" + budget.dailyMinutes() + "分钟的" + budget.paceChineseLabel() + "节奏规划"
                : prefs.toChineseSummary();
        String goalDesc = (sanitizedGoal == null || sanitizedGoal.isBlank())
                ? "提升理论考试通过率" : sanitizedGoal;

        StringBuilder stagesMd = new StringBuilder();
        for (StudentPlanBudget.PlanStage stage : budget.stages()) {
            stagesMd.append("- **").append(stage.phaseLabel()).append("**：")
                    .append(stage.focus()).append("；过关标准：").append(stage.milestone()).append("。\n");
        }

        return """
                ## 学情诊断与现状定位

                当前%s暂无模拟考试与错题本记录，处于%s阶段。%s。建议先完成一次全真模拟测试，建立个人章节与题型基线后再精准提分。

                ## 针对你的备考要求

                - 你的备考目标为「%s」，个性化设置：%s。
                - 结合每日%d分钟的可投入时长，系统已为你测算起步练习量，帮助你零压力快速进入状态。本助手仅生成只读备考计划，不代为执行任何写操作。

                ## 薄弱环节深度拆解

                当前错题本与模拟考试尚无历史错题分布记录，暂未识别出高频出错章节与顽固错题。完成首次全真模拟或顺序刷题后，系统将自动归类你的薄弱章节与题型。

                ## 分阶段量化备考排期

                每日学习时长%d分钟，建议每日完成%d道专项练习题，每周安排%d次全真模拟，以%d分及格线为基础、%d分稳妥线为目标：
                %s
                ## 专项练习与防丢分技巧

                - 动作：按章节顺序完成%s基础考点练习，并将易混题加入重点标记；目标：快速熟悉常见交规与标志含义；完成标准：完成首次整套模拟并核对全部错题。
                - 动作：答题时控制审题节奏，重点区分易混关键字；目标：避免前期养成抢答粗心习惯；完成标准：模拟交卷后逐条记录错因。

                ## 下一步行动

                1. 前往模拟考试完成一次%s全真模拟，建立个人初始成绩与薄弱章节基线。
                2. 按每日%d分钟、每日%d题的起步节奏持续复习，及时核对练习中出现的错题。
                3. 每周坚持%d次全真模拟并观察分数走势，稳步向%d分及格线与%d分稳妥线迈进。
                """.formatted(
                subjectLabel,
                diagnostic.readinessLevel().label(),
                countdownDesc,
                goalDesc,
                prefDesc,
                budget.dailyMinutes(),
                budget.dailyMinutes(),
                budget.dailyTotalQuestions(),
                budget.mockExamsPerWeek(),
                budget.targetPassScore(),
                budget.targetSafeScore(),
                stagesMd.toString().trim(),
                subjectLabel,
                subjectLabel,
                budget.dailyMinutes(),
                budget.dailyTotalQuestions(),
                budget.mockExamsPerWeek(),
                budget.targetPassScore(),
                budget.targetSafeScore()).trim();
    }

    private static String buildStudentV2FallbackMarkdown(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal) {
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String avgScore = BigDecimal.valueOf(stats.averageScore()).stripTrailingZeros().toPlainString();
        String passRate = BigDecimal.valueOf(stats.passRate()).stripTrailingZeros().toPlainString();
        String chapters = wrongBook != null && !wrongBook.chapterCounts().isEmpty()
                ? String.join("、", wrongBook.chapterCounts().keySet())
                : (stats.weakChapters().isEmpty() ? "基础交规章节" : String.join("、", stats.weakChapters()));
        String types = wrongBook != null && !wrongBook.typeCounts().isEmpty()
                ? String.join("、", wrongBook.typeCounts().keySet())
                : (stats.weakQuestionTypes().isEmpty() ? "常见题型" : String.join("、", stats.weakQuestionTypes()));
        String countdownClause = budget.daysToExam() == null
                ? "暂未设定固定考期"
                : "距目标考期" + budget.daysToExam() + "天";
        String paceClause = diagnostic.averageSecondsPerQuestion() == null
                ? diagnostic.paceDiagnosis().label()
                : "平均每题耗时" + diagnostic.averageSecondsPerQuestion() + "秒（" + diagnostic.paceDiagnosis().label() + "）";
        String prefDesc = (prefs == null || prefs.isEmpty())
                ? "每日" + budget.dailyMinutes() + "分钟、" + budget.paceChineseLabel() + "节奏"
                : prefs.toChineseSummary();
        String goalDesc = (sanitizedGoal == null || sanitizedGoal.isBlank())
                ? "提升理论考试通过率" : sanitizedGoal;

        StringBuilder weaknessDetail = new StringBuilder();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            List<String> parts = new ArrayList<>();
            wrongBook.chapterCounts().forEach((ch, cnt) -> parts.add(ch + cnt + "题"));
            weaknessDetail.append("- 薄弱章节错题分布：").append(String.join("，", parts)).append("。\n");
        } else {
            weaknessDetail.append("- 薄弱章节集中在").append(chapters).append("，建议优先复练巩固。\n");
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            List<String> typeParts = new ArrayList<>();
            wrongBook.typeCounts().forEach((t, cnt) -> typeParts.add(t + cnt + "题"));
            weaknessDetail.append("- 错题题型分布：").append(String.join("，", typeParts)).append("。\n");
        } else {
            weaknessDetail.append("- 薄弱题型集中在").append(types).append("。\n");
        }
        if (wrongBook != null && wrongBook.stubbornQuestionCount() > 0) {
            weaknessDetail.append("- 顽固错题共").append(wrongBook.stubbornQuestionCount())
                    .append("题（反复出错需优先清零）。\n");
        }
        if (!diagnostic.highRiskOverlapChapters().isEmpty()) {
            weaknessDetail.append("- 高危交集章节（既高频出错又自标重点/收藏）：")
                    .append(String.join("、", diagnostic.highRiskOverlapChapters())).append("。");
        }

        StringBuilder stagesMd = new StringBuilder();
        for (StudentPlanBudget.PlanStage stage : budget.stages()) {
            stagesMd.append("- **").append(stage.phaseLabel()).append("**：")
                    .append(stage.focus()).append("；过关标准：").append(stage.milestone()).append("。\n");
        }

        return """
                ## 学情诊断与现状定位

                本次分析范围内%s累计模拟%d次，平均分%s分，通过率%s%%，备考就绪度为「%s」。答题节奏表现：%s；%s，需围绕核心薄弱点集中提分。

                ## 针对你的备考要求

                - 针对你的备考目标「%s」与偏好设置（%s），本次计划按每日%d分钟、%s节奏落实量化训练。
                - 本助手仅提供只读学习诊断与备考排期，不执行任何写入或状态修改操作。

                ## 薄弱环节深度拆解

                %s

                ## 分阶段量化备考排期

                每日学习时长%d分钟，每日总题量%d题（其中错题复练%d题、专项练习%d题），每周全真模拟%d次，达标线为%d分及格、%d分稳妥：
                %s

                ## 专项练习与防丢分技巧

                - 动作：优先复练%s相关错题与顽固错题；目标：打通高频失分章节；完成标准：同类型错题能够连续两次独立答对。
                - 动作：针对%s题型结合自身节奏审题练习；目标：降低易混选项与审题失误；完成标准：完整模拟稳定达到%d分以上。

                ## 下一步行动

                1. 先核对%s薄弱章节的错题与顽固错题，按每日%d题错题复练配额逐批清理并记录错因。
                2. 按每日%d分钟、每日%d题总题量开展%s专项复练，观察正确率变化。
                3. 每周坚持%d次全真模拟并比对分数走势，持续复盘新增错题直至稳定达到%d分稳妥线。
                """.formatted(
                subjectLabel, stats.examCount(), avgScore, passRate,
                diagnostic.readinessLevel().label(), paceClause, countdownClause,
                goalDesc, prefDesc, budget.dailyMinutes(), budget.paceChineseLabel(),
                weaknessDetail.toString().trim(),
                budget.dailyMinutes(), budget.dailyTotalQuestions(),
                budget.dailyWrongReviewQuota(), budget.dailyTargetedPracticeQuota(),
                budget.mockExamsPerWeek(), budget.targetPassScore(), budget.targetSafeScore(),
                stagesMd.toString().trim(),
                chapters, types, budget.targetPassScore(),
                chapters, budget.dailyWrongReviewQuota(),
                budget.dailyMinutes(), budget.dailyTotalQuestions(), types,
                budget.mockExamsPerWeek(), budget.targetSafeScore()).trim();
    }

    private static boolean isTransientProviderFailure(ClassifiedFailure classified) {
        if (classified == null) {
            return false;
        }
        return classified.category() == FailureCategory.PROVIDER_TIMEOUT
                || classified.category() == FailureCategory.PROVIDER_RATE_LIMIT
                || classified.category() == FailureCategory.INTERNAL;
    }

    private static boolean canRetryTransientAuthor(long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        return remaining.toMillis() >= MIN_TRANSIENT_RETRY_BUDGET_MS;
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

    private String buildRoleFallbackMarkdown(
            String graphId, RoleAgentAnalysisType analysisType, RoleAgentFactBundle bundle) {
        if (StructuredAuthorContract.ADMIN_GRAPH_ID.equals(graphId)) {
            return buildAdminFallbackMarkdown(analysisType, bundle);
        }
        String baseSummary = templates.summary(analysisType, bundle);
        if (StructuredAuthorContract.COACH_GRAPH_ID.equals(graphId)) {
            return buildCoachV1FallbackMarkdown(bundle, baseSummary);
        }
        if (StructuredAuthorContract.SCHOOL_GRAPH_ID.equals(graphId)) {
            return buildSchoolV1FallbackMarkdown(bundle, baseSummary);
        }
        List<StructuredAuthorContract.SectionSpec> specs = StructuredAuthorContract.sectionsFor(graphId);
        if (specs.isEmpty()) {
            return baseSummary;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < specs.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append("## ").append(specs.get(i).title()).append("\n\n");
            sb.append(i == 0 ? baseSummary + "。" : "请结合服务端实时业务事实逐项核对并按常规周期持续观察。");
        }
        return sb.toString();
    }

    private static String buildCoachV1FallbackMarkdown(RoleAgentFactBundle bundle, String baseSummary) {
        StringBuilder groups = new StringBuilder();
        if (bundle != null && bundle.studentRisks() != null && !bundle.studentRisks().isEmpty()) {
            bundle.studentRisks().stream().filter(Objects::nonNull).limit(8).forEach(row -> {
                groups.append("- **").append(row.displayName()).append("**：");
                if (row.latestMockScore() != null) {
                    groups.append("最近模拟 ").append(row.latestMockScore()).append(" 分");
                } else {
                    groups.append("当前处于学习阶段 ").append(row.learningStage() == null ? "在训" : row.learningStage());
                }
                groups.append("，建议人工复核近期练车与模拟表现。\n");
            });
        }
        if (groups.isEmpty()) {
            groups.append("- 当前名下在训学员已按服务端实时统计纳入常规跟进队列，请优先关注模考分数偏低与临考学员。");
        }
        return """
                ## 本期教学重点

                %s。

                ## 按优先级排序的学员分组建议

                %s

                ## 每个重点对应的训练动作

                - **理论巩固组**：督促错题积压或模拟成绩未稳达标的学员优先清理错题本，再完成全真模拟检验。
                - **实操与复考组**：针对临考或近期实考受阻学员，复盘易失分点并合理安排考前强化练车。

                ## 复习节奏

                按常规周度节奏持续核对名下学员的模拟成绩走势、预约出勤与培训记录，动态调整带教重点。
                """.formatted(baseSummary, groups.toString().trim()).trim();
    }

    private static String buildSchoolV1FallbackMarkdown(RoleAgentFactBundle bundle, String baseSummary) {
        StringBuilder issues = new StringBuilder();
        if (bundle != null && bundle.coachLoads() != null && !bundle.coachLoads().isEmpty()) {
            bundle.coachLoads().stream().filter(Objects::nonNull).limit(8).forEach(row -> issues
                    .append("- **").append(row.displayName()).append("**：在训学员 ")
                    .append(row.studentCount()).append(" 名、待办预约 ")
                    .append(row.upcomingAppointmentCount()).append(" 项、培训记录 ")
                    .append(row.trainingCount()).append(" 次，建议核对排班负荷与教学反馈。\n"));
        }
        if (issues.isEmpty()) {
            issues.append("- 结合本校招生审批、教练负荷与学员评价聚合指标，优先复核待处理积压与低评分反馈。");
        }
        int aggCount = bundle == null || bundle.aggregates() == null ? 0 : bundle.aggregates().size();
        return """
                ## 运营结论

                %s。

                ## 优先级问题清单

                %s

                ## 数据覆盖范围

                本次分析基于本校服务端只读运营聚合统计（覆盖 %d 条聚合指标与在职教练负荷/评价记录），不含敏感个人隐私明细。
                """.formatted(baseSummary, issues.toString().trim(), aggCount).trim();
    }

    private String buildAdminFallbackMarkdown(
            RoleAgentAnalysisType analysisType, RoleAgentFactBundle bundle) {
        List<RoleAgentFactRows.AggregateRow> rows = bundle == null || bundle.aggregates() == null
                ? List.of()
                : bundle.aggregates().stream().filter(Objects::nonNull).toList();

        List<String> scaleBullets = new ArrayList<>();
        List<String> flowBullets = new ArrayList<>();
        List<String> qualityBullets = new ArrayList<>();
        List<String> aiBullets = new ArrayList<>();
        List<String> highRisks = new ArrayList<>();
        List<String> mediumRisks = new ArrayList<>();
        Set<String> seenLabels = new LinkedHashSet<>();
        Long staleThreshold = null;

        for (RoleAgentFactRows.AggregateRow row : rows) {
            String cat = row.category() == null ? "" : row.category().trim().toLowerCase(java.util.Locale.ROOT);
            if ("stale_threshold_days".equals(cat)) {
                staleThreshold = row.count();
                continue;
            }
            String display = AggregateLabelCatalog.displayAggregateNameForDashboard(row);
            String valText = AggregateLabelCatalog.isRateValue(row.value())
                    ? row.value().trim()
                    : row.count() + " 条";
            String itemText = "**" + display + "**：" + valText;
            if (!seenLabels.add(itemText)) {
                continue;
            }
            if (cat.startsWith("ai_") || "rag_index_status".equals(cat)) {
                aiBullets.add("- " + itemText);
            } else if (cat.contains("without_") || cat.startsWith("stale_")) {
                qualityBullets.add("- " + itemText);
            } else if (cat.contains("school") || cat.contains("coach") || cat.contains("student_onboarding")
                    || "user_count".equals(cat) || "question_count".equals(cat)) {
                scaleBullets.add("- " + itemText);
            } else {
                flowBullets.add("- " + itemText);
            }

            if (row.count() > 0 && !AggregateLabelCatalog.isRateValue(row.value())) {
                String upperVal = row.value() == null ? "" : row.value().trim().toUpperCase(java.util.Locale.ROOT);
                if (cat.contains("without_") || cat.startsWith("stale_") || "ai_failure_total".equals(cat)
                        || "FAILED".equals(upperVal) || "ERROR".equals(upperVal) || "MISSING".equals(upperVal)) {
                    highRisks.add("- **高优先级** — " + display + "（" + row.count() + " 条）：需优先核查关联完整性或异常失败原因。");
                } else if ("PENDING".equals(upperVal) || "REJECTED".equals(upperVal) || "DEGRADED".equals(upperVal)
                        || "ai_degraded_total".equals(cat)) {
                    mediumRisks.add("- **中优先级** — " + display + "（" + row.count() + " 条）：建议跟进审批流转或运行耗时波动。");
                }
            }
        }

        StringBuilder conclusion = new StringBuilder();
        appendTopItems(conclusion, "平台规模与入驻", scaleBullets, 4);
        appendTopItems(conclusion, "业务流转统计", flowBullets, 5);
        appendTopItems(conclusion, "数据质量与 AI 概况", qualityBullets, 3);
        appendTopItems(conclusion, "智能服务运行", aiBullets, 4);
        if (conclusion.isEmpty()) {
            conclusion.append("- 当前时间窗口内平台核心聚合指标已完成只读汇总，未发现异常个人明细外泄。");
        }

        StringBuilder riskSection = new StringBuilder();
        highRisks.stream().limit(4).forEach(line -> riskSection.append(line).append('\n'));
        mediumRisks.stream().limit(4).forEach(line -> riskSection.append(line).append('\n'));
        if (riskSection.isEmpty()) {
            riskSection.append("- **整体低风险**：当前统计周期内未检出高危孤儿数据或调用失败积压，各项平台指标处于可控区间。");
        }

        StringBuilder evidenceSection = new StringBuilder();
        List<String> allEvidence = new ArrayList<>();
        allEvidence.addAll(flowBullets);
        allEvidence.addAll(qualityBullets);
        allEvidence.addAll(aiBullets);
        allEvidence.addAll(scaleBullets);
        if (allEvidence.isEmpty()) {
            evidenceSection.append("- 依据服务端平台级只读聚合统计视图生成。");
        } else {
            allEvidence.stream().limit(8).forEach(line -> evidenceSection.append(line).append('\n'));
        }

        String thresholdNote = staleThreshold != null ? "（长期滞留判定阈值为 " + staleThreshold + " 天）" : "";
        String analysisLabel = analysisType == null ? "平台运营总览" : switch (analysisType) {
            case DATA_QUALITY_REVIEW -> "数据质量检查";
            case AI_GOVERNANCE_REVIEW -> "AI 治理检查";
            default -> "平台运营总览";
        };

        return """
                ## 治理结论

                %s

                ## 风险分级

                %s

                ## 证据来源

                %s

                ## 建议处置

                1. 优先人工复核上方高优先级与中优先级聚合指标对应的业务积压记录%s，核对各驾校审批与带教归属进度。
                2. 针对报名待处理、预约与报考状态分布，保持周期巡检与跨机构横向比对，及时排查流程滞留环节。
                3. 结合「运行诊断可视化」面板持续观察 AI 调用耗时、Token 消耗与知识库索引就绪状态，保障服务稳定。

                ## 数据覆盖范围

                本次「%s」共覆盖 %d 条服务端只读平台聚合统计记录，严格采用脱敏汇总口径，不包含任何学员或教练个人隐私明细。

                ## AI 治理检查中与本次编排自身相关的观察

                本次分析采用 L2 确定性并发取证与结构化章节校验管线，全程仅读取服务端平台聚合事实，未执行任何写操作或状态变更。
                """.formatted(
                conclusion.toString().trim(),
                riskSection.toString().trim(),
                evidenceSection.toString().trim(),
                thresholdNote,
                analysisLabel,
                rows.size()).trim();
    }

    private static void appendTopItems(StringBuilder sb, String groupLabel, List<String> bullets, int max) {
        if (bullets == null || bullets.isEmpty()) {
            return;
        }
        List<String> stripped = bullets.stream()
                .limit(max)
                .map(s -> s.startsWith("- ") ? s.substring(2) : s)
                .toList();
        if (!sb.isEmpty()) {
            sb.append('\n');
        }
        sb.append("- **").append(groupLabel).append("**：").append(String.join("；", stripped)).append("。");
    }

    private boolean isFactGroundedEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph != null && graph.isFactGroundedInsightsEnabled();
    }

    private boolean isAdminV2Enabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph != null && graph.isAdminV2Enabled();
    }

    private static String studentReportStyleHint(StudentPreferences prefs) {
        if (prefs == null || prefs.reportStyle() == null || prefs.reportStyle().isBlank()) {
            return "";
        }
        return switch (prefs.reportStyle().trim().toUpperCase(java.util.Locale.ROOT)) {
            case "CONCISE" -> "精简干练，直接给重点结论与高频行动。";
            case "ENCOURAGING" -> "温暖鼓励，肯定进步并给出清晰正向抓手。";
            default -> "清晰详实，讲透薄弱成因与可执行练习动作。";
        };
    }

    private L2Outcome executeAdminV2FactGrounded(
            long runId,
            AgentScope roleScope,
            RoleAgentAnalysisType analysisType,
            String focus,
            int periodDays,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot,
            RoleAgentFactBundle bundle,
            RoleAgentAnalysisResponse baseline,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        String roleCode = definition.roleCode();
        AdminGovernanceReport adminReport = adminMonitorEngine.evaluate(analysisType, bundle, periodDays);
        publishDashboardPreview(runId, roleCode, definition.graphId(),
                businessDashboardAssembler.assembleAdminV2(analysisType, bundle, adminReport, "", List.of()));

        FactCatalog catalog = FactCatalogBuilders.forAdmin(analysisType, bundle, adminReport, focus);
        StablePrefixPromptBuilder.StablePrefixPrompt fgPrompt = factGroundedPromptFactory.buildPrompt(
                catalog, focus, roleScope.scopeLabel(), List.of(), "");

        AuthorOutcome authorOutcome = invokeFactGroundedAuthor(
                runId, definition, finalAuthor, roleCode, catalog, fgPrompt,
                sanitized -> factGroundedReportComposer.composeAdmin(
                        analysisType, bundle, adminReport, catalog, sanitized),
                runModel, recorder, deadlineNanos);

        boolean anyDegraded = snapshot.degraded() || authorOutcome.degraded();
        BusinessDashboardView dashboard = businessDashboardAssembler.assembleAdminV2(
                analysisType, bundle, adminReport, authorOutcome.headline(), authorOutcome.plainActions());

        String summary = !authorOutcome.headline().isBlank()
                ? authorOutcome.headline() : dashboard.statusBadge().headline();
        String resultState = anyDegraded && "ANALYZED".equals(baseline.resultState())
                ? "PARTIAL" : baseline.resultState();
        List<String> caveats = mergeCaveats(baseline.dataCaveats(), snapshot.degraded());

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

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2Outcome(authorOutcome.graphResult(), authorOutcome.assembly(), bundle,
                null, response, reasonCode);
    }

    private AuthorOutcome invokeFactGroundedAuthor(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            FactCatalog catalog,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            java.util.function.Function<InsightSafetyGate.SanitizedInsights, String> reportComposerFn,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        recorder.useRunContext(authorRunContextFor(definition, finalAuthor.name(), remaining));
        recorder.beginTurn(1);
        recorder.useOutputKey(finalAuthor.outputKey());

        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(definition, recorder);
        AgentModelCallScope authorScope = new AgentModelCallScope(
                definition.graphId(), roleCode, finalAuthor.name(),
                AgentTrajectoryEvent.MODEL, recorder, guardrail);

        List<Message> baseMessages = List.of(
                new SystemMessage(stablePrompt.staticSystemPrefix()),
                new UserMessage(stablePrompt.dynamicUserSuffix()));
        ChatOptions structuredOptions = FactGroundedAuthorOptions.buildStructuredOptions(
                runModel.getProvider(), runModel.getModelName(), runModel.isDashScopeCompatibleEndpoint());
        ChatOptions plainOptions = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                runModel.getProvider(), runModel.getModelName());

        String rawDraft = "";
        String failureKind = "";
        String failureReason = "";
        boolean retried = false;
        boolean usedPlainOptions = false;

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.forRoleAgent(roleCode),
                    roleCode,
                    null,
                    null,
                    runId,
                    runModel.getProvider().name(),
                    runModel.getModelName(),
                    "COACH".equalsIgnoreCase(roleCode) || "SCHOOL".equalsIgnoreCase(roleCode) || "ADMIN".equalsIgnoreCase(roleCode)
                            ? "FLAGSHIP" : "STANDARD");
            if (budget.blocked()) {
                failureKind = "FINOPS_BUDGET_EXCEEDED";
                failureReason = budget.fallbackMessage();
            }
        }

        AgentTrajectoryRecorder.SpanHandle authorSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, finalAuthor.name(), "", "L2 轻量洞察合成");
        publishAuthorStarted(runId, roleCode, definition.graphId(), finalAuthor.name());
        String authorSpanStatus = failureKind.isEmpty()
                ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_SKIPPED;
        String authorSpanErr = failureKind.isEmpty() ? "" : failureKind;

        if (failureKind.isEmpty()) {
            try {
                ChatResponse firstResp = runModel.call(new Prompt(baseMessages, structuredOptions), authorScope);
                recorder.markFirstFeedbackIfUnset();
                rawDraft = extractText(firstResp);
                if (rawDraft.isBlank() && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    usedPlainOptions = true;
                    ChatResponse retryBlankResp = runModel.call(new Prompt(baseMessages, plainOptions), authorScope);
                    rawDraft = extractText(retryBlankResp);
                }
            } catch (RuntimeException ex) {
                if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)
                        && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    usedPlainOptions = true;
                    log.warn("l2_fact_grounded_http400_strip_options_retry graphId={} model={} errorType={}",
                            definition.graphId(), runModel.getModelName(), ex.getClass().getSimpleName());
                    try {
                        ChatResponse plainResp = runModel.call(new Prompt(baseMessages, plainOptions), authorScope);
                        recorder.markFirstFeedbackIfUnset();
                        rawDraft = extractText(plainResp);
                    } catch (RuntimeException retryEx) {
                        ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = retryClassified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(retryClassified);
                        failureReason = resolveL2FailureReason(retryClassified);
                    }
                } else {
                    ClassifiedFailure classified = FailureClassifier.classify(ex);
                    if (isTransientProviderFailure(classified) && canRetryTransientAuthor(deadlineNanos)) {
                        retried = true;
                        log.warn("l2_fact_grounded_transient_retry graphId={} category={} errorType={}",
                                definition.graphId(), classified.category(), ex.getClass().getSimpleName());
                        try {
                            ChatResponse retryResp = runModel.call(new Prompt(baseMessages, structuredOptions), authorScope);
                            recorder.markFirstFeedbackIfUnset();
                            rawDraft = extractText(retryResp);
                        } catch (RuntimeException retryEx) {
                            ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                            authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                            authorSpanErr = retryClassified.spanErrorCategory();
                            failureKind = resolveL2FailureKind(retryClassified);
                            failureReason = resolveL2FailureReason(retryClassified);
                        }
                    } else {
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = classified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(classified);
                        failureReason = resolveL2FailureReason(classified);
                    }
                }
            } finally {
                recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "L2 轻量洞察合成");
            }
        } else {
            recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "FinOps 预算熔断跳过模型调用");
        }

        InsightSafetyGate.SanitizedInsights sanitized = null;
        String violation = "";

        if (failureKind.isEmpty()) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_VERIFYING, finalAuthor.name(), null);
            AgentTrajectoryRecorder.SpanHandle verifySpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor.name(), "", "L2 分层安全门禁与骨架回填");
            try {
                sanitized = insightSafetyGate.parseAndSanitize(rawDraft, catalog);
                if (!sanitized.hasUsableContent() && !retried && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    List<Message> retryMessages = List.of(
                            new SystemMessage(stablePrompt.staticSystemPrefix()),
                            new UserMessage(stablePrompt.dynamicUserSuffix()),
                            new UserMessage("上一版输出未包含有效且通过安全校验的结构化洞察 JSON，请仅返回一个合法 JSON 对象，"
                                    + "包含 headline、focusAnswer、至少 1 条通过安全红线的 insights（严禁写操作自执行声明、敏感隐私、SQL、虚构人名）"
                                    + "以及 plainActions。"));
                    try {
                        ChatResponse retryResp = runModel.call(
                                new Prompt(retryMessages, usedPlainOptions ? plainOptions : structuredOptions),
                                authorScope);
                        String retryRaw = extractText(retryResp);
                        if (!retryRaw.isBlank()) {
                            sanitized = insightSafetyGate.parseAndSanitize(retryRaw, catalog);
                        }
                    } catch (RuntimeException retryEx) {
                        log.warn("l2_fact_grounded_verify_retry_failed graphId={} errorType={}",
                                definition.graphId(), retryEx.getClass().getSimpleName());
                    }
                }

                if (sanitized != null && sanitized.hasUsableContent()) {
                    String summary = (sanitized.repairedItemsCount() > 0 || sanitized.droppedFactIdsCount() > 0)
                            ? "L2 分层安全门禁通过（repaired_items=" + sanitized.repairedItemsCount()
                            + ", dropped_fact_ids=" + sanitized.droppedFactIdsCount() + "）"
                            : "L2 分层安全门禁通过";
                    recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", summary);
                } else {
                    violation = (sanitized != null && !sanitized.parseError().isBlank())
                            ? sanitized.parseError()
                            : "未产出通过安全门禁的有效洞察条目";
                    recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED, "VALIDATION",
                            "L2 分层安全门禁未通过，触发降级");
                }
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED,
                        classified.spanErrorCategory(), "L2 安全门禁异常");
                failureKind = resolveL2FailureKind(classified);
                failureReason = resolveL2FailureReason(classified);
            }
        }

        boolean degraded = !failureKind.isEmpty() || sanitized == null || !sanitized.hasUsableContent();
        String finalDelivery;
        String headline = "";
        List<String> plainActions = List.of();
        String guardrailTripped = "";
        String degradedReason = "";
        String factConstraint = "";

        if (!degraded) {
            finalDelivery = reportComposerFn.apply(sanitized);
            headline = sanitized.headline();
            plainActions = sanitized.plainActions();
            AgentModelCallScope finalizeScope = new AgentModelCallScope(
                    definition.graphId(), roleCode, finalAuthor.name(),
                    AgentTrajectoryEvent.FINALIZE, recorder, guardrail);
            runModel.recordFinalize(finalizeScope, finalDelivery);
        } else {
            if (!failureKind.isEmpty()) {
                guardrailTripped = failureKind;
                degradedReason = failureReason;
            } else {
                guardrailTripped = AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT;
                factConstraint = violation.isBlank() ? "未产出通过安全门禁的有效洞察条目" : violation;
                degradedReason = templates.deliveryFactConstraintFallback(factConstraint);
            }
            String fallbackBody = reportComposerFn.apply(InsightSafetyGate.SanitizedInsights.empty(degradedReason));
            finalDelivery = AgentGraphResult.DEGRADE_LABEL + degradedReason + "\n\n" + fallbackBody;
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE, finalAuthor.name(), runModel.getModelName(),
                    "", finalDelivery, guardrailTripped);
        }

        long promptTokens = recorder.providerPromptTokens();
        long completionTokens = recorder.providerCompletionTokens();
        long totalTokens = promptTokens + completionTokens + recorder.estimatedTokens();

        AgentOrchestration orchestration = new AgentOrchestration(
                definition.graphId(),
                roleCode,
                1,
                recorder.llmCallCount(),
                promptTokens,
                completionTokens,
                totalTokens,
                finalAuthor.name(),
                guardrailTripped,
                degraded,
                degradedReason);

        AgentGraphResult graphResult = new AgentGraphResult(
                definition.graphId(),
                degraded ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                finalDelivery,
                orchestration,
                recorder.events());

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                graphResult, AgentCompatibilityFormatter.Narrative.empty(), retried, factConstraint);

        return new AuthorOutcome(
                graphResult, assembly, finalDelivery, headline, plainActions,
                degraded, guardrailTripped, degradedReason);
    }

    public void setFinopsBudgetGuard(FinopsBudgetGuard finopsBudgetGuard) {
        this.finopsBudgetGuard = finopsBudgetGuard;
    }

    private boolean isStructuredAuthorEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null || graph.isStructuredAuthorEnabled();
    }

    private static AgentGraphDefinition.Expert finalAuthorOf(AgentGraphDefinition definition) {
        return definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("图 " + definition.graphId() + " 缺少 final author"));
    }

    static AgentGraphRunContext authorRunContextFor(
            AgentGraphDefinition definition,
            String finalAuthorName,
            Duration remaining) {
        long remainingMillis = remaining == null ? 0L : remaining.toMillis();
        if (remainingMillis <= 0L || finalAuthorName == null || finalAuthorName.isBlank()) {
            return AgentGraphRunContext.of(remaining);
        }
        long configuredReserve = definition == null || definition.guardrails() == null
                ? 0L
                : definition.guardrails().effectiveFinalAuthorReserveMillis(remainingMillis);
        // L2 has already completed SQL fact collection with 0 LLM calls, so the remaining
        // budget belongs solely to the final author (plus at most one retry). Grant up to
        // max(configuredReserve, min(60s, remaining * 60%)) instead of capping at 25s.
        long l2Preferred = Math.min(60_000L, Math.round(remainingMillis * 0.6d));
        long reserveMillis = Math.max(configuredReserve, l2Preferred);
        if (reserveMillis >= remainingMillis) {
            reserveMillis = Math.max(0L, remainingMillis - 1L);
        }
        if (reserveMillis <= 0L) {
            return AgentGraphRunContext.of(remaining);
        }
        return AgentGraphRunContext.withFinalAuthorReserve(
                remaining, finalAuthorName, Duration.ofMillis(reserveMillis));
    }

    private static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String resolveL2FailureKind(ClassifiedFailure classified) {
        if (classified == null) {
            return "provider";
        }
        if (classified.category() == FailureCategory.GUARDRAIL_TRIPPED) {
            return classified.graphKind();
        }
        if (classified.category() == FailureCategory.DEADLINE_EXCEEDED) {
            return AgentGraphGuardrail.MAX_DEADLINE;
        }
        return "provider";
    }

    private static String resolveL2FailureReason(ClassifiedFailure classified) {
        if (classified == null) {
            return "模型服务调用失败，已切换降级汇总输出";
        }
        if (classified.category() == FailureCategory.GUARDRAIL_TRIPPED) {
            return classified.degradedReason().isBlank()
                    ? "护栏触发，已切换降级汇总输出" : classified.degradedReason();
        }
        if (classified.category() == FailureCategory.DEADLINE_EXCEEDED) {
            return "运行预算不足，已切换降级汇总输出";
        }
        if (classified.category() == FailureCategory.PROVIDER_AUTH
                || classified.category() == FailureCategory.PROVIDER_RATE_LIMIT
                || classified.category() == FailureCategory.PROVIDER_TIMEOUT) {
            return classified.userMessage().isBlank()
                    ? "模型服务调用失败，已切换降级汇总输出" : classified.userMessage();
        }
        return "模型服务调用失败，已切换降级汇总输出";
    }

    private static List<String> mergeCaveats(List<String> existing, boolean partial) {
        List<String> out = new ArrayList<>(existing == null ? List.of() : existing);
        if (partial && !out.contains(DeterministicFactCollector.PARTIAL_FACTS_CAVEAT)) {
            out.add(DeterministicFactCollector.PARTIAL_FACTS_CAVEAT);
        }
        return List.copyOf(out);
    }

    private static String resolveReasonCode(
            boolean anyDegraded, AuthorOutcome authorOutcome, boolean partialFacts, boolean ragDegraded) {
        String code = DegradationPolicy.degradedReasonCode(
                anyDegraded,
                false,
                authorOutcome == null ? null : authorOutcome.guardrailTripped(),
                partialFacts,
                true);
        if ("UNKNOWN".equals(code) && ragDegraded) {
            return "RAG_UNAVAILABLE";
        }
        return code;
    }

    private void publishStage(long runId, String roleCode, String graphId,
                              String stage, String internalNode, Long durationMs) {
        if (eventHub != null) {
            eventHub.publishStageProgress(runId, roleCode, graphId, stage, internalNode, durationMs);
        }
    }

    private void publishAuthorStarted(long runId, String roleCode, String graphId, String authorNode) {
        if (eventHub != null) {
            eventHub.publishAuthorStarted(runId, roleCode, graphId, authorNode);
        }
    }

    private void publishDashboardPreview(long runId, String roleCode, String graphId,
                                         BusinessDashboardView preview) {
        if (eventHub != null && preview != null) {
            eventHub.publishDashboardPreview(runId, roleCode, graphId, preview);
        }
    }

    private record AuthorOutcome(
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            String delivery,
            String headline,
            List<String> plainActions,
            boolean degraded,
            String guardrailTripped,
            String degradedReason) {
    }
}
