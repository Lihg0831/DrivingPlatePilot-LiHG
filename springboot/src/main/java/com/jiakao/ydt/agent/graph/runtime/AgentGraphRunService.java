package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.assembly.DegradationPolicy;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.contract.AgentAnalysisOutcome;
import com.jiakao.ydt.agent.contract.FailureView;
import com.jiakao.ydt.agent.contract.OutcomeState;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Agent 图执行核心服务（SPEC-06 FR-06-05 / §10 / T6-5）。
 *
 * <p>统一承载 Supervisor（{@link AgentGraphRegistry#runTraced} + {@link AgentGraphResultAssembler}）
 * 与 L2（{@link L2GraphExecutionPipeline}）两条图执行通道、服务端只读事实采集、
 * {@link FactGate}/{@link DegradationPolicy} 门禁与降级、SSE 阶段进度发布以及
 * {@link AgentAnalysisOutcome} 双层契约构建。</p>
 */
@Slf4j
@Service
public class AgentGraphRunService {

    private static final String PARTIAL_FACTS_CAVEAT = "部分事实读取失败，结果仅基于成功读取的数据";
    private static final String LEARNER_FACT_PREFIX = "学员";
    private static final String REDACTION_MARKER = "[已隐藏]";
    private static final List<String> FACT_NAME_PREFIXES =
            List.of("学员", "教练", "老师", "家长", "校长", "驾校");
    private static final String TRACE_OK = "SUCCEEDED";
    private static final String TRACE_FAILED = "FAILED";
    private static final int MAX_FACT_DISPLAY_NAME_CODE_POINTS = 64;
    private static final int MAX_TRAJECTORY_SUMMARY_CODE_POINTS = 512;
    private static final int MAX_ADVICE_PROJECTION_CODE_POINTS = 160;

    private final AiAgentProperties properties;
    private final AgentGraphRegistry registry;
    private final TracedChatModel tracedChatModel;
    private final RoleAgentProfileRegistry profileRegistry;
    private final AgentScopeResolver agentScopeResolver;
    private final StudentAgentScopeResolver studentScopeResolver;
    private final DrivingAgentToolRegistry drivingTools;
    private final RoleAgentFactCollector factCollector;
    private final RoleAgentResultAssembler roleResultAssembler;
    private final RagContextAssembler ragContextAssembler;
    private final AgentModelClientCache modelClientCache;
    private final TrajectoryStructuredLogger structuredLogger;
    private final L2GraphExecutionPipeline l2Pipeline;
    private final BusinessDashboardAssembler dashboardAssembler;
    private final RoleAgentToolRegistry roleTools;
    private final AgentRunEventHub eventHub;
    private final RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
    private final RoleAgentNarrativeTemplates templates = new RoleAgentNarrativeTemplates();
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;

    public record RunOutput(
            AgentGraphExecutionService.Execution execution,
            Object persistedResult,
            List<AiAgentToolTrace> traces,
            boolean degraded,
            String summary,
            AgentOrchestration orchestration,
            AgentTrajectoryRecorder activeRecorder,
            String degradedReasonCode,
            String persistSpanLabel) {

        public RunOutput(
                AgentGraphExecutionService.Execution execution,
                Object persistedResult,
                List<AiAgentToolTrace> traces,
                boolean degraded,
                String summary,
                AgentOrchestration orchestration,
                AgentTrajectoryRecorder activeRecorder,
                String degradedReasonCode) {
            this(execution, persistedResult, traces, degraded, summary, orchestration,
                    activeRecorder, degradedReasonCode, "持久化运行结果");
        }
    }

    @Autowired
    public AgentGraphRunService(
            AiAgentProperties properties,
            AgentGraphRegistry registry,
            @Qualifier(AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN) ChatModel graphChatModel,
            RoleAgentProfileRegistry profileRegistry,
            AgentScopeResolver agentScopeResolver,
            StudentAgentScopeResolver studentScopeResolver,
            DrivingAgentToolRegistry drivingTools,
            RoleAgentFactCollector factCollector,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            ObjectProvider<AgentModelClientCache> modelClientCache,
            ObjectProvider<TrajectoryStructuredLogger> structuredLogger,
            ObjectProvider<L2GraphExecutionPipeline> l2Pipeline,
            ObjectProvider<BusinessDashboardAssembler> dashboardAssembler,
            ObjectProvider<RoleAgentToolRegistry> roleTools,
            ObjectProvider<AgentRunEventHub> eventHub) {
        this(properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler,
                modelClientCache == null ? null : modelClientCache.getIfAvailable(),
                structuredLogger == null ? null : structuredLogger.getIfAvailable(),
                l2Pipeline == null ? null : l2Pipeline.getIfAvailable(),
                dashboardAssembler == null ? null : dashboardAssembler.getIfAvailable(),
                roleTools == null ? null : roleTools.getIfAvailable(),
                eventHub == null ? null : eventHub.getIfAvailable());
    }

    public AgentGraphRunService(
            AiAgentProperties properties,
            AgentGraphRegistry registry,
            ChatModel graphChatModel,
            RoleAgentProfileRegistry profileRegistry,
            AgentScopeResolver agentScopeResolver,
            StudentAgentScopeResolver studentScopeResolver,
            DrivingAgentToolRegistry drivingTools,
            RoleAgentFactCollector factCollector,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            AgentModelClientCache modelClientCache,
            TrajectoryStructuredLogger structuredLogger,
            L2GraphExecutionPipeline l2Pipeline,
            BusinessDashboardAssembler dashboardAssembler,
            RoleAgentToolRegistry roleTools,
            AgentRunEventHub eventHub) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.tracedChatModel = requireTracedChatModel(graphChatModel);
        this.profileRegistry = Objects.requireNonNull(profileRegistry, "profileRegistry");
        this.agentScopeResolver = Objects.requireNonNull(agentScopeResolver, "agentScopeResolver");
        this.studentScopeResolver = Objects.requireNonNull(studentScopeResolver, "studentScopeResolver");
        this.drivingTools = Objects.requireNonNull(drivingTools, "drivingTools");
        this.factCollector = Objects.requireNonNull(factCollector, "factCollector");
        this.roleResultAssembler = Objects.requireNonNull(roleResultAssembler, "roleResultAssembler");
        this.ragContextAssembler = Objects.requireNonNull(ragContextAssembler, "ragContextAssembler");
        this.modelClientCache = modelClientCache;
        this.structuredLogger = structuredLogger;
        this.l2Pipeline = l2Pipeline;
        this.dashboardAssembler = dashboardAssembler != null ? dashboardAssembler : new BusinessDashboardAssembler();
        this.roleTools = roleTools;
        this.eventHub = eventHub;
    }

    public String effectiveRoleCode(AgentGraphExecutionService.Prepared prepared) {
        if (prepared.roleAgentType() != null) {
            return roleCodeOf(prepared.roleAgentType());
        }
        SecurityUser user = prepared.user();
        if (user != null && user.getRoleCode() != null && !user.getRoleCode().isBlank()) {
            return user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        }
        return "STUDENT";
    }

    public AgentTrajectoryRecorder createRunRecorder(AgentGraphExecutionService.Prepared prepared) {
        String roleCode = effectiveRoleCode(prepared);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(prepared.request().graphId(), roleCode);
        recorder.useRunId(prepared.runId());
        recorder.useRequestId(prepared.requestId());
        long workerStartNanos = System.nanoTime();
        if (prepared.enqueuedNanos() != null && prepared.queueWaitMs() != null) {
            recorder.useTimelineOrigin(prepared.enqueuedNanos(), prepared.queueWaitMs());
            recorder.markWorkerStarted(workerStartNanos);
            recorder.recordQueueSpan(prepared.queueWaitMs());
        } else {
            recorder.useTimelineOrigin(workerStartNanos, null);
            recorder.markWorkerStarted(workerStartNanos);
        }
        return recorder;
    }

    public RunOutput execute(AgentGraphExecutionService.Prepared prepared, AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(prepared, "prepared");
        Objects.requireNonNull(recorder, "recorder");

        SecurityUser user = prepared.user();
        AgentGraphRequest request = prepared.request();
        RoleAgentType roleAgentType = prepared.roleAgentType();
        long runId = prepared.runId();
        String requestId = prepared.requestId();
        long deadlineNanos = prepared.deadlineNanos();
        LocalDateTime factCutoffAt = prepared.factCutoffAt();
        ResolvedAgentModelConfig modelSnapshot = prepared.modelSnapshot();
        String effectiveRoleCode = effectiveRoleCode(prepared);

        checkDeadline(deadlineNanos);
        AgentScope roleScope = null;
        RoleAgentAnalysisType analysis = null;
        StudentAgentScopeResolver.StudentScope studentScope = null;
        if (roleAgentType != null) {
            roleScope = requireRoleScope(user, roleAgentType);
            analysis = requireAnalysis(request, roleAgentType);
        } else {
            studentScope = studentScopeResolver.resolve(user, request.periodDays());
        }
        checkDeadline(deadlineNanos);

        if (l2Pipeline != null && properties.getGraph() != null
                && properties.getGraph().isDeterministicFactsEnabledFor(effectiveRoleCode)) {
            return executeViaL2(user, request, roleAgentType, roleScope, analysis, studentScope,
                    runId, deadlineNanos, factCutoffAt, modelSnapshot, recorder);
        }

        publishStage(runId, effectiveRoleCode, request.graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "server_facts", null);
        ServerFacts facts = roleAgentType == null
                ? readStudentFacts(user, request, deadlineNanos)
                : readRoleFacts(roleScope, analysis, request, deadlineNanos, factCutoffAt);
        checkDeadline(deadlineNanos);

        if (roleAgentType != null && FactGate.hasNoUsableFacts(roleScope, facts.bundle())) {
            return noDataExecution(request, roleScope, analysis, facts, runId, recorder);
        }

        ResolvedAgentModelConfig routedSnapshot = routeModelSnapshot(modelSnapshot, effectiveRoleCode);
        TracedChatModel runModel = resolveRunModel(routedSnapshot);

        if (finopsBudgetGuard != null) {
            String featureCode = FinopsFeatureCode.forRoleAgent(effectiveRoleCode);
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    featureCode,
                    effectiveRoleCode,
                    user == null ? null : user.getId(),
                    user == null ? null : user.getSchoolId(),
                    runId,
                    runModel.getProvider().name(),
                    runModel.getModelName(),
                    finopsModelTierRouter != null
                            ? finopsModelTierRouter.tierForRoleAgent(effectiveRoleCode).name()
                            : "STANDARD");
            if (budget.blocked()) {
                return budgetBlockedExecution(
                        request, roleAgentType, roleScope, analysis, facts, runId, runModel, recorder,
                        effectiveRoleCode, budget.fallbackMessage());
            }
        }

        publishAuthorStarted(runId, effectiveRoleCode, request.graphId(), "graph_supervisor");
        AgentGraphRegistry.TracedRun traced = registry.runTraced(
                request, user, requireRemaining(deadlineNanos), facts.knowledgeInputs(), runId,
                requestId, factCutoffAt, runModel, recorder);
        AgentTrajectoryRecorder activeRecorder = traced.recorder();
        publishStage(runId, effectiveRoleCode, request.graphId(),
                AgentRunSseEvent.STAGE_VERIFYING, traced.result().orchestration().finalAuthor(), null);
        AgentGraphResultAssembler.Assembly assembly = assemble(request, traced, facts, runModel);

        if (roleAgentType == null) {
            DrivingAgentResponse response = studentResponse(runId, request, traced, assembly, facts);
            String reasonCode = resolveDegradedReasonCode(
                    response.isDegraded(), assembly, traced.result(), facts);
            AgentAnalysisOutcome outcome = buildStudentOutcome(
                    runId, request, response, facts.bundle(), reasonCode);
            AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                    runId, request.graphId(), request.agentType(), assembly.run(),
                    assembly, activeRecorder, facts.bundle(), response, null, outcome);
            return new RunOutput(
                    execution,
                    response,
                    traceOf(activeRecorder),
                    response.isDegraded(),
                    AgentRunPreparationService.subjectLabel(request.subject()) + "：" + summarize(response.getAdvice()),
                    assembly.run().orchestration(),
                    activeRecorder,
                    reasonCode);
        }

        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, roleScope, analysis, facts.bundle(), traceOf(activeRecorder));
        if (facts.partial()) {
            baseline = markPartial(baseline);
        }
        RoleAgentAnalysisResponse response = assembler(null).attachDelivery(baseline, assembly);
        BusinessDashboardView roleDashboard = dashboardAssembler.assembleRole(
                roleScope.agentType(), analysis, facts.bundle(), response, "", List.of());
        response = response.withDashboard(roleDashboard);
        String reasonCode = resolveDegradedReasonCode(
                response.degraded(), assembly, traced.result(), facts);
        AgentAnalysisOutcome outcome = buildRoleOutcome(
                runId, roleCodeOf(roleScope.agentType()), request.graphId(), response, reasonCode);
        AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                runId, request.graphId(), request.agentType(), assembly.run(),
                assembly, activeRecorder, facts.bundle(), null, response, outcome);
        return new RunOutput(
                execution,
                response,
                traceOf(activeRecorder),
                response.degraded(),
                response.summary(),
                assembly.run().orchestration(),
                activeRecorder,
                reasonCode);
    }

    private RunOutput executeViaL2(
            SecurityUser user,
            AgentGraphRequest request,
            RoleAgentType roleAgentType,
            AgentScope roleScope,
            RoleAgentAnalysisType analysis,
            StudentAgentScopeResolver.StudentScope studentScope,
            long runId,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            ResolvedAgentModelConfig modelSnapshot,
            AgentTrajectoryRecorder recorder) {
        String effectiveRole = roleAgentType != null
                ? roleCodeOf(roleAgentType)
                : (user != null && user.getRoleCode() != null && !user.getRoleCode().isBlank()
                        ? user.getRoleCode().trim().toUpperCase(Locale.ROOT) : "STUDENT");
        ResolvedAgentModelConfig routedSnapshot = routeModelSnapshot(modelSnapshot, effectiveRole);
        TracedChatModel runModel = resolveRunModel(routedSnapshot);
        AgentGraphDefinition definition = registry.definition(request.graphId());
        String contractVersion = registry.contractVersion();
        List<String> sharedContract = registry.sharedWritingContract();

        if (roleAgentType == null) {
            L2GraphExecutionPipeline.L2Outcome outcome = l2Pipeline.executeStudent(
                    runId, user, request, studentScope, definition, drivingTools, runModel,
                    recorder, deadlineNanos, factCutoffAt, contractVersion, sharedContract);
            DrivingAgentResponse response = outcome.studentResponse();
            AgentAnalysisOutcome analysisOutcome = buildStudentOutcome(
                    runId, request, response, outcome.facts(), outcome.degradedReasonCode());
            AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                    runId, request.graphId(), request.agentType(), outcome.graphResult(),
                    outcome.assembly(), recorder, outcome.facts(), response, null, analysisOutcome);
            return new RunOutput(
                    execution,
                    response,
                    traceOf(recorder),
                    response.isDegraded(),
                    AgentRunPreparationService.subjectLabel(request.subject()) + "：" + summarize(response.getAdvice()),
                    outcome.graphResult().orchestration(),
                    recorder,
                    outcome.degradedReasonCode());
        }

        L2GraphExecutionPipeline.L2Outcome outcome = l2Pipeline.executeRole(
                runId, roleScope, analysis, request, definition, roleTools, factCollector, runModel,
                recorder, deadlineNanos, factCutoffAt, contractVersion, sharedContract);
        RoleAgentAnalysisResponse response = outcome.roleResponse();
        String roleCode = roleCodeOf(roleScope.agentType());
        AgentOrchestration orchestration = outcome.graphResult() != null
                ? outcome.graphResult().orchestration()
                : new AgentOrchestration(request.graphId(), roleCode,
                0, 0, 0L, 0L, 0L, "", "", response.degraded(), "");
        AgentAnalysisOutcome analysisOutcome = buildRoleOutcome(
                runId, roleCode, request.graphId(), response, outcome.degradedReasonCode());
        AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                runId, request.graphId(), request.agentType(), outcome.graphResult(),
                outcome.assembly(), recorder, outcome.facts(), null, response, analysisOutcome);
        return new RunOutput(
                execution,
                response,
                traceOf(recorder),
                response.degraded(),
                response.summary(),
                orchestration,
                recorder,
                outcome.degradedReasonCode());
    }

    private RunOutput noDataExecution(
            AgentGraphRequest request,
            AgentScope scope,
            RoleAgentAnalysisType analysis,
            ServerFacts facts,
            long runId,
            AgentTrajectoryRecorder recorder) {
        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, scope, analysis, facts.bundle(), List.of());
        RoleAgentAnalysisResponse response = facts.partial() ? markPartial(baseline) : baseline;
        response = response.withDashboard(dashboardAssembler.assembleRole(
                scope.agentType(), analysis, facts.bundle(), response, "", List.of()));
        String roleCode = roleCodeOf(scope.agentType());
        AgentOrchestration orchestration = new AgentOrchestration(
                request.graphId(), roleCode, 0, 0, 0L, 0L, 0L, "", "", false, "");
        String reasonCode = response.degraded() ? "PARTIAL_FACTS" : null;
        AgentAnalysisOutcome outcome = buildRoleOutcome(
                runId, roleCode, request.graphId(), response, reasonCode);
        AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                runId, request.graphId(), request.agentType(), null, null, recorder,
                facts.bundle(), null, response, outcome);
        return new RunOutput(
                execution,
                response,
                List.of(),
                response.degraded(),
                response.summary(),
                orchestration,
                recorder,
                reasonCode,
                "持久化无数据结果");
    }

    private AgentAnalysisOutcome buildStudentOutcome(
            long runId,
            AgentGraphRequest request,
            DrivingAgentResponse response,
            RoleAgentFactBundle bundle,
            String reasonCode) {
        OutcomeState state = response.isDegraded()
                ? OutcomeState.DEGRADED
                : (response.isBaseline() ? OutcomeState.NO_DATA : OutcomeState.SUCCEEDED);
        RoleAgentCoverage coverage = FactGate.coverage(bundle);
        List<String> caveats = bundle == null ? List.of() : bundle.caveats();
        FailureView failure = response.isDegraded()
                ? FailureView.from(FailureClassifier.classifyReasonCode(reasonCode))
                : null;
        return new AgentAnalysisOutcome(
                runId,
                "STUDENT",
                request.agentType(),
                request.graphId(),
                state,
                response.getDashboard(),
                AgentAnalysisOutcome.Delivery.of(response.getAdvice(), response.getDelivery()),
                new AgentAnalysisOutcome.FactView("", RoleAgentPublicFacts.empty(), coverage,
                        response.getSources(), List.of()),
                caveats,
                null,
                failure);
    }

    private AgentAnalysisOutcome buildRoleOutcome(
            long runId,
            String roleCode,
            String graphId,
            RoleAgentAnalysisResponse response,
            String reasonCode) {
        OutcomeState state;
        if (response.degraded()) {
            state = OutcomeState.DEGRADED;
        } else if ("NO_DATA".equals(response.resultState())) {
            state = OutcomeState.NO_DATA;
        } else {
            state = OutcomeState.SUCCEEDED;
        }
        FailureView failure = response.degraded()
                ? FailureView.from(FailureClassifier.classifyReasonCode(reasonCode))
                : null;
        return new AgentAnalysisOutcome(
                runId,
                roleCode,
                response.agentType(),
                graphId,
                state,
                response.dashboard(),
                AgentAnalysisOutcome.Delivery.of(response.summary(), response.delivery()),
                new AgentAnalysisOutcome.FactView(
                        response.analysisType(),
                        response.facts(),
                        response.coverage(),
                        response.sources(),
                        response.warnings()),
                response.dataCaveats(),
                null,
                failure);
    }

    private static String resolveDegradedReasonCode(
            boolean degraded,
            AgentGraphResultAssembler.Assembly assembly,
            AgentGraphResult result,
            ServerFacts facts) {
        boolean deliveryDegraded = assembly != null && assembly.deliveryDegraded();
        String guardrailTripped = result != null && result.orchestration() != null
                ? result.orchestration().guardrailTripped() : null;
        boolean partialFacts = facts != null && facts.partial();
        boolean deliveredUsable = result == null || result.deliveredUsableContent();
        return DegradationPolicy.degradedReasonCode(
                degraded, deliveryDegraded, guardrailTripped, partialFacts, deliveredUsable);
    }

    private RoleAgentAnalysisResponse markPartial(RoleAgentAnalysisResponse response) {
        if (response == null) {
            throw new BusinessException(502, "TOOL_FAILURE: Agent 数据读取失败");
        }
        List<String> caveats = new ArrayList<>();
        for (String caveat : response.dataCaveats()) {
            if (caveat != null) {
                caveats.add(caveat);
            }
        }
        if (!caveats.contains(PARTIAL_FACTS_CAVEAT)) {
            while (caveats.size() >= RoleAgentFactBundle.MAX_CAVEATS) {
                caveats.remove(0);
            }
            caveats.add(PARTIAL_FACTS_CAVEAT);
        }
        RoleAgentAnalysisResponse withCaveats = new RoleAgentAnalysisResponse(
                response.runId(), response.agentType(), response.analysisType(),
                response.resultState(), response.degraded(),
                response.scopeLabel(), response.generatedAt(), response.summary(), response.priorities(),
                response.recommendations(), response.actions(), List.copyOf(caveats), response.sources(),
                response.steps(), response.situation(), response.facts(), response.coverage(),
                response.warnings(), response.delivery(), response.orchestration(), response.dashboard());
        return DegradationPolicy.markPartial(withCaveats);
    }

    public void setFinopsServices(FinopsModelTierRouter router, FinopsBudgetGuard budgetGuard) {
        this.finopsModelTierRouter = router;
        this.finopsBudgetGuard = budgetGuard;
    }

    private ResolvedAgentModelConfig routeModelSnapshot(
            ResolvedAgentModelConfig modelSnapshot,
            String effectiveRoleCode) {
        if (modelSnapshot == null || finopsModelTierRouter == null) {
            return modelSnapshot;
        }
        return finopsModelTierRouter.resolveForL2(modelSnapshot, effectiveRoleCode);
    }

    private RunOutput budgetBlockedExecution(
            AgentGraphRequest request,
            RoleAgentType roleAgentType,
            AgentScope roleScope,
            RoleAgentAnalysisType analysis,
            ServerFacts facts,
            long runId,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            String effectiveRoleCode,
            String fallbackMessage) {
        String safeMessage = (fallbackMessage == null || fallbackMessage.isBlank())
                ? FinopsBudgetGuard.DEFAULT_BLOCKED_MESSAGE
                : fallbackMessage;
        String delivery = AgentGraphResult.DEGRADE_LABEL + safeMessage;
        AgentOrchestration orchestration = new AgentOrchestration(
                request.graphId(), effectiveRoleCode, 0, 0, 0L, 0L, 0L,
                "", "FINOPS_BUDGET_EXCEEDED", true, safeMessage);
        recorder.recordDegraded(
                AgentTrajectoryEvent.FINALIZE,
                AgentGraphBuilder.FINALIZE_NODE,
                runModel.getModelName(),
                "",
                delivery,
                "FINOPS_BUDGET_EXCEEDED");
        AgentGraphResult graphResult = new AgentGraphResult(
                request.graphId(), AgentGraphResult.STATUS_DEGRADED, delivery, orchestration, recorder.events());
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, "");

        if (roleAgentType == null) {
            StudentToolFacts tools = facts.studentTools();
            MockExamStatsTool.Stats stats = tools == null ? null : tools.stats();
            WrongBookTool.Result wrongBook = tools == null ? null : tools.wrongBook();
            DrivingKnowledgeTool.Result knowledge = tools == null ? null : tools.knowledge();
            DrivingAgentResponse response = new DrivingAgentResponse(
                    request.subject(),
                    safeMessage,
                    true,
                    stats == null || !stats.hasHistory(),
                    stats,
                    wrongBook,
                    facts.sources(),
                    stepsOf(recorder),
                    0,
                    knowledge == null ? "NOT_EXECUTED" : knowledge.status());
            response.attachDelivery(delivery, safeMessage, true)
                    .attachRunId(runId)
                    .attachOrchestration(orchestration)
                    .attachDashboard(dashboardAssembler.assembleStudent(
                            stats, wrongBook, true,
                            request.subject() == null ? 1 : request.subject(),
                            safeMessage, List.of()));
            AgentAnalysisOutcome outcome = buildStudentOutcome(
                    runId, request, response, facts.bundle(), "FINOPS_BUDGET_EXCEEDED");
            AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                    runId, request.graphId(), request.agentType(), graphResult, assembly,
                    recorder, facts.bundle(), response, null, outcome);
            return new RunOutput(
                    execution, response, traceOf(recorder), true,
                    AgentRunPreparationService.subjectLabel(request.subject()) + "：" + safeMessage,
                    orchestration, recorder, "FINOPS_BUDGET_EXCEEDED");
        }

        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, roleScope, analysis, facts.bundle(), traceOf(recorder));
        BusinessDashboardView dashboard = dashboardAssembler.assembleRole(
                roleScope.agentType(), analysis, facts.bundle(), baseline, safeMessage, List.of());
        RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                baseline.runId(), baseline.agentType(), baseline.analysisType(), "PARTIAL", true,
                baseline.scopeLabel(), baseline.generatedAt(), safeMessage,
                baseline.priorities(), baseline.recommendations(), null, baseline.dataCaveats(),
                baseline.sources(), baseline.steps(), baseline.situation(), baseline.facts(),
                baseline.coverage(), baseline.warnings(), delivery, orchestration, dashboard);
        AgentAnalysisOutcome outcome = buildRoleOutcome(
                runId, effectiveRoleCode, request.graphId(), response, "FINOPS_BUDGET_EXCEEDED");
        AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                runId, request.graphId(), request.agentType(), graphResult, assembly,
                recorder, facts.bundle(), null, response, outcome);
        return new RunOutput(
                execution, response, traceOf(recorder), true, safeMessage,
                orchestration, recorder, "FINOPS_BUDGET_EXCEEDED");
    }

    private TracedChatModel resolveRunModel(ResolvedAgentModelConfig modelSnapshot) {
        if (modelSnapshot != null && modelClientCache != null) {
            ChatModel raw = modelClientCache.getOrCreate(modelSnapshot);
            return new TracedChatModel(
                    raw,
                    modelSnapshot.modelName(),
                    modelSnapshot.provider(),
                    modelSnapshot.baseUrl(),
                    structuredLogger);
        }
        return this.tracedChatModel;
    }

    private AgentGraphResultAssembler.Assembly assemble(
            AgentGraphRequest request, AgentGraphRegistry.TracedRun traced, ServerFacts facts,
            TracedChatModel runModel) {
        TracedChatModel effectiveModel = runModel != null ? runModel : this.tracedChatModel;
        AgentTrajectoryRecorder recorder = traced.recorder();
        String roleCode = traced.result().orchestration().roleCode();
        String finalAuthor = traced.result().orchestration().finalAuthor();
        AgentModelCallScope scope = new AgentModelCallScope(
                traced.result().graphId(), roleCode, finalAuthor,
                AgentTrajectoryEvent.MODEL, recorder, traced.guardrail());
        AtomicBoolean formatInvoked = new AtomicBoolean(false);
        AgentGraphResultAssembler assembler = assembler(scope, effectiveModel, formatInvoked);
        AgentGraphResultAssembler.FinalAuthorRetry retry =
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(
                        effectiveModel, scope, AgentGraphExecutionService.FINAL_AUTHOR_RETRY_INSTRUCTION,
                        finalAuthorSystemPrompt(traced.result().graphId(), finalAuthor));
        AgentGraphResultAssembler.AssemblyRequest assemblyRequest = new AgentGraphResultAssembler.AssemblyRequest(
                traced.result(), recorder, request.analysisType(),
                facts.bundle(), facts.knowledgeEvidence(), facts.sources(),
                trajectorySummary(recorder), retry, resolvedPeriodDays(request));

        if (traced.result().degraded()) {
            var verifySkip = recorder.beginSpan(AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor, "", "跳过事实校验");
            recorder.endSpan(verifySkip, AgentTrajectoryEvent.SPAN_SKIPPED, "", "已降级跳过事实校验");
            AgentGraphResultAssembler.Assembly assembly = assembler.assemble(assemblyRequest);
            var formatSkip = recorder.beginSpan(AgentTrajectoryEvent.SPAN_FORMAT, finalAuthor, "", "跳过兼容格式化");
            recorder.endSpan(formatSkip, AgentTrajectoryEvent.SPAN_SKIPPED, "", "已降级跳过兼容格式化");
            return assembly;
        }

        AgentTrajectoryRecorder.SpanHandle verifySpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor, "", "交付物事实门禁校验");
        String verifyStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
        String verifyError = "";
        String verifySummary = "事实门禁校验通过";
        try {
            AgentGraphResultAssembler.Assembly assembly = assembler.assemble(assemblyRequest);
            if (assembly.deliveryDegraded()) {
                verifyStatus = AgentTrajectoryEvent.SPAN_FAILED;
                verifyError = "VALIDATION";
                verifySummary = "交付物事实门禁未通过";
            }
            if (!formatInvoked.get()) {
                var formatSkip = recorder.beginSpan(
                        AgentTrajectoryEvent.SPAN_FORMAT, finalAuthor, "", "跳过兼容格式化");
                recorder.endSpan(formatSkip, AgentTrajectoryEvent.SPAN_SKIPPED, "", "跳过兼容格式化");
            }
            return assembly;
        } catch (RuntimeException ex) {
            verifyStatus = AgentTrajectoryEvent.SPAN_FAILED;
            verifyError = DegradedReasonCodeMapper.classifySpanError(ex);
            verifySummary = "事实门禁校验异常";
            throw ex;
        } finally {
            recorder.endSpan(verifySpan, verifyStatus, verifyError, verifySummary);
        }
    }

    private static Integer resolvedPeriodDays(AgentGraphRequest request) {
        return request.periodDays() == null ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
    }

    private String finalAuthorSystemPrompt(String graphId, String finalAuthor) {
        if (graphId == null || graphId.isBlank() || finalAuthor == null || finalAuthor.isBlank()) {
            return null;
        }
        try {
            return registry.definition(graphId).experts().stream()
                    .filter(expert -> finalAuthor.equals(expert.name()))
                    .map(AgentGraphDefinition.Expert::systemPrompt)
                    .filter(prompt -> prompt != null && !prompt.isBlank())
                    .findFirst()
                    .orElse(null);
        } catch (RuntimeException missingDefinition) {
            log.debug("ai_agent_retry_system_prompt_unavailable graphId={} finalAuthor={} detail={}",
                    graphId, finalAuthor, missingDefinition.getMessage());
            return null;
        }
    }

    private AgentGraphResultAssembler assembler(AgentModelCallScope scope) {
        return assembler(scope, this.tracedChatModel, null);
    }

    private AgentGraphResultAssembler assembler(
            AgentModelCallScope scope, TracedChatModel model, AtomicBoolean formatInvoked) {
        TracedChatModel effectiveModel = model != null ? model : this.tracedChatModel;
        AgentCompatibilityFormatter formatter = scope == null
                ? null : tracedFormatter(effectiveModel, scope, formatInvoked);
        return new AgentGraphResultAssembler(verifier, formatter, templates);
    }

    private AgentCompatibilityFormatter tracedFormatter(
            TracedChatModel chatModel, AgentModelCallScope scope, AtomicBoolean formatInvoked) {
        return new AgentCompatibilityFormatter(verifier, prompt -> {
            if (formatInvoked != null) {
                formatInvoked.set(true);
            }
            AgentTrajectoryRecorder recorder = scope.recorder();
            AgentTrajectoryRecorder.SpanHandle spanHandle = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_FORMAT, scope.agent(), "", "兼容格式化");
            String spanStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
            String spanError = "";
            try {
                ChatResponse response = chatModel.call(new Prompt(prompt), scope);
                if (response == null || response.getResult() == null
                        || response.getResult().getOutput() == null) {
                    return "";
                }
                String text = response.getResult().getOutput().getText();
                return text == null ? "" : text;
            } catch (RuntimeException ex) {
                spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                spanError = DegradedReasonCodeMapper.classifySpanError(ex);
                throw ex;
            } finally {
                recorder.endSpan(spanHandle, spanStatus, spanError, "兼容格式化");
            }
        });
    }

    private AgentScope requireRoleScope(SecurityUser user, RoleAgentType roleAgentType) {
        AgentScope scope = agentScopeResolver.resolve(user);
        if (scope == null || scope.agentType() != roleAgentType) {
            throw new ScopeUnavailableException("当前角色范围与身份不一致");
        }
        return scope;
    }

    private RoleAgentAnalysisType requireAnalysis(AgentGraphRequest request, RoleAgentType roleAgentType) {
        return profileRegistry.requireAnalysis(
                profileRegistry.profileFor(roleAgentType), request.analysisType());
    }

    private static void checkDeadline(long deadlineNanos) {
        if (deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= deadlineNanos) {
            throw new BusinessException(504, "TIMEOUT: " + AgentRunPreparationService.MESSAGE_TIMEOUT);
        }
    }

    private static Duration requireRemaining(long deadlineNanos) {
        return AgentRunPreparationService.remainingFor(System.nanoTime(), deadlineNanos);
    }

    private record ServerFacts(
            RoleAgentFactBundle bundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            List<AiSource> sources,
            StudentToolFacts studentTools,
            GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs,
            boolean partial) {

        private ServerFacts {
            Objects.requireNonNull(bundle, "bundle");
            knowledgeEvidence = knowledgeEvidence == null
                    ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY : knowledgeEvidence;
            sources = List.copyOf(sources == null ? List.of() : sources);
            knowledgeInputs = knowledgeInputs == null
                    ? GraphToolCallbackFactory.KnowledgeInputs.NONE : knowledgeInputs;
        }
    }

    private record StudentToolFacts(
            StudentProfileTool.Result profile,
            MockExamStatsTool.Stats stats,
            WrongBookTool.Result wrongBook,
            DrivingKnowledgeTool.Result knowledge) {
    }

    private ServerFacts readStudentFacts(SecurityUser user, AgentGraphRequest request, long deadlineNanos) {
        if (user == null || !Roles.STUDENT.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(403, "仅学生可以使用驾考 Agent");
        }
        int subject = AgentRunPreparationService.studentSubject(request);
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        int topK = request.topK() == null
                ? AgentGraphExecutionService.DEFAULT_TOP_K : request.topK();
        String query = request.input() == null || request.input().isBlank()
                ? request.goal() : request.input();

        DrivingAgentToolContext factContext = toolContext(user, subject, periodDays, query, topK);
        checkDeadline(deadlineNanos);
        StudentProfileTool.Result profile = (StudentProfileTool.Result) optionalDrivingTool(
                StudentProfileTool.NAME, factContext);
        MockExamStatsTool.Stats stats = (MockExamStatsTool.Stats) requiredDrivingTool(
                MockExamStatsTool.NAME, factContext);
        WrongBookTool.Result wrongBook = (WrongBookTool.Result) optionalDrivingTool(
                WrongBookTool.NAME, factContext);

        String serverQuery = knowledgeQuery(query, stats, wrongBook);
        checkDeadline(deadlineNanos);
        DrivingKnowledgeTool.Result knowledge = (DrivingKnowledgeTool.Result) optionalDrivingTool(
                DrivingKnowledgeTool.NAME,
                toolContext(user, subject, periodDays, serverQuery, topK));
        List<RagSearchItem> items = knowledge == null ? List.of() : knowledge.items();
        RagContextAssembler.RagContext rag = ragContextAssembler.assembleFromItems(subject, items);

        LocalDateTime now = LocalDateTime.now();
        boolean partial = profile == null || wrongBook == null || knowledge == null;
        List<String> caveats = new ArrayList<>();
        if (!stats.hasHistory()) {
            caveats.add("当前时间范围内没有可用的理论练习记录，未填充虚构的分数或次数。");
        }
        caveats.add("理论数据仅覆盖 biz_mock_exam 和 biz_wrong_book；模拟考试次数不等于全部刷题次数。");
        if (partial) {
            caveats.add(PARTIAL_FACTS_CAVEAT);
        }
        List<RoleAgentFactRows.TheoryPracticeRow> theoryRows = new ArrayList<>();
        theoryRows.add(studentTheoryRow(user, subject, stats, wrongBook,
                AgentGraphExecutionService.STUDENT_FACT_DISPLAY_NAME, now));
        String learnerName = learnerFactDisplayName(profile == null ? "" : profile.displayName());
        if (!learnerName.isEmpty()
                && !learnerName.equalsIgnoreCase(AgentGraphExecutionService.STUDENT_FACT_DISPLAY_NAME)) {
            theoryRows.add(studentTheoryRow(user, subject, stats, wrongBook, learnerName, now));
        }
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(),
                wrongBookAggregates(wrongBook, now),
                theoryRows,
                List.of(), caveats, now);

        List<String> citations = new ArrayList<>();
        for (RagSearchItem item : items) {
            if (item != null && item.content() != null) {
                citations.add(item.content());
            }
        }
        return new ServerFacts(bundle,
                new RoleAgentNarrativeVerifier.KnowledgeEvidence(citations),
                rag.sources(),
                new StudentToolFacts(profile, stats, wrongBook, knowledge),
                new GraphToolCallbackFactory.KnowledgeInputs(subject, serverQuery),
                partial);
    }

    private ServerFacts readRoleFacts(
            AgentScope scope, RoleAgentAnalysisType analysis,
            AgentGraphRequest request, long deadlineNanos, LocalDateTime factCutoffAt) {
        int periodDays = request.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : request.periodDays();
        checkDeadline(deadlineNanos);
        RoleAgentFactCollector.RoleFacts collected =
                factCollector.collect(scope, analysis, periodDays, factCutoffAt);
        checkDeadline(deadlineNanos);
        return new ServerFacts(collected.bundle(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(), null, GraphToolCallbackFactory.KnowledgeInputs.NONE, collected.partial());
    }

    private static List<RoleAgentFactRows.AggregateRow> wrongBookAggregates(
            WrongBookTool.Result wrongBook, LocalDateTime now) {
        if (wrongBook == null) {
            return List.of();
        }
        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "wrong_book_question_count", "SUBJECT", wrongBook.questionCount(), now));
        aggregates.add(new RoleAgentFactRows.AggregateRow(
                "wrong_book_wrong_times", "SUBJECT", wrongBook.totalWrongTimes(), now));
        for (Map.Entry<String, Integer> type : wrongBook.typeCounts().entrySet()) {
            if (type.getKey() == null || type.getKey().isBlank() || type.getValue() == null) {
                continue;
            }
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "wrong_book_type_count", type.getKey(), type.getValue(), now));
        }
        for (Map.Entry<String, Integer> chapter : wrongBook.chapterCounts().entrySet()) {
            if (chapter.getKey() == null || chapter.getKey().isBlank() || chapter.getValue() == null) {
                continue;
            }
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "wrong_book_chapter_count", chapter.getKey(), chapter.getValue(), now));
        }
        return List.copyOf(aggregates);
    }

    private static RoleAgentFactRows.TheoryPracticeRow studentTheoryRow(
            SecurityUser user, int subject, MockExamStatsTool.Stats stats,
            WrongBookTool.Result wrongBook, String displayName, LocalDateTime now) {
        return new RoleAgentFactRows.TheoryPracticeRow(
                user.getId(), displayName, subject,
                stats.examCount(), BigDecimal.valueOf(stats.averageScore()), stats.latestScore(),
                BigDecimal.valueOf(stats.passRate()),
                wrongBook == null ? 0 : wrongBook.totalWrongTimes(),
                wrongBook == null ? 0 : wrongBook.questionCount(),
                wrongBookBreakdownCounts(wrongBook),
                null, now);
    }

    private static List<Integer> wrongBookBreakdownCounts(WrongBookTool.Result wrongBook) {
        if (wrongBook == null) {
            return List.of();
        }
        List<Integer> counts = new ArrayList<>();
        counts.addAll(wrongBook.typeCounts().values());
        counts.addAll(wrongBook.chapterCounts().values());
        return counts.stream().filter(Objects::nonNull).toList();
    }

    private static String learnerFactDisplayName(String serverDisplayName) {
        if (serverDisplayName == null || serverDisplayName.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(serverDisplayName)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (redacted.isEmpty() || redacted.contains(REDACTION_MARKER)) {
            return "";
        }
        for (String prefix : FACT_NAME_PREFIXES) {
            if (redacted.startsWith(prefix)) {
                return AgentRunPreparationService.bound(redacted, MAX_FACT_DISPLAY_NAME_CODE_POINTS);
            }
        }
        return AgentRunPreparationService.bound(
                LEARNER_FACT_PREFIX + redacted, MAX_FACT_DISPLAY_NAME_CODE_POINTS);
    }

    private DrivingAgentToolContext toolContext(
            SecurityUser user, int subject, int periodDays, String goal, int topK) {
        return new DrivingAgentToolContext(user,
                new DrivingAgentRequest(subject, periodDays, goal, topK), Map.of());
    }

    private Object optionalDrivingTool(String name, DrivingAgentToolContext context) {
        try {
            return drivingTools.require(name).execute(context);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    private Object requiredDrivingTool(String name, DrivingAgentToolContext context) {
        Object result;
        try {
            result = drivingTools.require(name).execute(context);
        } catch (BusinessException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new BusinessException(502, "TOOL_FAILURE: Agent 数据读取失败");
        }
        if (result == null) {
            throw new BusinessException(502, "TOOL_FAILURE: 模拟考试事实不可用，无法生成建议");
        }
        return result;
    }

    private static String knowledgeQuery(
            String fallback, MockExamStatsTool.Stats stats, WrongBookTool.Result wrongBook) {
        Set<String> weak = new LinkedHashSet<>();
        if (stats != null) {
            weak.addAll(stats.weakChapters());
        }
        if (wrongBook != null) {
            weak.addAll(wrongBook.chapterCounts().keySet());
        }
        return weak.isEmpty()
                ? (fallback == null ? "" : fallback)
                : String.join("、", weak.stream().limit(3).toList());
    }

    private DrivingAgentResponse studentResponse(
            long runId, AgentGraphRequest request,
            AgentGraphRegistry.TracedRun traced,
            AgentGraphResultAssembler.Assembly assembly,
            ServerFacts facts) {
        StudentToolFacts tools = facts.studentTools();
        MockExamStatsTool.Stats stats = tools == null ? null : tools.stats();
        if (stats == null) {
            throw new BusinessException(502, "TOOL_FAILURE: 模拟考试事实不可用，无法生成建议");
        }
        WrongBookTool.Result wrongBook = tools.wrongBook();
        DrivingKnowledgeTool.Result knowledge = tools.knowledge();
        boolean knowledgeUnavailable = knowledge != null && !knowledge.available();
        DrivingAgentResponse baseline = new DrivingAgentResponse(
                request.subject(),
                assembly.run().delivery(),
                !stats.hasHistory() || knowledgeUnavailable || facts.partial(),
                !stats.hasHistory(),
                stats, wrongBook, facts.sources(), stepsOf(traced.recorder()),
                traced.result().orchestration().turns(),
                knowledge == null ? "NOT_EXECUTED" : knowledge.status());
        DrivingAgentResponse assembled = assembler(null).attachDelivery(baseline, assembly).attachRunId(runId)
                .attachOrchestration(traced.result().orchestration());
        BusinessDashboardView dashboard = dashboardAssembler.assembleStudent(
                stats, wrongBook, assembled.isDegraded(),
                request.subject() == null ? 1 : request.subject(),
                "", List.of());
        return assembled.attachDashboard(dashboard);
    }

    private static List<DrivingAgentStep> stepsOf(AgentTrajectoryRecorder recorder) {
        List<DrivingAgentStep> steps = new ArrayList<>();
        for (AgentTrajectoryEvent event : recorder.events()) {
            if (!AgentTrajectoryEvent.TOOL.equals(event.event()) || event.toolCalls().isEmpty()) {
                continue;
            }
            AgentTrajectoryEvent.ToolCall call = event.toolCalls().get(0);
            DrivingAgentStep step = new DrivingAgentStep(call.name(), Map.of());
            if (call.ok()) {
                step.markSucceeded(event.summary());
            } else {
                step.markFailed("工具执行失败");
            }
            steps.add(step);
        }
        return List.copyOf(steps);
    }

    public static List<AiAgentToolTrace> traceOf(AgentTrajectoryRecorder recorder) {
        List<AiAgentToolTrace> traces = new ArrayList<>();
        for (AgentTrajectoryEvent event : recorder.events()) {
            if (!AgentTrajectoryEvent.TOOL.equals(event.event()) || event.toolCalls().isEmpty()) {
                continue;
            }
            AgentTrajectoryEvent.ToolCall call = event.toolCalls().get(0);
            traces.add(new AiAgentToolTrace(call.name(), call.ok() ? TRACE_OK : TRACE_FAILED,
                    call.ok() ? null : "工具执行失败"));
        }
        return List.copyOf(traces);
    }

    private void publishStage(
            long runId, String roleCode, String graphId,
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

    private static String roleCodeOf(RoleAgentType type) {
        return switch (type) {
            case COACH_TEACHING -> "COACH";
            case SCHOOL_OPERATION -> "SCHOOL";
            case ADMIN_GOVERNANCE -> "ADMIN";
        };
    }

    private static String trajectorySummary(AgentTrajectoryRecorder recorder) {
        StringBuilder summary = new StringBuilder();
        for (AgentTrajectoryEvent event : recorder.events()) {
            if (!AgentTrajectoryEvent.ROUTE.equals(event.event()) || event.decision().isBlank()) {
                continue;
            }
            if (summary.length() > 0) {
                summary.append(" -> ");
            }
            summary.append(event.decision());
        }
        return AgentRunPreparationService.bound(summary.toString(), MAX_TRAJECTORY_SUMMARY_CODE_POINTS);
    }

    private static String summarize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String value = text
                .replaceAll("(?m)^\\s*#{1,6}\\s*", "")
                .replaceAll("\\*\\*([^*]+)\\*\\*", "$1")
                .replaceAll("`([^`]+)`", "$1")
                .replaceAll("(?m)^\\s*[-*•]\\s+", "")
                .replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll(" {2,}", " ")
                .trim();
        return AgentRunPreparationService.bound(value, MAX_ADVICE_PROJECTION_CODE_POINTS);
    }

    private static TracedChatModel requireTracedChatModel(ChatModel chatModel) {
        if (chatModel instanceof TracedChatModel traced) {
            return traced;
        }
        throw new IllegalStateException("图链路必须使用唯一的 TracedChatModel 入口，实际解析到: "
                + (chatModel == null ? "null" : chatModel.getClass().getName()));
    }
}
