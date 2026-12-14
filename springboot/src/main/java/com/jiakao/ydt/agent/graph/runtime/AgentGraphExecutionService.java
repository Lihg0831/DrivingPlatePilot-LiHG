package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.contract.AgentAnalysisOutcome;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/**
 * 统一的图执行门面（SPEC-06 FR-06-05 / §10 / T6-5）。
 *
 * <p>保留既有全部公开入口、{@link Prepared} 不可伪造签发契约、{@link #prepareAsync} 的
 * {@code REQUIRES_NEW} 事务与准入租约验证，以及全部兼容构造器；内部职责已收敛至
 * {@link AgentRunPreparationService}、{@link AgentGraphRunService}、
 * {@link AgentRunPersistenceService} 与统一 {@link FailureClassifier}。</p>
 */
@Service
public class AgentGraphExecutionService {

    /** 学生图的 graphId（与 {@code agent-graphs.yml} 逐字一致）。 */
    public static final String STUDENT_GRAPH_ID = "student_driving_graph";

    /** 学生运行的 agentType（与 {@code AiAgentRunService} 的角色映射一致）。 */
    public static final String STUDENT_AGENT_TYPE = "STUDENT_DRIVING";

    /** 学生入口固定的内部目标；它<strong>不是</strong>公开角色目录里的一项。 */
    public static final String STUDENT_GOAL = "STUDY_PLAN";

    /** 后端窗口缺省；与学生 Scope 解析器共用同一个数字。 */
    public static final int DEFAULT_PERIOD_DAYS = StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS;

    /** 学生证据条数缺省（与旧服务一致）。 */
    public static final int DEFAULT_TOP_K = 3;

    /** 学生事实行使用的服务端显示名：不带角色前缀，因此不会派生"事实外人名"形状。 */
    public static final String STUDENT_FACT_DISPLAY_NAME = "本人";

    /** 浏览器安全上限（§12.1）。 */
    public static final long MAX_BROWSER_SAFE_EXECUTION_MILLIS = 44_000L;

    /** final author 重试的用户消息模板。 */
    public static final String FINAL_AUTHOR_RETRY_INSTRUCTION =
            AgentGraphResultAssembler.DEFAULT_RETRY_INSTRUCTION;

    /** 学生请求摘要里保留的历史键。 */
    public static final Set<String> STUDENT_REQUEST_KEYS = Set.of(
            "graphId", "agentType", "subject", "windowDays", "goal", "internalGoal", "topK");

    /** 角色请求摘要里保留的历史键。 */
    public static final Set<String> ROLE_REQUEST_KEYS = Set.of(
            "graphId", "agentType", "analysisType", "periodDays", "focus");

    /** 内部目标在请求摘要里的键名。 */
    public static final String INTERNAL_GOAL_KEY = "internalGoal";

    public static final String CODE_SCOPE_UNAVAILABLE = "SCOPE_UNAVAILABLE";
    public static final String CODE_TIMEOUT = "TIMEOUT";
    public static final String CODE_TOOL_FAILURE = "TOOL_FAILURE";
    public static final String CODE_INVALID_REQUEST = "INVALID_REQUEST";
    public static final String CODE_AGENT_FAILURE = "AgentFailure";

    private final AgentRunPreparationService preparationService;
    private final AgentGraphRunService graphRunService;
    private final AgentRunPersistenceService persistenceService;

    @Autowired
    public AgentGraphExecutionService(
            AgentRunPreparationService preparationService,
            AgentGraphRunService graphRunService,
            AgentRunPersistenceService persistenceService) {
        this.preparationService = Objects.requireNonNull(preparationService, "preparationService");
        this.graphRunService = Objects.requireNonNull(graphRunService, "graphRunService");
        this.persistenceService = Objects.requireNonNull(persistenceService, "persistenceService");
    }

    public AgentGraphExecutionService(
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
            AiAgentRunService runService,
            AgentModelResolver modelResolver,
            AgentModelClientCache modelClientCache,
            ObjectProvider<TrajectoryStructuredLogger> structuredLogger,
            ObjectProvider<L2GraphExecutionPipeline> l2Pipeline,
            ObjectProvider<BusinessDashboardAssembler> dashboardAssembler,
            ObjectProvider<RoleAgentToolRegistry> roleTools,
            ObjectProvider<AgentRunEventHub> eventHub) {
        this(properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler, runService,
                modelResolver,
                modelClientCache,
                structuredLogger == null ? null : structuredLogger.getIfAvailable(),
                l2Pipeline == null ? null : l2Pipeline.getIfAvailable(),
                dashboardAssembler == null ? null : dashboardAssembler.getIfAvailable(),
                roleTools == null ? null : roleTools.getIfAvailable(),
                eventHub == null ? null : eventHub.getIfAvailable(),
                modelResolver != null || modelClientCache != null);
    }

    public AgentGraphExecutionService(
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
            AiAgentRunService runService,
            AgentModelResolver modelResolver,
            AgentModelClientCache modelClientCache,
            ObjectProvider<TrajectoryStructuredLogger> structuredLogger,
            ObjectProvider<L2GraphExecutionPipeline> l2Pipeline,
            ObjectProvider<BusinessDashboardAssembler> dashboardAssembler,
            ObjectProvider<RoleAgentToolRegistry> roleTools) {
        this(properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler, runService,
                modelResolver,
                modelClientCache,
                structuredLogger == null ? null : structuredLogger.getIfAvailable(),
                l2Pipeline == null ? null : l2Pipeline.getIfAvailable(),
                dashboardAssembler == null ? null : dashboardAssembler.getIfAvailable(),
                roleTools == null ? null : roleTools.getIfAvailable(),
                null,
                modelResolver != null || modelClientCache != null);
    }

    public AgentGraphExecutionService(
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
            AiAgentRunService runService,
            AgentModelResolver modelResolver,
            AgentModelClientCache modelClientCache,
            ObjectProvider<TrajectoryStructuredLogger> structuredLogger) {
        this(properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler, runService,
                Objects.requireNonNull(modelResolver, "modelResolver"),
                Objects.requireNonNull(modelClientCache, "modelClientCache"),
                structuredLogger == null ? null : structuredLogger.getIfAvailable(),
                null, null, null, null,
                true);
    }

    public AgentGraphExecutionService(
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
            AiAgentRunService runService) {
        this(properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler, runService, null, null, null, null, null, null, null, false);
    }

    private AgentGraphExecutionService(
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
            AiAgentRunService runService,
            AgentModelResolver modelResolver,
            AgentModelClientCache modelClientCache,
            TrajectoryStructuredLogger structuredLogger,
            L2GraphExecutionPipeline l2Pipeline,
            BusinessDashboardAssembler dashboardAssembler,
            RoleAgentToolRegistry roleTools,
            AgentRunEventHub eventHub,
            boolean modelPinningActive) {
        AgentModelResolver effectiveResolver = modelPinningActive
                ? Objects.requireNonNull(modelResolver, "modelResolver") : null;
        AgentModelClientCache effectiveCache = modelPinningActive
                ? Objects.requireNonNull(modelClientCache, "modelClientCache") : null;
        this.preparationService = new AgentRunPreparationService(
                properties, profileRegistry, runService, effectiveResolver);
        this.graphRunService = new AgentGraphRunService(
                properties, registry, graphChatModel, profileRegistry, agentScopeResolver,
                studentScopeResolver, drivingTools, factCollector, roleResultAssembler,
                ragContextAssembler, effectiveCache, structuredLogger, l2Pipeline,
                dashboardAssembler, roleTools, eventHub);
        this.persistenceService = new AgentRunPersistenceService(runService, eventHub);
    }

    public static String graphIdFor(RoleAgentType roleAgentType) {
        return AgentRunPreparationService.graphIdFor(roleAgentType);
    }

    public record Execution(
            long runId,
            String graphId,
            String agentType,
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            AgentTrajectoryRecorder recorder,
            RoleAgentFactBundle facts,
            DrivingAgentResponse studentResponse,
            RoleAgentAnalysisResponse roleResponse,
            AgentAnalysisOutcome outcome) {

        public Execution(
                long runId,
                String graphId,
                String agentType,
                AgentGraphResult graphResult,
                AgentGraphResultAssembler.Assembly assembly,
                AgentTrajectoryRecorder recorder,
                RoleAgentFactBundle facts,
                DrivingAgentResponse studentResponse,
                RoleAgentAnalysisResponse roleResponse) {
            this(runId, graphId, agentType, graphResult, assembly, recorder, facts,
                    studentResponse, roleResponse, null);
        }

        public Execution {
            Objects.requireNonNull(recorder, "recorder");
        }

        public boolean degraded() {
            if (graphResult == null) {
                if (roleResponse != null) {
                    return roleResponse.degraded();
                }
                if (studentResponse != null) {
                    return studentResponse.isDegraded();
                }
                return false;
            }
            return !graphResult.deliveredUsableContent();
        }
    }

    private static final class Issuance {
        private Issuance() {
        }
    }

    private static final Issuance ISSUED = new Issuance();

    public record Prepared(
            SecurityUser user,
            AgentGraphRequest request,
            RoleAgentType roleAgentType,
            long runId,
            String requestId,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            ResolvedAgentModelConfig modelSnapshot,
            Issuance issuance,
            Long enqueuedNanos,
            Long queueWaitMs) {

        public Prepared(
                SecurityUser user,
                AgentGraphRequest request,
                RoleAgentType roleAgentType,
                long runId,
                String requestId,
                long deadlineNanos,
                LocalDateTime factCutoffAt,
                ResolvedAgentModelConfig modelSnapshot,
                Issuance issuance) {
            this(user, request, roleAgentType, runId, requestId, deadlineNanos, factCutoffAt,
                    modelSnapshot, issuance, null, null);
        }

        public Prepared(
                SecurityUser user,
                AgentGraphRequest request,
                RoleAgentType roleAgentType,
                long runId,
                String requestId,
                long deadlineNanos,
                LocalDateTime factCutoffAt,
                Issuance issuance) {
            this(user, request, roleAgentType, runId, requestId, deadlineNanos, factCutoffAt,
                    null, issuance, null, null);
        }

        public Prepared {
            Objects.requireNonNull(user, "user");
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(request.graphId(), "request.graphId");
            Objects.requireNonNull(request.agentType(), "request.agentType");
            Objects.requireNonNull(factCutoffAt, "factCutoffAt");
            if (runId <= 0) {
                throw new IllegalArgumentException("已建行的运行必须有正数 runId，实际为 " + runId);
            }
            if (issuance != ISSUED) {
                throw new IllegalArgumentException(
                        "Agent 运行句柄只能由 AgentGraphExecutionService 在准入并建行之后签发");
            }
        }

        public Prepared withQueueTiming(long enqueuedNanos, long queueWaitMs) {
            return new Prepared(user, request, roleAgentType, runId, requestId, deadlineNanos,
                    factCutoffAt, modelSnapshot, issuance, enqueuedNanos, Math.max(0L, queueWaitMs));
        }

        public String graphId() {
            return request.graphId();
        }

        public String agentType() {
            return request.agentType();
        }

        public AgentAsyncSubmission submission() {
            return new AgentAsyncSubmission(runId, graphId());
        }
    }

    static Prepared issuePrepared(
            SecurityUser user,
            AgentGraphRequest request,
            RoleAgentType roleAgentType,
            long runId,
            String requestId,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            ResolvedAgentModelConfig modelSnapshot) {
        return new Prepared(user, request, roleAgentType, runId, requestId, deadlineNanos,
                factCutoffAt, modelSnapshot, ISSUED);
    }

    static Prepared signedPrepared(
            SecurityUser user,
            AgentGraphRequest request,
            long runId,
            String requestId,
            long deadlineNanos) {
        return new Prepared(user, request, null, runId, requestId, deadlineNanos,
                LocalDateTime.now(), ISSUED);
    }

    public Execution executeSync(SecurityUser user, AgentGraphRequest request) {
        return execute(preparationService.prepareSync(user, request));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Prepared prepareAsync(
            SecurityUser user,
            AgentGraphRequest request,
            AgentGraphAsyncExecutor.Admission admission) {
        if (admission == null || !admission.isHeld()) {
            throw new IllegalArgumentException(
                    "异步运行必须由 AgentGraphAsyncExecutor 在持有容量租约时准备，绝不允许先建行后占容量");
        }
        return preparationService.prepareAsync(user, request, admission);
    }

    public Execution execute(Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        long runStartNanos = System.nanoTime();
        String roleCode = graphRunService.effectiveRoleCode(prepared);
        AgentTrajectoryRecorder recorder = graphRunService.createRunRecorder(prepared);
        try {
            AgentGraphRunService.RunOutput output = graphRunService.execute(prepared, recorder);
            persistenceService.persistSuccess(
                    prepared.user(),
                    prepared.runId(),
                    roleCode,
                    prepared.graphId(),
                    output.persistedResult(),
                    output.traces(),
                    output.degraded(),
                    output.summary(),
                    output.orchestration(),
                    output.activeRecorder(),
                    output.degradedReasonCode(),
                    runStartNanos,
                    output.persistSpanLabel());
            return output.execution();
        } catch (RuntimeException failure) {
            ClassifiedFailure classified = FailureClassifier.classify(failure);
            persistenceService.persistFailure(
                    prepared.user(),
                    prepared.runId(),
                    roleCode,
                    prepared.graphId(),
                    recorder,
                    classified,
                    AgentGraphRunService.traceOf(recorder));
            throw failure;
        }
    }

    public boolean isStillRunning(Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        return persistenceService.isRunning(prepared.user(), prepared.runId());
    }

    public boolean isRunning(SecurityUser user, long runId) {
        return persistenceService.isRunning(user, runId);
    }

    public void abandon(Prepared prepared) {
        persistenceService.abandon(prepared);
    }

    public static String normalizeRequestText(String value) {
        return AgentRunPreparationService.normalizeRequestText(value);
    }

    public static long deadlineFor(long nowNanos, long budgetMillis) {
        return AgentRunPreparationService.deadlineFor(nowNanos, budgetMillis);
    }

    public static Duration remainingFor(long nowNanos, long deadlineNanos) {
        return AgentRunPreparationService.remainingFor(nowNanos, deadlineNanos);
    }
}
