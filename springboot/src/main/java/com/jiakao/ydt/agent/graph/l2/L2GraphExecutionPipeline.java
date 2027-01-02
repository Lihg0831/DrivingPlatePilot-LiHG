package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedPromptFactory;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedReportComposer;
import com.jiakao.ydt.agent.graph.l2.grounded.InsightSafetyGate;
import com.jiakao.ydt.agent.graph.l2.strategy.AdminL2PipelineStrategy;
import com.jiakao.ydt.agent.graph.l2.strategy.CoachL2PipelineStrategy;
import com.jiakao.ydt.agent.graph.l2.strategy.L2AuthorInvocationSupport;
import com.jiakao.ydt.agent.graph.l2.strategy.RoleL2ExecutionStrategy;
import com.jiakao.ydt.agent.graph.l2.strategy.SchoolL2PipelineStrategy;
import com.jiakao.ydt.agent.graph.l2.strategy.StudentL2PipelineStrategy;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.student.StudentDiagnosticEngine;
import com.jiakao.ydt.agent.student.StudentPlanBudgetCalculator;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * SPEC-04 FR-04-01 / FR-04-06 / FR-04-10 / T4-4 / T4-5：L2 确定性取证极速编排流水线（角色策略门面）。
 *
 * <p>职责按角色策略委托至 {@link com.jiakao.ydt.agent.graph.l2.strategy} 子包，
 * 保留全部既有构造器与公开契约，支持无 Spring 容器的纯单元测试直接实例化。</p>
 */
@Component
public class L2GraphExecutionPipeline {

    private final L2AuthorInvocationSupport invocationSupport;
    private final StudentL2PipelineStrategy studentStrategy;
    private final List<RoleL2ExecutionStrategy> roleStrategies;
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
                roleResultAssembler, ragContextAssembler, getIfAvailable(ragSearchService),
                verifier, templates, getIfAvailable(eventHub),
                getIfAvailable(diagnosticEngine), getIfAvailable(budgetCalculator),
                getIfAvailable(coachDetailCollector), getIfAvailable(coachMonitorEngine),
                getIfAvailable(schoolQualityCollector), getIfAvailable(schoolMonitorEngine),
                getIfAvailable(adminMonitorEngine), getIfAvailable(factGroundedPromptFactory),
                getIfAvailable(insightSafetyGate), getIfAvailable(factGroundedReportComposer));
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine, ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator,
            ObjectProvider<CoachStudentDetailCollector> coachDetailCollector, ObjectProvider<CoachStudentMonitorEngine> coachMonitorEngine,
            ObjectProvider<SchoolCoachQualityCollector> schoolQualityCollector, ObjectProvider<SchoolCoachMonitorEngine> schoolMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                getIfAvailable(ragSearchService), verifier, templates, getIfAvailable(eventHub),
                getIfAvailable(diagnosticEngine), getIfAvailable(budgetCalculator),
                getIfAvailable(coachDetailCollector), getIfAvailable(coachMonitorEngine),
                getIfAvailable(schoolQualityCollector), getIfAvailable(schoolMonitorEngine),
                null, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine, ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator,
            ObjectProvider<CoachStudentDetailCollector> coachDetailCollector, ObjectProvider<CoachStudentMonitorEngine> coachMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                getIfAvailable(ragSearchService), verifier, templates, getIfAvailable(eventHub),
                getIfAvailable(diagnosticEngine), getIfAvailable(budgetCalculator),
                getIfAvailable(coachDetailCollector), getIfAvailable(coachMonitorEngine), null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, ObjectProvider<AgentRunEventHub> eventHub,
            ObjectProvider<StudentDiagnosticEngine> diagnosticEngine, ObjectProvider<StudentPlanBudgetCalculator> budgetCalculator) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                getIfAvailable(ragSearchService), verifier, templates, getIfAvailable(eventHub),
                getIfAvailable(diagnosticEngine), getIfAvailable(budgetCalculator), null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, ObjectProvider<AgentRunEventHub> eventHub) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                getIfAvailable(ragSearchService), verifier, templates, getIfAvailable(eventHub), null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            ObjectProvider<RagSearchService> ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                getIfAvailable(ragSearchService), verifier, templates, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                ragSearchService, verifier, templates, null, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, AgentRunEventHub eventHub) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                ragSearchService, verifier, templates, eventHub, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine, StudentPlanBudgetCalculator budgetCalculator) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                ragSearchService, verifier, templates, eventHub, diagnosticEngine, budgetCalculator, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine, StudentPlanBudgetCalculator budgetCalculator,
            CoachStudentDetailCollector coachDetailCollector, CoachStudentMonitorEngine coachMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                ragSearchService, verifier, templates, eventHub, diagnosticEngine, budgetCalculator,
                coachDetailCollector, coachMonitorEngine, null, null);
    }

    public L2GraphExecutionPipeline(
            AiAgentProperties properties, DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode, ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer, BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler, RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService, RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates, AgentRunEventHub eventHub,
            StudentDiagnosticEngine diagnosticEngine, StudentPlanBudgetCalculator budgetCalculator,
            CoachStudentDetailCollector coachDetailCollector, CoachStudentMonitorEngine coachMonitorEngine,
            SchoolCoachQualityCollector schoolQualityCollector, SchoolCoachMonitorEngine schoolMonitorEngine) {
        this(properties, deterministicFactCollector, conditionalKnowledgeSearchNode, toolResultProjector,
                structuredAuthorRenderer, businessDashboardAssembler, roleResultAssembler, ragContextAssembler,
                ragSearchService, verifier, templates, eventHub, diagnosticEngine, budgetCalculator,
                coachDetailCollector, coachMonitorEngine, schoolQualityCollector, schoolMonitorEngine,
                null, null, null, null);
    }

    private static <T> T getIfAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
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
        AiAgentProperties safeProps = Objects.requireNonNull(properties, "properties");
        FactGroundedReportComposer safeComposer = factGroundedReportComposer == null
                ? new FactGroundedReportComposer() : factGroundedReportComposer;
        this.invocationSupport = new L2AuthorInvocationSupport(
                safeProps,
                Objects.requireNonNull(deterministicFactCollector, "deterministicFactCollector"),
                Objects.requireNonNull(conditionalKnowledgeSearchNode, "conditionalKnowledgeSearchNode"),
                Objects.requireNonNull(toolResultProjector, "toolResultProjector"),
                Objects.requireNonNull(structuredAuthorRenderer, "structuredAuthorRenderer"),
                Objects.requireNonNull(businessDashboardAssembler, "businessDashboardAssembler"),
                Objects.requireNonNull(roleResultAssembler, "roleResultAssembler"),
                Objects.requireNonNull(ragContextAssembler, "ragContextAssembler"),
                ragSearchService,
                verifier == null ? new RoleAgentNarrativeVerifier() : verifier,
                templates == null ? new RoleAgentNarrativeTemplates() : templates,
                eventHub,
                factGroundedPromptFactory == null ? new FactGroundedPromptFactory() : factGroundedPromptFactory,
                insightSafetyGate == null ? new InsightSafetyGate() : insightSafetyGate);
        this.studentStrategy = new StudentL2PipelineStrategy(
                invocationSupport,
                diagnosticEngine == null ? new StudentDiagnosticEngine() : diagnosticEngine,
                budgetCalculator == null ? new StudentPlanBudgetCalculator() : budgetCalculator,
                safeComposer);
        this.roleStrategies = List.of(
                new CoachL2PipelineStrategy(
                        invocationSupport,
                        coachDetailCollector,
                        coachMonitorEngine == null ? new CoachStudentMonitorEngine() : coachMonitorEngine,
                        safeComposer),
                new SchoolL2PipelineStrategy(
                        invocationSupport,
                        schoolQualityCollector,
                        schoolMonitorEngine == null ? new SchoolCoachMonitorEngine() : schoolMonitorEngine,
                        safeComposer),
                new AdminL2PipelineStrategy(
                        invocationSupport,
                        adminMonitorEngine == null ? new AdminGovernanceMonitorEngine() : adminMonitorEngine,
                        safeComposer));
    }

    public record L2Outcome(
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            RoleAgentFactBundle facts,
            DrivingAgentResponse studentResponse,
            RoleAgentAnalysisResponse roleResponse,
            String degradedReasonCode) {
    }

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
        invocationSupport.setFinopsBudgetGuard(this.finopsBudgetGuard);
        return studentStrategy.execute(
                runId, user, request, studentScope, definition, drivingTools,
                runModel, recorder, deadlineNanos, factCutoffAt, contractVersion, sharedWritingContract);
    }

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
        invocationSupport.setFinopsBudgetGuard(this.finopsBudgetGuard);
        RoleL2ExecutionStrategy.RoleExecutionContext ctx = new RoleL2ExecutionStrategy.RoleExecutionContext(
                runId, roleScope, analysisType, request, definition, roleToolRegistry,
                fallbackFactCollector, runModel, recorder, deadlineNanos, factCutoffAt,
                contractVersion, sharedWritingContract);
        for (RoleL2ExecutionStrategy strategy : roleStrategies) {
            if (strategy.supports(roleScope.agentType())) {
                return strategy.execute(ctx);
            }
        }
        throw new IllegalStateException("Unsupported role agentType: " + roleScope.agentType());
    }

    public void setFinopsBudgetGuard(FinopsBudgetGuard finopsBudgetGuard) {
        this.finopsBudgetGuard = finopsBudgetGuard;
        this.invocationSupport.setFinopsBudgetGuard(finopsBudgetGuard);
    }

    static AgentGraphRunContext authorRunContextFor(
            AgentGraphDefinition definition,
            String finalAuthorName,
            Duration remaining) {
        return L2AuthorInvocationSupport.authorRunContextFor(definition, finalAuthorName, remaining);
    }

    public static boolean containsDrivingKnowledgeKeyword(String text) {
        return ConditionalKnowledgeSearchNode.containsDrivingKnowledgeKeyword(text);
    }

    public static String deriveStudentQuery(
            ConditionalKnowledgeSearchNode node, DeterministicFactSnapshot.StudentFactsSnapshot facts, String goal) {
        return node.deriveStudentQuery(facts, goal);
    }

    public static java.util.Set<String> allowedBudgetForStudentV2Section(
            String sectionKey, java.util.Set<String> diagnosticTimingNumbers, java.util.Set<String> planBudgetNumbers) {
        return StructuredAuthorRenderer.allowedBudgetForStudentV2Section(
                sectionKey, diagnosticTimingNumbers, planBudgetNumbers);
    }
}
