package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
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
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 统一的<strong>同步</strong>图执行入口（M3 的接合点）：两个旧入口
 * （{@link DrivingAdviceAgentService#advise} 与
 * {@code com.jiakao.ydt.agent.role.service.RoleAgentRuntime#analyze}）都只调用
 * {@link #executeSync}，因此图的运行、服务端事实、事实门禁、兼容格式化、轨迹与运行记录只有
 * <em>一份</em>实现。
 *
 * <p><b>它拥有的东西</b>（顺序即实现顺序）：</p>
 * <ol>
 *   <li><b>开关校验</b>：学生看 {@code ai.agent.enabled}（{@code ai.agent} 总开关），
 *       角色<strong>只</strong>看 {@code ai.agent.role-agents.*}（§4.2：角色入口有自己的
 *       主开关，{@code enabledFor} 刻意忽略全局开关，控制器也不加全局门），两者都在任何运行
 *       记录创建之前判定；</li>
 *   <li><b>图 ID 与身份 Scope</b>：图 ID 由服务端目录给出，请求里非空的 graphId 只被复核；
 *       身份 Scope 由 {@link StudentAgentScopeResolver}/{@link AgentScopeResolver} 从登录主体解析；</li>
 *   <li><b>窗口缺省</b>：{@code periodDays}/{@code windowDays} 缺省
 *       {@value #DEFAULT_PERIOD_DAYS} 天，且<strong>通过 HTTP 可达</strong>（2026-09-18 起）：
 *       角色入口的 {@code RoleAgentRequestParser} 会把"客户端不传周期"解析成分析类型的目录缺省，
 *       学生入口的 {@code windowDays} 本来就可以缺省（见 {@link #resolvePeriodDays}）；</li>
 *   <li><b>整条运行的 deadline</b>：{@code min(44 秒浏览器安全上限, ai.agent.graph.sync-max-execution-millis)}
 *       从进入 {@link #run} 起生效，Scope 解析、事实读取、图运行与后续装配都在同一个预算内；
 *       传给 {@link AgentGraphRegistry#runTraced} 的是<strong>当时剩余</strong>的时间；</li>
 *   <li><b>运行记录</b>：{@code AiAgentRunService.start/complete/fail}。失败以<strong>固定文案 +
 *       稳定域代码</strong>（{@code SCOPE_UNAVAILABLE}/{@code TIMEOUT}/{@code TOOL_FAILURE}/
 *       {@code INVALID_REQUEST}/{@code AgentFailure}）落库，绝不回显内部异常文本；图已经跑起来
 *       之后的失败会把 recorder 的工具轨迹一起落库；</li>
 *   <li><b>服务端事实</b>：学生侧直接调用本人工具有界读取（subject 与检索词都由服务端给出；
 *       {@code MOCK_EXAM_STATS} 是唯一"必需"的事实工具，可选工具失败只降级不致命），
 *       角色侧委托 {@link RoleAgentFactCollector}；</li>
 *   <li><b>初始状态、图运行、护栏与 finalize</b>：由 {@link AgentGraphRegistry#runTraced} 执行
 *       （Task 9 的单一实现），本类拿回 recorder/guardrail 句柄；</li>
 *   <li><b>事实门禁 + 一次重试 + 兼容格式化 + 结果装配</b>：{@link AgentGraphResultAssembler}，
 *       重试与格式化都接到本次运行的 recorder + guardrail 上，预算计费是结构性的；</li>
 *   <li><b>兼容 DTO 投影</b>：{@code attachDelivery(...)}，降级状态只做 {@code ||}，绝不上调。</li>
 * </ol>
 *
 * <p><b>不变量</b>：这条路径没有任何指向旧 {@code Planner}/{@code Executor}/{@code Replanner}
 * 的依赖（§13.1）；一次护栏触发永远得到 {@code DEGRADED}；轨迹只从 recorder 读。</p>
 */
@Service
@Slf4j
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

    /**
     * 浏览器安全上限（§12.1）：整条同步运行不得超过它，与服务端 45 秒的
     * {@code DRIVING_AGENT_TIMEOUT_MS} 之间保留 1 秒余量。它<strong>同时</strong>封顶图预算与
     * 用于运行记录 {@code expires_at} 的预算。
     */
    public static final long MAX_BROWSER_SAFE_EXECUTION_MILLIS = 44_000L;

    /**
     * final author 重试的用户消息模板（{@code {factConstraint}} 由装配器替换）。
     *
     * <p><b>2026-09-18 修正：这里不再自持一份字面量。</b>此前它是<em>另一份</em>与装配器
     * {@link AgentGraphResultAssembler#DEFAULT_RETRY_INSTRUCTION} 平行的模板，两处各自演进：
     * 我把"禁止示例/占位数据"加在装配器那份上之后，真实运行走的重试路径<strong>根本没收到</strong>
     * ——线上 runs 199/203 的交付物里仍然出现 {@code 张三，20240510，待审核}。同一条缝上有两份
     * 会各自漂移的提示词，就是那类"修了但没生效"的来源；因此改成直接引用唯一那份。</p>
     */
    public static final String FINAL_AUTHOR_RETRY_INSTRUCTION =
            AgentGraphResultAssembler.DEFAULT_RETRY_INSTRUCTION;

    // ------------------------------------------------------------------
    // 运行记录契约（Task 12/16 的历史读者依赖它）
    // ------------------------------------------------------------------

    /** 学生请求摘要里保留的历史键（{@code windowDays}/{@code goal} 与退役前逐字一致）。 */
    public static final Set<String> STUDENT_REQUEST_KEYS = Set.of(
            "graphId", "agentType", "subject", "windowDays", "goal", "internalGoal", "topK");

    /** 角色请求摘要里保留的历史键（{@code analysisType}/{@code periodDays}/{@code focus} 不变）。 */
    public static final Set<String> ROLE_REQUEST_KEYS = Set.of(
            "graphId", "agentType", "analysisType", "periodDays", "focus");

    /** 内部目标在请求摘要里的键名；Task 16 读它即可拿到 {@value #STUDENT_GOAL}。 */
    public static final String INTERNAL_GOAL_KEY = "internalGoal";

    // ------------------------------------------------------------------
    // 失败契约（稳定域代码 + 固定文案，绝不回显内部异常文本）
    // ------------------------------------------------------------------

    public static final String CODE_SCOPE_UNAVAILABLE = "SCOPE_UNAVAILABLE";
    public static final String CODE_TIMEOUT = "TIMEOUT";
    public static final String CODE_TOOL_FAILURE = "TOOL_FAILURE";
    public static final String CODE_INVALID_REQUEST = "INVALID_REQUEST";
    public static final String CODE_AGENT_FAILURE = "AgentFailure";

    private static final String MESSAGE_SCOPE_UNAVAILABLE = "当前身份范围不可用";
    private static final String MESSAGE_TIMEOUT = "Agent 执行超时";
    private static final String MESSAGE_TOOL_FAILURE = "Agent 数据读取失败";
    private static final String MESSAGE_INVALID_REQUEST = "Agent 请求不受支持";
    private static final String MESSAGE_AGENT_FAILURE = "Agent 执行失败";

    /** 可选事实工具失败时的服务端 caveat（与退役前的 partial 文案一致）。 */
    private static final String PARTIAL_FACTS_CAVEAT = "部分事实读取失败，结果仅基于成功读取的数据";

    /** 图链路事实行的既有惯例前缀（学员甲/教练甲）；学员真名也按它成行。 */
    private static final String LEARNER_FACT_PREFIX = "学员";

    /** 敏感数据策略的替换标记；显示名落成它时按"不可用"处理。 */
    private static final String REDACTION_MARKER = "[已隐藏]";

    /** 事实行显示名的角色前缀（与 {@code RoleAgentNarrativeVerifier} 的形状抽取同一组词）。 */
    private static final List<String> FACT_NAME_PREFIXES =
            List.of("学员", "教练", "老师", "家长", "校长", "驾校");

    /** 工具轨迹里成功状态的既有字面量（与 {@code RoleAgentExecutor.ToolStatus.SUCCEEDED} 同名同值）。 */
    private static final String TRACE_OK = "SUCCEEDED";

    /** 工具轨迹里失败状态的既有字面量。 */
    private static final String TRACE_FAILED = "FAILED";

    private static final int MAX_FACT_DISPLAY_NAME_CODE_POINTS = 64;
    private static final int MAX_INPUT_CODE_POINTS = 200;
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
    private final AiAgentRunService runService;
    private final AgentModelResolver modelResolver;
    private final AgentModelClientCache modelClientCache;
    private final TrajectoryStructuredLogger structuredLogger;
    private final L2GraphExecutionPipeline l2Pipeline;
    private final BusinessDashboardAssembler dashboardAssembler;
    private final RoleAgentToolRegistry roleTools;
    private final AgentRunEventHub eventHub;
    private final RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
    private final RoleAgentNarrativeTemplates templates = new RoleAgentNarrativeTemplates();

    @Autowired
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

    /**
     * 兼容构造器（SPEC-04 T4-6 之前已注入 L2 流水线、业务看板与角色工具的调用方/单测）。
     */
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

    /**
     * 兼容构造器（SPEC-04 之前已注入动态模型固定与结构化日志的调用方/单测）。
     */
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

    /**
     * 兼容构造器（SPEC-01 T1-6 之前既有单测/嵌入式装配）：不注入动态模型解析与缓存，
     * 沿用构造期传入的 {@code graphChatModel} 与旧 {@code start} 重载。
     */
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
        this.runService = Objects.requireNonNull(runService, "runService");
        this.modelResolver = modelPinningActive ? Objects.requireNonNull(modelResolver, "modelResolver") : null;
        this.modelClientCache = modelPinningActive ? Objects.requireNonNull(modelClientCache, "modelClientCache") : null;
        this.structuredLogger = structuredLogger;
        this.l2Pipeline = l2Pipeline;
        this.dashboardAssembler = dashboardAssembler != null ? dashboardAssembler : new BusinessDashboardAssembler();
        this.roleTools = roleTools;
        this.eventHub = eventHub;
    }

    /** 角色 Agent 类型 -> 生产图 ID 的唯一映射（客户端不能选择）。 */
    public static String graphIdFor(RoleAgentType roleAgentType) {
        Objects.requireNonNull(roleAgentType, "roleAgentType");
        return switch (roleAgentType) {
            case COACH_TEACHING -> "coach_teaching_graph";
            case SCHOOL_OPERATION -> "school_operation_graph";
            case ADMIN_GOVERNANCE -> "admin_governance_graph";
        };
    }

    /**
     * 一次同步图执行的完整结果。
     *
     * @param runId           运行记录 ID
     * @param graphId         实际运行的图 ID
     * @param agentType       运行记录使用的 agentType
     * @param graphResult     图运行结果（交付物、状态、编排摘要与轨迹的唯一权威）
     * @param assembly        事实门禁/重试/兼容格式化之后的装配结果
     * @param recorder        本次运行的轨迹收集器（{@code graphResult.trajectory()} 的来源）
     * @param facts           服务端构建的事实集（事实门禁的输入）
     * @param studentResponse 学生兼容 DTO；角色入口为 {@code null}
     * @param roleResponse    角色兼容 DTO；学生入口为 {@code null}
     */
    public record Execution(
            long runId,
            String graphId,
            String agentType,
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            AgentTrajectoryRecorder recorder,
            RoleAgentFactBundle facts,
            DrivingAgentResponse studentResponse,
            RoleAgentAnalysisResponse roleResponse) {

        public Execution {
            Objects.requireNonNull(recorder, "recorder");
        }

        /**
         * 本次运行是否以显式降级收场。
         *
         * <p>判据是 {@code deliveredUsableContent()}（"有没有可用的真实交付物"），而不是
         * {@code graphResult.degraded()}：后者只认 {@code DEGRADED}，会让 {@code incomplete}
         * （作者没产出、交付物已换成兜底文案）的运行被 {@code AiAgentRunService.complete}
         * 落库成 {@code status=SUCCEEDED / degraded=0}——用户连续三次拿到"成功"却没有报告，
         * 就是这条判据造成的（线上 runs 89/94/95）。</p>
         */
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

    /**
     * 执行档位：同步入口用 44 秒内的浏览器安全预算（{@link #executeSync}），
     * 异步入口用 {@code ai.agent.graph.async-max-execution-millis}（缺省 120 秒，设计 §9.1）。
     *
     * <p>档位只影响<strong>整条运行的预算</strong>与运行记录的 {@code expires_at}；图、事实、
     * 工具、护栏、结果装配与轨迹仍然只有一份实现。它是本类的内部选择器：对外的两个入口是
     * {@link #executeSync} 与 {@link #prepareAsync}。</p>
     */
    private enum Mode {
        SYNC,
        ASYNC
    }

    /**
     * 一次<strong>已准入、已建行、尚未执行</strong>的运行：异步三步
     * （先占容量 → 再建 {@code RUNNING} 行 → 最后交接）的第二步产物。
     *
     * <p>它是 {@link #execute(Prepared)} 的输入，因此"提交线程只做准入与建行、worker 线程只做执行"
     * 这件事在类型上就成立：提交线程拿到的不是请求，而是一次已经定好图、预算、runId 与请求 ID 的运行。
     * 容量令牌由调用方（执行器）持有，本记录不参与准入。</p>
     *
     * <p><b>不可伪造（Task 16 carry-over 3）</b>：{@code Prepared} 曾经是一个
     * 公开规范构造器的 record，于是任何调用方都能<em>凭空</em>造一个运行句柄、绕过 4+8 准入
     * 直接调 {@link #execute(Prepared)}——那等于绕开"先占容量、再建行"的整条合同。现在它的
     * 规范构造器带一个<strong>外部无法命名</strong>的 {@link Issuance} 组件：只有本类
     * （外层类）能构造该类型，所以包外根本没有可编译的构造调用；{@link Issuance} 是私有静态
     * 嵌套类、唯一实例是 {@link #ISSUED}、且两者都不实现 {@code Serializable}，反射或序列化
     * 也造不出合法值（紧凑构造器用 {@code issuance != ISSUED} 判身份，不是 {@code equals}）。
     * 测试里的句柄改由 {@code prepareAsync}/{@code prepare} 或包内 {@code signedPrepared} 产出，
     * 因此这条不变式不是靠纪律。</p>
     *
     * <p>{@link #execute(Prepared)} 本身只做 {@code requireNonNull}：它<strong>不</strong>再复核
     * 签发标记——防线在类型上（见上），不在执行入口。</p>
     *
     * @param user          登录主体（身份与 Scope 的唯一来源）
     * @param request       服务端规范化后的请求（图 ID、agentType、窗口都已补齐）
     * @param roleAgentType 角色入口的枚举；学生入口为 {@code null}
     * @param runId         运行记录 ID（已经以 {@code RUNNING} 落库）
     * @param requestId     在提交线程上捕获的请求 ID（结构化日志用，绝不依赖发射点线程的 MDC）
     * @param deadlineNanos 本次运行的绝对 deadline（{@link System#nanoTime()} 时间轴）
     * @param issuance      签发标记（外部无法命名；只有 {@link #prepare} 能给出合法值）
     */
    private static final class Issuance {

        private Issuance() {
        }
    }

    /** 唯一合法的签发标记；{@link #prepare} 每次建行后放进 {@link Prepared}。 */
    private static final Issuance ISSUED = new Issuance();

    /**
     * 一次已建行但尚未执行的运行。
     *
     * @param factCutoffAt 本次运行的<strong>事实截止点</strong>：在创建运行记录的同一刻捕获一次
     *                     （早于 {@code AiAgentRunService.start} 若干毫秒，同一线程同一 JVM 时钟），
     *                     随后同时用于"运行开始预读的事实集"与"运行中途的工具输出"。
     *                     {@code biz_ai_agent_run} 上的 AI 运行计数（状态分桶 / 降级分桶 / 总量 /
     *                     失败 / 降级 / 两个比率）以它为唯一上界——这张表是自我引用且 append-only 的，
     *                     用"数据库的现在"当上界时两次读取会看到不同的行（线上 runs 353/357：
     *                     冻结事实 344、工具输出 345，报告被判成编造数字而降级）。
     */
    public record Prepared(SecurityUser user, AgentGraphRequest request,
                           RoleAgentType roleAgentType, long runId, String requestId,
                           long deadlineNanos, LocalDateTime factCutoffAt,
                           ResolvedAgentModelConfig modelSnapshot, Issuance issuance,
                           Long enqueuedNanos, Long queueWaitMs) {

        public Prepared(SecurityUser user, AgentGraphRequest request,
                        RoleAgentType roleAgentType, long runId, String requestId,
                        long deadlineNanos, LocalDateTime factCutoffAt,
                        ResolvedAgentModelConfig modelSnapshot, Issuance issuance) {
            this(user, request, roleAgentType, runId, requestId, deadlineNanos, factCutoffAt,
                    modelSnapshot, issuance, null, null);
        }

        public Prepared(SecurityUser user, AgentGraphRequest request,
                        RoleAgentType roleAgentType, long runId, String requestId,
                        long deadlineNanos, LocalDateTime factCutoffAt, Issuance issuance) {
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

        /** 绑定异步排队耗时（worker 开跑时由执行器传入）。 */
        public Prepared withQueueTiming(long enqueuedNanos, long queueWaitMs) {
            return new Prepared(user, request, roleAgentType, runId, requestId, deadlineNanos,
                    factCutoffAt, modelSnapshot, issuance, enqueuedNanos, Math.max(0L, queueWaitMs));
        }

        /** 服务端选定的图 ID。 */
        public String graphId() {
            return request.graphId();
        }

        /** 运行记录使用的 agentType。 */
        public String agentType() {
            return request.agentType();
        }

        /** 异步提交的对外句柄（设计 §8.4）。 */
        public AgentAsyncSubmission submission() {
            return new AgentAsyncSubmission(runId, graphId());
        }
    }

    /**
     * 包内签发缝：按"已建行"的真实字段形状签发一个运行句柄，<strong>不</strong>创建运行记录。
     *
     * <p>它唯一的调用者是 {@code AgentGraphAsyncExecutorHandoffTest}（与执行服务同包）：那个用例
     * 要在<em>构造出来的</em>有界线程池上确定性地撑开"许可已归还、队列仍满"的交接窗口，因此必须
     * 持有合法句柄。给它一个包内缝，好过让用例去 mock 一个 record（那样 {@code runId()}/
     * {@code request()} 会是假值），也好过把测试移到别的包。</p>
     *
     * <p>包外仍然无法命名 {@link Issuance}，所以这条缝<strong>不</strong>削弱
     * "{@code execute} 只能吃到 {@code submit} 签发的句柄"这条不变式。</p>
     */
    static Prepared signedPrepared(SecurityUser user, AgentGraphRequest request, long runId,
                                   String requestId, long deadlineNanos) {
        return new Prepared(user, request, null, runId, requestId, deadlineNanos,
                LocalDateTime.now(), ISSUED);
    }

    /**
     * 唯一的同步执行实现。
     *
     * @param user    登录主体（身份与 Scope 的唯一来源）
     * @param request 服务端规范化后的请求；其中的 graphId 只被复核，不被信任
     * @throws BusinessException        开关关闭、角色不匹配、事实不可用、超时等受控业务失败
     * @throws IllegalArgumentException 请求里的 graphId 与服务端目录不一致（客户端不可指定图）
     */
    public Execution executeSync(SecurityUser user, AgentGraphRequest request) {
        return execute(prepare(user, request, Mode.SYNC));
    }

    /**
     * 异步准备阶段（在提交线程上执行）：开关/身份/图 ID/科目/窗口校验 → 请求摘要 →
     * <strong>创建独立的 {@code RUNNING} 运行记录</strong>（120 秒异步预算）。
     *
     * <p><b>为什么把建行从 {@code executeSync} 里拆出来</b>：设计要求异步提交的顺序是
     * "先占 4+8 的容量、再建行、最后交接"，这样队列满时根本不会创建行（无孤儿 {@code RUNNING}）。
     * 建行需要服务端规范化后的请求摘要（{@code STUDENT_REQUEST_KEYS}/{@code ROLE_REQUEST_KEYS}）、
     * 标题与预算——它们只能有一份生产者，因此这一步留在执行服务里，执行器只负责"容量 → 调用本方法
     * → 交接"的顺序。</p>
     *
     * <p><b>{@code REQUIRES_NEW}（裁定）</b>：建行必须在交接之前<strong>提交</strong>，而且不受调用方
     * 外层事务影响。若建行只是加入调用方的外层事务，worker 就可能在外层提交之前读到这一行
     * （{@code requireRunning} 找不到 → 终态写不进去 → 行一直 {@code RUNNING} 到 {@code expires_at}
     * 才被 stale 恢复收走）。挂起外层事务、用独立事务提交建行，就从根上消除了这个窗口；
     * <strong>同步入口的传播行为不变</strong>（{@link #executeSync} 走私有准备阶段，没有事务注解）。</p>
     *
     * <p><b>准入租约</b>：本方法要求执行器签发的 {@link AgentGraphAsyncExecutor.Admission}。
     * 租约只能由执行器创建，因此"没有容量就没有行"是类型约束；调用方拿不到租约也就无法绕过
     * {@code AgentGraphAsyncExecutor.submit} 私自建行。</p>
     *
     * @param admission 执行器在拿到容量令牌之后签发的租约，必须仍然有效
     * @throws BusinessException        校验失败（<strong>发生在建行之前</strong>，不会留下记录）
     * @throws IllegalArgumentException 租约缺失或已经结算（调用方缺陷，绝不放行）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Prepared prepareAsync(SecurityUser user, AgentGraphRequest request,
                                 AgentGraphAsyncExecutor.Admission admission) {
        if (admission == null || !admission.isHeld()) {
            throw new IllegalArgumentException(
                    "异步运行必须由 AgentGraphAsyncExecutor 在持有容量租约时准备，绝不允许先建行后占容量");
        }
        return prepare(user, request, Mode.ASYNC);
    }

    /**
     * 准备阶段：开关/身份/图 ID/科目/窗口校验 → 请求摘要 → 创建独立的 {@code RUNNING} 运行记录。
     *
     * <p>两个入口共用它，只有预算档位与 {@code expires_at} 的宽限不同：
     * 同步档位沿用 {@link AiAgentRunService#DEFAULT_STALE_GRACE_MILLIS}，
     * 异步档位额外预留"最坏排队等待"（见 {@link #asyncStaleGraceMillis}）。</p>
     */
    private Prepared prepare(SecurityUser user, AgentGraphRequest request, Mode mode) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(request, "request");
        RoleAgentType roleAgentType = roleEntrance(request);
        requireEnabled(user, roleAgentType);

        String graphId = requireGraphId(request, roleAgentType);
        String agentType = roleAgentType == null ? STUDENT_AGENT_TYPE : roleAgentType.agentType();
        int periodDays = resolvePeriodDays(request, roleAgentType);
        if (roleAgentType == null) {
            // 学生科目是服务端字段，先在创建运行记录之前校验（越界属于边界错误）。
            studentSubject(request);
        }
        AgentGraphRequest normalized = request.withEntrance(graphId, agentType)
                .withNormalized(normalizedInput(request, roleAgentType), periodDays);

        // SPEC-01 §13.2：在创建 RUNNING 行之前解析一次模型配置快照；若解析失败（如配置缺失或
        // Origin 失配），在 start 之前就失败，绝不留下孤儿 RUNNING 行。
        ResolvedAgentModelConfig modelSnapshot = null;
        AgentModelRunPin modelPin = null;
        if (modelResolver != null) {
            modelSnapshot = modelResolver.resolve(user == null ? null : user.getRoleCode());
            modelPin = AgentModelRunPin.from(modelSnapshot);
        }

        long budgetMillis = mode == Mode.ASYNC ? asyncExecutionBudgetMillis() : executionBudgetMillis();
        long deadlineNanos = deadlineNanos(budgetMillis);
        Map<String, Object> persisted = persistedRequest(request, graphId, agentType, periodDays);
        // 请求 ID 在入口线程上捕获一次：结构化日志在产生点发射，异步入口把模型调用搬到别的线程时
        // 也不会丢请求上下文（§11.5）。
        String requestId = TrajectoryStructuredLogger.currentRequestId();
        String title = runTitle(normalized);
        // 同步档位在未启用模型固定时保持 5 参 start；启用模型固定时使用 8 参 start 持久化
        // AgentModelRunPin，同时保持 SYNC 的 graph_id 为 NULL 直到终态写入。
        //
        // 异步档位把"最坏排队等待"预留进 expires_at，并在建行时就写上服务端已经定好的 graph_id：
        // 一条仍在 RUNNING（或排队、或被 stale 收走）的行读详情时也能给出与异步提交响应一致的
        // 图身份（Task 16 carry-over 5）。终态写入再写一次同样的值，因此没有第二份真相。
        // 事实截止点在建行**之前**捕获一次，整条运行共用（见 Prepared#factCutoffAt）：
        // 本次运行自己的行（started_at >= 截止点）因此必然落在统计窗口之外，运行期间插入的任何行
        // （同批次的兄弟运行）也一样——冻结窗口只覆盖"运行开始时已经存在"的行。
        LocalDateTime factCutoffAt = LocalDateTime.now();
        LocalDateTime queuedAt = mode == Mode.ASYNC ? factCutoffAt : null;
        final AgentModelRunPin effectivePin = modelPin;
        long runId = AiAgentRunService.withPendingQueuedAt(queuedAt, () -> {
            if (modelResolver != null) {
                return runService.start(
                        user,
                        agentType,
                        title,
                        persisted,
                        budgetMillis,
                        mode == Mode.ASYNC
                                ? asyncStaleGraceMillis(budgetMillis)
                                : AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS,
                        mode == Mode.ASYNC ? graphId : null,
                        effectivePin);
            }
            return mode == Mode.ASYNC
                    ? runService.start(user, agentType, title, persisted, budgetMillis,
                            asyncStaleGraceMillis(budgetMillis), graphId)
                    : runService.start(user, agentType, title, persisted, budgetMillis);
        });
        return new Prepared(user, normalized, roleAgentType, runId, requestId, deadlineNanos,
                factCutoffAt, modelSnapshot, ISSUED);
    }

    /**
     * 执行阶段：跑完整条图运行并写终态。同步入口在请求线程上调用，异步入口在 worker 线程上调用，
     * <strong>两条路径是同一份实现</strong>（图、服务端事实、事实门禁、重试、兼容格式化、轨迹、
     * 结果装配、运行记录）。
     */
    public Execution execute(Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        return run(prepared.user(), prepared.request(), prepared.roleAgentType(),
                prepared.runId(), prepared.requestId(), prepared.deadlineNanos(),
                prepared.factCutoffAt(), prepared.modelSnapshot(),
                prepared.enqueuedNanos(), prepared.queueWaitMs());
    }

    /**
     * 只读预检：这一次运行的行是否仍然是 {@code RUNNING}。
     *
     * <p>异步 worker 在开跑前调用它。行可能已经被 stale 恢复收成 {@code FAILED}（排队时间超过了
     * {@code expires_at}），此时 worker 直接跳过，而不是白烧一整份 120 秒预算、最后在终态写入上
     * 被"运行不存在或已结束"拒掉。本方法不做任何恢复或写入；读失败由调用方按 fail-open 处理。</p>
     */
    public boolean isStillRunning(Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        return runService.isRunning(prepared.user(), prepared.runId());
    }

    /** 只读预检：给定 runId 对当前用户是否仍处于 RUNNING（SPEC-02A FR-2A-10 短窗去重使用）。 */
    public boolean isRunning(SecurityUser user, long runId) {
        return user != null && runId > 0 && runService.isRunning(user, runId);
    }

    /**
     * 一次已建行但<strong>永远不会执行</strong>的运行（应用关闭时被丢弃，或交接失败）：
     * 立即写终态 {@code FAILED}，绝不留下一条谁也收不掉的 {@code RUNNING}。
     *
     * <p>错误类型与文案复用 stale 恢复的同一对常量
     * （{@link AiAgentRunService#FAILURE_INTERRUPTED}/{@link AiAgentRunService#MESSAGE_INTERRUPTED}），
     * 因此"服务中断导致没跑成"在历史列表里只有一种形状，页面不需要区分两种孤儿。</p>
     *
     * <p>本方法<strong>不</strong>释放准入容量：容量归提交方与任务自身结算，这里只写运行记录。</p>
     *
     * @throws BusinessException 该行已经被收成终态（例如已经被 stale 恢复抢先收走）
     */
    public void abandon(Prepared prepared) {
        Objects.requireNonNull(prepared, "prepared");
        try {
            runService.fail(prepared.user(), prepared.runId(),
                    AiAgentRunService.FAILURE_INTERRUPTED, AiAgentRunService.MESSAGE_INTERRUPTED,
                    List.of(), prepared.graphId(), null);
        } finally {
            publishFailed(prepared.runId(),
                    prepared.user() == null ? null : prepared.user().getRoleCode(),
                    prepared.graphId(), AiAgentRunService.MESSAGE_INTERRUPTED);
        }
    }

    // ------------------------------------------------------------------
    // pipeline
    // ------------------------------------------------------------------

    private Execution run(SecurityUser user, AgentGraphRequest request, RoleAgentType roleAgentType,
                          long runId, String requestId, long deadlineNanos,
                          LocalDateTime factCutoffAt, ResolvedAgentModelConfig modelSnapshot,
                          Long enqueuedNanos, Long queueWaitMs) {
        long runStartNanos = System.nanoTime();
        String effectiveRoleCode = roleAgentType == null ? "STUDENT" : roleCodeOf(roleAgentType);
        AgentTrajectoryRecorder recorder = createRunRecorder(
                request, user, roleAgentType, runId, requestId, enqueuedNanos, queueWaitMs);
        try {
            checkDeadline(deadlineNanos);
            AgentScope roleScope = null;
            RoleAgentAnalysisType analysis = null;
            StudentAgentScopeResolver.StudentScope studentScope = null;
            if (roleAgentType != null) {
                roleScope = requireRoleScope(user, roleAgentType);
                // 只求值一次（review fix round 2，Minor 1）：目录校验、事实读取与结果装配共用它。
                analysis = requireAnalysis(request, roleAgentType);
            } else {
                // 学生身份由服务端解析器复核：非学生/未启用在这里就是边界错误。
                studentScope = studentScopeResolver.resolve(user, request.periodDays());
            }
            checkDeadline(deadlineNanos);

            if (l2Pipeline != null && properties.getGraph() != null
                    && properties.getGraph().isDeterministicFactsEnabledFor(effectiveRoleCode)) {
                return executeViaL2(user, request, roleAgentType, roleScope, analysis, studentScope,
                        runId, deadlineNanos, factCutoffAt, modelSnapshot, recorder, runStartNanos);
            }

            publishStage(runId, effectiveRoleCode, request.graphId(),
                    AgentRunSseEvent.STAGE_COLLECTING_FACTS, "server_facts", null);
            ServerFacts facts = roleAgentType == null
                    ? readStudentFacts(user, request, deadlineNanos)
                    : readRoleFacts(roleScope, analysis, request, deadlineNanos, factCutoffAt);
            checkDeadline(deadlineNanos);

            if (roleAgentType != null && hasNoUsableFacts(roleScope, facts.bundle())) {
                return noDataExecution(user, request, roleScope, analysis, facts, runId, recorder, runStartNanos);
            }

            TracedChatModel runModel = resolveRunModel(modelSnapshot);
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
                AgentTrajectoryRecorder.SpanHandle persistSpan = activeRecorder.beginSpan(
                        AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化运行结果");
                activeRecorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化运行结果");
                AgentRunMetrics metrics = collectMetricsSafely(runId, activeRecorder, response.isDegraded(), reasonCode);
                List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, activeRecorder);
                completeRunSafely(user, runId, response, traceOf(activeRecorder),
                        response.isDegraded(),
                        subjectLabel(request.subject()) + "：" + summarize(response.getAdvice()),
                        request.graphId(), assembly.run().orchestration(), persistedEvents, metrics);
                publishCompleted(runId, effectiveRoleCode, request.graphId(),
                        response.isDegraded() ? "DEGRADED" : "SUCCEEDED",
                        response.isDegraded(), elapsedMillisSince(runStartNanos));
                return new Execution(runId, request.graphId(), request.agentType(), assembly.run(),
                        assembly, activeRecorder, facts.bundle(), response, null);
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
            AgentTrajectoryRecorder.SpanHandle persistSpan = activeRecorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化运行结果");
            activeRecorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化运行结果");
            AgentRunMetrics metrics = collectMetricsSafely(runId, activeRecorder, response.degraded(), reasonCode);
            List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, activeRecorder);
            completeRunSafely(user, runId, response, traceOf(activeRecorder),
                    response.degraded(), response.summary(),
                    request.graphId(), assembly.run().orchestration(), persistedEvents, metrics);
            publishCompleted(runId, effectiveRoleCode, request.graphId(),
                    response.degraded() ? "DEGRADED" : "SUCCEEDED",
                    response.degraded(), elapsedMillisSince(runStartNanos));
            return new Execution(runId, request.graphId(), request.agentType(), assembly.run(),
                    assembly, activeRecorder, facts.bundle(), null, response);
        }
        catch (RuntimeException failure) {
            RunFailure classified = classifyFailure(failure);
            AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化失败状态");
            recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化失败状态");
            AgentRunMetrics metrics = collectMetricsSafely(runId, recorder, true, classified.code());
            List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
            List<AiAgentToolTrace> traces = traceOf(recorder);
            // 终态只写一次：图的身份 + recorder 已经产生的事件（图内抛出时也带上部分轨迹）。
            try {
                failRunSafely(user, runId, classified.code(), classified.message(),
                        traces, request.graphId(), persistedEvents, metrics);
            } finally {
                publishFailed(runId, effectiveRoleCode, request.graphId(), classified.message());
            }
            throw failure;
        }
    }

    /**
     * SPEC-04 FR-04-01 / T4-4 / T4-5：L2 确定性取证 + 单次结构化作者执行通道。
     * 共享同一套 Scope、Model Pin、RunId、Recorder、Metrics 与持久化契约。
     */
    private Execution executeViaL2(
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
            AgentTrajectoryRecorder recorder,
            long runStartNanos) {
        TracedChatModel runModel = resolveRunModel(modelSnapshot);
        AgentGraphDefinition definition = registry.definition(request.graphId());
        String contractVersion = registry.contractVersion();
        List<String> sharedContract = registry.sharedWritingContract();

        if (roleAgentType == null) {
            L2GraphExecutionPipeline.L2Outcome outcome = l2Pipeline.executeStudent(
                    runId, user, request, studentScope, definition, drivingTools, runModel,
                    recorder, deadlineNanos, factCutoffAt, contractVersion, sharedContract);
            DrivingAgentResponse response = outcome.studentResponse();
            AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化运行结果");
            recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化运行结果");
            AgentRunMetrics metrics = collectMetricsSafely(
                    runId, recorder, response.isDegraded(), outcome.degradedReasonCode());
            List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
            completeRunSafely(user, runId, response, traceOf(recorder),
                    response.isDegraded(),
                    subjectLabel(request.subject()) + "：" + summarize(response.getAdvice()),
                    request.graphId(), outcome.graphResult().orchestration(), persistedEvents, metrics);
            publishCompleted(runId, "STUDENT", request.graphId(),
                    response.isDegraded() ? "DEGRADED" : "SUCCEEDED",
                    response.isDegraded(), elapsedMillisSince(runStartNanos));
            return new Execution(runId, request.graphId(), request.agentType(), outcome.graphResult(),
                    outcome.assembly(), recorder, outcome.facts(), response, null);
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
        AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化运行结果");
        recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化运行结果");
        AgentRunMetrics metrics = collectMetricsSafely(
                runId, recorder, response.degraded(), outcome.degradedReasonCode());
        List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
        completeRunSafely(user, runId, response, traceOf(recorder),
                response.degraded(), response.summary(),
                request.graphId(), orchestration, persistedEvents, metrics);
        publishCompleted(runId, roleCode, request.graphId(),
                response.degraded() ? "DEGRADED" : "SUCCEEDED",
                response.degraded(), elapsedMillisSince(runStartNanos));
        return new Execution(runId, request.graphId(), request.agentType(), outcome.graphResult(),
                outcome.assembly(), recorder, outcome.facts(), null, response);
    }

    private AgentTrajectoryRecorder createRunRecorder(
            AgentGraphRequest request, SecurityUser user, RoleAgentType roleAgentType,
            long runId, String requestId, Long enqueuedNanos, Long queueWaitMs) {
        String roleCode = roleAgentType != null
                ? roleCodeOf(roleAgentType)
                : (user != null && user.getRoleCode() != null && !user.getRoleCode().isBlank()
                ? user.getRoleCode().trim().toUpperCase(java.util.Locale.ROOT)
                : "STUDENT");
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(request.graphId(), roleCode);
        recorder.useRunId(runId);
        recorder.useRequestId(requestId);
        long workerStartNanos = System.nanoTime();
        if (enqueuedNanos != null && queueWaitMs != null) {
            recorder.useTimelineOrigin(enqueuedNanos, queueWaitMs);
            recorder.markWorkerStarted(workerStartNanos);
            recorder.recordQueueSpan(queueWaitMs);
        } else {
            recorder.useTimelineOrigin(workerStartNanos, null);
            recorder.markWorkerStarted(workerStartNanos);
        }
        return recorder;
    }

    private List<AgentTrajectoryEvent> persistedEventsSafely(long runId, AgentTrajectoryRecorder recorder) {
        try {
            return recorder.persistedEvents();
        } catch (RuntimeException ex) {
            log.warn("ai_agent_trajectory_collection_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
            return null;
        }
    }

    private void completeRunSafely(SecurityUser user, long runId, Object result,
                                   List<AiAgentToolTrace> trace, boolean degraded, String summary,
                                   String graphId, AgentOrchestration orchestration,
                                   List<AgentTrajectoryEvent> trajectory, AgentRunMetrics metrics) {
        try {
            AiAgentRunService.withPendingMetrics(metrics, () -> runService.complete(
                    user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory));
        } catch (BusinessException ex) {
            if (trajectory != null && isTrajectoryPersistenceError(ex)) {
                log.warn("ai_agent_trajectory_persist_fallback runId={} reason=trajectory_encode_failed", runId);
                AiAgentRunService.withPendingMetrics(metrics, () -> runService.complete(
                        user, runId, result, trace, degraded, summary, graphId, orchestration, null));
                return;
            }
            throw ex;
        }
    }

    private void failRunSafely(SecurityUser user, long runId, String errorType, String safeMessage,
                               List<AiAgentToolTrace> trace, String graphId,
                               List<AgentTrajectoryEvent> trajectory, AgentRunMetrics metrics) {
        try {
            AiAgentRunService.withPendingMetrics(metrics, () -> runService.fail(
                    user, runId, errorType, safeMessage, trace, graphId, trajectory));
        } catch (BusinessException ex) {
            if (trajectory != null && isTrajectoryPersistenceError(ex)) {
                log.warn("ai_agent_trajectory_persist_fallback runId={} reason=trajectory_encode_failed", runId);
                AiAgentRunService.withPendingMetrics(metrics, () -> runService.fail(
                        user, runId, errorType, safeMessage, trace, graphId, null));
                return;
            }
            throw ex;
        }
    }

    private static boolean isTrajectoryPersistenceError(BusinessException ex) {
        String msg = ex.getMessage();
        return msg != null && msg.contains("Agent 轨迹");
    }

    private AgentRunMetrics collectMetricsSafely(long runId, AgentTrajectoryRecorder recorder,
                                                 boolean degraded, String rawReasonCode) {
        try {
            return recorder.metricsSnapshot(degraded, rawReasonCode);
        } catch (RuntimeException ex) {
            log.warn("ai_agent_metrics_collection_failed runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
            return null;
        }
    }

    private static String resolveDegradedReasonCode(
            boolean degraded,
            AgentGraphResultAssembler.Assembly assembly,
            AgentGraphResult result,
            ServerFacts facts) {
        if (!degraded) {
            return null;
        }
        if (assembly != null && assembly.deliveryDegraded()) {
            return AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT;
        }
        if (result != null && result.orchestration() != null
                && result.orchestration().guardrailTripped() != null
                && !result.orchestration().guardrailTripped().isBlank()) {
            return DegradedReasonCodeMapper.normalizeCode(result.orchestration().guardrailTripped());
        }
        if (facts != null && facts.partial()) {
            return "PARTIAL_FACTS";
        }
        if (result != null && !result.deliveredUsableContent()) {
            return "NO_DELIVERY";
        }
        return "UNKNOWN";
    }

    /**
     * "范围内没有可用事实"的判据，与 {@code RoleAgentResultAssembler}/{@code RoleAgentSituationAssembler}
     * 里的同名判据逐条一致（管理员图看聚合行，其余角色看整个 bundle）。
     *
     * <p>复制这份两行判据而不是抽公共工具，是因为它与那两处的语义必须同时演进：一旦管理员图
     * 改成"聚合为空也算有数据"，这里必须一起改，而放在同一个服务里最容易被同一批测试覆盖。</p>
     */
    private static boolean hasNoUsableFacts(AgentScope scope, RoleAgentFactBundle facts) {
        if (scope == null || facts == null) {
            return false;
        }
        return scope.agentType() == RoleAgentType.ADMIN_GOVERNANCE
                ? facts.aggregates().isEmpty()
                : facts.isEmpty();
    }

    /**
     * 无可用事实的收场：产出 {@code NO_DATA} 响应、写终态、<strong>不启动图、不调用任何模型</strong>。
     *
     * <p>编排摘要用零计数（0 轮 / 0 次调用 / 0 token）与空的护栏名，因此页面与历史列表看到的是
     * "这次分析没有可分析的数据"，而不是一次降级。轨迹同样为空——本来就没有发生过推理。</p>
     */
    private Execution noDataExecution(SecurityUser user, AgentGraphRequest request, AgentScope scope,
                                      RoleAgentAnalysisType analysis, ServerFacts facts, long runId,
                                      AgentTrajectoryRecorder recorder, long runStartNanos) {
        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                runId, scope, analysis, facts.bundle(), List.of());
        RoleAgentAnalysisResponse response = facts.partial() ? markPartial(baseline) : baseline;
        response = response.withDashboard(dashboardAssembler.assembleRole(
                scope.agentType(), analysis, facts.bundle(), response, "", List.of()));
        String roleCode = roleCodeOf(scope.agentType());
        AgentOrchestration orchestration = new AgentOrchestration(
                request.graphId(), roleCode, 0, 0, 0L, 0L, 0L,
                "", "", false, "");
        AgentTrajectoryRecorder.SpanHandle persistSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_PERSIST, "run_store", "", "持久化无数据结果");
        recorder.endSpan(persistSpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "持久化无数据结果");
        String reasonCode = response.degraded() ? "PARTIAL_FACTS" : null;
        AgentRunMetrics metrics = collectMetricsSafely(runId, recorder, response.degraded(), reasonCode);
        List<AgentTrajectoryEvent> persistedEvents = persistedEventsSafely(runId, recorder);
        completeRunSafely(user, runId, response, List.of(),
                response.degraded(), response.summary(),
                request.graphId(), orchestration, persistedEvents, metrics);
        publishCompleted(runId, roleCode, request.graphId(),
                response.degraded() ? "DEGRADED" : "SUCCEEDED",
                response.degraded(), elapsedMillisSince(runStartNanos));
        return new Execution(runId, request.graphId(), request.agentType(), null, null, recorder,
                facts.bundle(), null, response);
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

    private void publishCompleted(long runId, String roleCode, String graphId,
                                  String status, boolean degraded, long durationMs) {
        if (eventHub != null) {
            eventHub.publishCompleted(runId, roleCode, graphId, status, degraded, durationMs);
        }
    }

    private void publishFailed(long runId, String roleCode, String graphId, String safeMessage) {
        if (eventHub != null) {
            eventHub.publishFailed(runId, roleCode, graphId, safeMessage);
        }
    }

    private static long elapsedMillisSince(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    /**
     * 角色编码（{@code COACH}/{@code SCHOOL}/{@code ADMIN}），与 YAML 里各图的 {@code roleCode} 逐字一致。
     * 无数据出口没有图定义可读，因此由 {@link RoleAgentType} 反推。
     */
    private static String roleCodeOf(RoleAgentType type) {
        return switch (type) {
            case COACH_TEACHING -> "COACH";
            case SCHOOL_OPERATION -> "SCHOOL";
            case ADMIN_GOVERNANCE -> "ADMIN";
        };
    }

    private TracedChatModel resolveRunModel(ResolvedAgentModelConfig modelSnapshot) {
        if (modelSnapshot != null && modelClientCache != null) {
            ChatModel raw = modelClientCache.getOrCreate(modelSnapshot);
            return new TracedChatModel(
                    raw,
                    modelSnapshot.modelName(),
                    modelSnapshot.provider(),
                    structuredLogger);
        }
        return this.tracedChatModel;
    }

    /**
     * 事实门禁 + 一次重试 + 兼容格式化：重试与格式化都接到<strong>本次运行</strong>的
     * recorder + guardrail 与本次运行固定的 {@code runModel} 上，因此它们的
     * {@code maxLlmCalls}/{@code maxTotalTokens} 计费与模型固定都是结构性的。
     */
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
                        effectiveModel, scope, FINAL_AUTHOR_RETRY_INSTRUCTION,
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

    /**
     * 交付物门禁要用的<strong>分析窗口</strong>：与 {@link #resolvePeriodDays(AgentGraphRequest, RoleAgentType)}
     * 同一口径（缺省 {@value #DEFAULT_PERIOD_DAYS} 天）。
     *
     * <p>角色侧与学生侧的规范化逻辑逐字等价（都在 {@code null} 时取
     * {@value #DEFAULT_PERIOD_DAYS}、都校验 1..365），因此这里不再区分 graph 类型；
     * 越界值根本到不了这一步（{@code run} 早已拒绝），真到了也只按"没有窗口"处理。</p>
     */
    private static Integer resolvedPeriodDays(AgentGraphRequest request) {
        return request.periodDays() == null ? DEFAULT_PERIOD_DAYS : request.periodDays();
    }

    /**
     * 取本图 final author 的角色卡（{@code system_prompt}），供重试缝注入。
     *
     * <p>2026-09-18 线上 run 207：重试只带"上一版没通过 + 一句约束"时，模型回了一句
     * {@code 无有效交付物可生成。}（10 字符）并顶掉了一份 1418 字的真报告。角色卡是
     * "你是什么角色、要产出什么样的完整交付物"的唯一来源，所以必须一起带上。</p>
     *
     * <p>取不到时返回 {@code null}（例如图定义缺失或作者名不匹配），重试退化为只发用户消息——
     * 与旧行为一致，绝不因此让装配失败。</p>
     */
    private String finalAuthorSystemPrompt(String graphId, String finalAuthor) {
        if (graphId == null || graphId.isBlank() || finalAuthor == null || finalAuthor.isBlank()) {
            return null;
        }
        try {
            return registry.definition(graphId).experts().stream()
                    .filter(expert -> finalAuthor.equals(expert.name()))
                    .map(expert -> expert.systemPrompt())
                    .filter(prompt -> prompt != null && !prompt.isBlank())
                    .findFirst()
                    .orElse(null);
        }
        catch (RuntimeException missingDefinition) {
            log.debug("ai_agent_retry_system_prompt_unavailable graphId={} finalAuthor={} detail={}",
                    graphId, finalAuthor, missingDefinition.getMessage());
            return null;
        }
    }

    /**
     * 结果装配器：`scope` 为 {@code null} 时只做投影（不再发起模型调用），
     * 因此兼容 DTO 的装配不会第二次计费。
     */
    private AgentGraphResultAssembler assembler(AgentModelCallScope scope) {
        return assembler(scope, this.tracedChatModel, null);
    }

    private AgentGraphResultAssembler assembler(AgentModelCallScope scope, TracedChatModel model,
                                                AtomicBoolean formatInvoked) {
        TracedChatModel effectiveModel = model != null ? model : this.tracedChatModel;
        AgentCompatibilityFormatter formatter = scope == null
                ? null : tracedFormatter(effectiveModel, scope, formatInvoked);
        return new AgentGraphResultAssembler(verifier, formatter, templates);
    }

    private AgentCompatibilityFormatter tracedFormatter(TracedChatModel chatModel,
                                                        AgentModelCallScope scope,
                                                        AtomicBoolean formatInvoked) {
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
                org.springframework.ai.chat.model.ChatResponse response =
                        chatModel.call(new org.springframework.ai.chat.prompt.Prompt(prompt), scope);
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

    // ------------------------------------------------------------------
    // request normalization / boundary
    // ------------------------------------------------------------------

    private RoleAgentType roleEntrance(AgentGraphRequest request) {
        if (!request.roleEntrance()) {
            return null;
        }
        String agentType = request.agentType();
        if (agentType != null) {
            for (RoleAgentType type : RoleAgentType.values()) {
                if (type.agentType().equals(agentType)) {
                    return type;
                }
            }
        }
        return profileRegistry.profileForRole(agentType).agentType();
    }

    /**
     * 开关校验（finding 1）。§4.2 把 {@code ai.agent.role-agents.enabled} 定为<strong>角色入口</strong>
     * 的主开关，{@code AiAgentProperties.RoleAgents.enabledFor} 刻意忽略全局
     * {@code ai.agent.enabled}，{@code RoleAgentController} 也不加全局门。因此：
     * 学生入口看全局开关；角色入口<strong>只</strong>看角色开关 + 角色码一致性。
     */
    private void requireEnabled(SecurityUser user, RoleAgentType roleAgentType) {
        if (roleAgentType == null) {
            if (properties == null || !properties.isEnabled()) {
                throw new BusinessException("驾考 Agent 功能未启用");
            }
            return;
        }
        if (properties == null || properties.getRoleAgents() == null
                || !properties.getRoleAgents().enabledFor(roleAgentType)) {
            throw new BusinessException(403, "当前角色 Agent 未启用");
        }
        if (user == null || user.getId() == null || user.getRoleCode() == null) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
        try {
            if (RoleAgentType.forRole(user.getRoleCode()) != roleAgentType) {
                throw new BusinessException(403, "当前角色未授权使用角色 Agent");
            }
        }
        catch (IllegalArgumentException notARole) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
    }

    private static String requireGraphId(AgentGraphRequest request, RoleAgentType roleAgentType) {
        String expected = roleAgentType == null ? STUDENT_GRAPH_ID : graphIdFor(roleAgentType);
        // 空 graphId 表示"由服务端目录选定"，只有非空且与服务端目录不一致的值才是拒绝理由。
        if (request.graphId() != null && !request.graphId().isBlank() && !expected.equals(request.graphId())) {
            throw new IllegalArgumentException("服务端选定的图是 " + expected
                    + "，请求里的 graphId 不可被客户端覆盖: " + request.graphId());
        }
        return expected;
    }

    /**
     * 时间窗口的服务端规范化。
     *
     * <p><b>角色侧</b>：{@code periodDays == null} 取后端缺省
     * {@value #DEFAULT_PERIOD_DAYS} 天，越界（不在 1..365）拒绝。HTTP 边界上的
     * {@code RoleAgentRequestParser} 已经按分析类型补齐同一个缺省（客户端不传周期也走这里），
     * 因此 {@code null} 主要出现在服务端直接调用。
     * <b>学生侧</b>照旧复用 {@link StudentAgentScopeResolver#periodDays(Integer)}（同一缺省与边界）。</p>
     */
    private int resolvePeriodDays(AgentGraphRequest request, RoleAgentType roleAgentType) {
        Integer requested = request.periodDays();
        if (roleAgentType == null) {
            // 学生侧复用身份解析器自己的窗口规范化（缺省 DEFAULT_PERIOD_DAYS，越界拒绝）。
            return StudentAgentScopeResolver.periodDays(requested);
        }
        int periodDays = requested == null ? DEFAULT_PERIOD_DAYS : requested;
        if (periodDays < StudentAgentScopeResolver.MIN_PERIOD_DAYS
                || periodDays > StudentAgentScopeResolver.MAX_PERIOD_DAYS) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
        return periodDays;
    }

    private String normalizedInput(AgentGraphRequest request, RoleAgentType roleAgentType) {
        String raw = request.input();
        if (raw == null || raw.isBlank()) {
            raw = request.goal() == null ? "" : request.goal();
        }
        if (roleAgentType != null && request.analysisType() != null) {
            raw = request.analysisType() + (raw.isBlank() ? "" : "：" + raw);
        }
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim(), MAX_INPUT_CODE_POINTS);
    }

    /**
     * 运行记录的请求摘要（finding 5）：<strong>稳定、脱敏、键集合固定</strong>。
     *
     * <p>历史读者的输入形状保持不变：学生侧仍是 {@code {subject, windowDays, goal, topK}}，
     * 角色侧仍是 {@code {analysisType, periodDays, focus}}；内部目标
     * {@value #STUDENT_GOAL} 另挂在 {@value #INTERNAL_GOAL_KEY}，{@code graphId}/{@code agentType}
     * 是 Task 12/16 需要的图身份。绝不把原始 {@code AgentGraphRequest} 直接落库（那会把
     * {@code periodDays} 冒充 {@code windowDays}、把内部目标冒充用户目标）。</p>
     */
    private Map<String, Object> persistedRequest(AgentGraphRequest request, String graphId,
                                                 String agentType, int periodDays) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("graphId", graphId);
        summary.put("agentType", agentType);
        if (request.roleEntrance()) {
            summary.put("analysisType", request.analysisType());
            summary.put("periodDays", periodDays);
            summary.put("focus", redactBounded(request.input()));
            return Map.copyOf(summary);
        }
        summary.put("subject", request.subject() == null ? 1 : request.subject());
        // windowDays 是历史键名；periodDays 是规范化之后的值，这里保持旧读者的读法。
        summary.put("windowDays", periodDays);
        summary.put("goal", redactBounded(request.input()));
        summary.put(INTERNAL_GOAL_KEY, STUDENT_GOAL);
        summary.put("topK", request.topK() == null ? DEFAULT_TOP_K : request.topK());
        return Map.copyOf(summary);
    }

    private static String redactBounded(String value) {
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(value == null ? "" : value)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim(), MAX_INPUT_CODE_POINTS);
    }

    /**
     * 服务端请求文本的规范化（脱敏 → 压平空白 → 限长），与运行记录 {@code request_json} 同一条路径。
     *
     * <p><b>为什么公开</b>：Task 13 的批量导出必须在自己的行里写"服务端请求摘要"，而摘要的文本
     * 口径只能有一份；让导出复用这个入口，就不存在"批量模式用了另一版脱敏"的可能。</p>
     */
    public static String normalizeRequestText(String value) {
        return redactBounded(value);
    }

    private String runTitle(AgentGraphRequest request) {
        if (request.roleEntrance()) {
            try {
                return RoleAgentAnalysisType.valueOf(request.analysisType()).title();
            }
            catch (IllegalArgumentException ignored) {
                return "角色 Agent 分析";
            }
        }
        return subjectLabel(request.subject()) + "练习建议";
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

    /** 整条运行的预算：图同步预算被 44 秒浏览器安全上限封顶（finding 6）。 */
    private long executionBudgetMillis() {
        AiAgentProperties.Graph graph = properties.getGraph();
        long graphSync = graph == null ? 40_000L : graph.getSyncMaxExecutionMillis();
        return Math.min(MAX_BROWSER_SAFE_EXECUTION_MILLIS, Math.max(1L, graphSync));
    }

    /**
     * 异步档位的整条运行预算：{@code ai.agent.graph.async-max-execution-millis}（设计 §12.1 的
     * 120 秒）。
     *
     * <p><strong>不</strong>套用同步档位的 44 秒浏览器安全上限：异步提交立即返回，浏览器不再等待，
     * 那个上限属于同步入口的等待窗口（§9.1 的两档预算）。同一份预算同时决定运行记录的
     * {@code expires_at}（{@code AiAgentRunService.start} 再留 60 秒宽限），因此 stale 恢复的判据
     * 与图自己的 deadline 来自同一个数。</p>
     */
    private long asyncExecutionBudgetMillis() {
        AiAgentProperties.Graph graph = properties.getGraph();
        long graphAsync = graph == null ? 120_000L : graph.getAsyncMaxExecutionMillis();
        return Math.max(1L, graphAsync);
    }

    /**
     * 异步行的 stale 宽限 = <strong>最坏排队等待</strong> + {@link AiAgentRunService#DEFAULT_STALE_GRACE_MILLIS}。
     *
     * <p>排队等待的界：每个 worker 身前最多排着 {@code ceil(queueCapacity / workers)} 个任务，
     * 每个最多跑满一整份预算，因此最坏等待 = {@code ceil(queue / workers) × budget}
     * （缺省 {@code ceil(8/4) × 120s = 240s}）。不预留它的话，
     * {@code recoverStale} 会在一条还在排队的运行身上先把它标成 {@code FAILED}——页面看到假失败，
     * worker 之后才拿到这条任务（现在会由 {@link #isStillRunning} 预检发现并跳过）。</p>
     */
    private long asyncStaleGraceMillis(long budgetMillis) {
        AiAgentProperties.Graph graph = properties.getGraph();
        AiAgentProperties.Graph.Executor executor = graph == null ? null : graph.getExecutor();
        int workers = executor == null ? 1 : Math.max(1, executor.getWorkers());
        int queue = executor == null ? 0 : Math.max(0, executor.getQueueCapacity());
        long worstCaseQueueWait = ((queue + workers - 1L) / workers) * budgetMillis;
        return worstCaseQueueWait + AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS;
    }

    /**
     * 纯算术：由 {@code now} 与预算算出本次运行的 deadline（溢出时饱和到 {@link Long#MAX_VALUE}）。
     *
     * <p><b>为什么写成 {@code nowNanos > Long.MAX_VALUE - budgetNanos}</b>：{@link System#nanoTime()}
     * <em>合法地</em>可以是负数（它只有"差值"有意义，部分平台就是负的）。对负的 {@code nowNanos}，
     * {@code Long.MAX_VALUE - nowNanos} 会溢出成负数，于是
     * "{@code Long.MAX_VALUE - nowNanos < budgetNanos}" 恒真、deadline 被静默降级成
     * {@code Long.MAX_VALUE}——整条运行的超时保护就此关闭。把减数挪到右边没有这个溢出窗口。</p>
     *
     * <p>公开为纯函数是为了让测试直接锁定这两个边界（负 {@code nowNanos} 不会关掉超时；
     * 真正接近 {@code Long.MAX_VALUE} 时仍然饱和）。</p>
     */
    public static long deadlineFor(long nowNanos, long budgetMillis) {
        long budgetNanos = Duration.ofMillis(Math.max(1L, budgetMillis)).toNanos();
        return nowNanos > Long.MAX_VALUE - budgetNanos ? Long.MAX_VALUE : nowNanos + budgetNanos;
    }

    /**
     * 纯算术：图运行前的剩余预算。
     *
     * <p><b>零/负剩余 = 拒绝启动图</b>（不是"无 deadline"）：与 Task 8 的 1 秒最小可用额度同一条
     * 纪律——宁可给出明确的 {@code TIMEOUT}，也绝不让图在无预算的情况下开跑。饱和到
     * {@link Long#MAX_VALUE} 的 deadline 表示"不可达"，此时返回一个足够大的有限值，
     * 由 {@code AgentGraphRunContext} 的最小可用额度与墙钟共同兜底。</p>
     *
     * @throws BusinessException 剩余预算 {@code <= 0}（受控 504，绝不放行）
     */
    public static Duration remainingFor(long nowNanos, long deadlineNanos) {
        if (deadlineNanos == Long.MAX_VALUE) {
            return Duration.ofDays(1);
        }
        long remaining = deadlineNanos - nowNanos;
        if (remaining <= 0) {
            throw new BusinessException(504, "TIMEOUT: " + MESSAGE_TIMEOUT);
        }
        return Duration.ofNanos(remaining);
    }

    private static long deadlineNanos(long budgetMillis) {
        return deadlineFor(System.nanoTime(), budgetMillis);
    }

    private static void checkDeadline(long deadlineNanos) {
        if (deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= deadlineNanos) {
            throw new BusinessException(504, "TIMEOUT: " + MESSAGE_TIMEOUT);
        }
    }

    /** 图运行前的剩余预算；零/负剩余直接拒绝（见 {@link #remainingFor}）。 */
    private static Duration requireRemaining(long deadlineNanos) {
        return remainingFor(System.nanoTime(), deadlineNanos);
    }

    // ------------------------------------------------------------------
    // server facts (事实门禁与兼容 DTO 的共同输入)
    // ------------------------------------------------------------------

    /**
     * 一次运行的服务端事实：事实集 + 知识证据 + 来源 + 学生侧工具结果 + 是否部分失败。
     */
    private record ServerFacts(RoleAgentFactBundle bundle,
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

    /** 学生侧兼容投影需要的事实工具结果（只在学生入口非空）。 */
    private record StudentToolFacts(StudentProfileTool.Result profile,
                                    MockExamStatsTool.Stats stats,
                                    WrongBookTool.Result wrongBook,
                                    DrivingKnowledgeTool.Result knowledge) {
    }

    /**
     * 学生侧事实（finding 2）：{@code MOCK_EXAM_STATS} 是唯一"必需"的事实工具；
     * 档案/错题本/题库三个可选工具失败时只降级（partial caveat + 响应 degraded），
     * 绝不把整条运行打成 502——这正是退役前 executor 的逐工具失败语义，也是裁定 P46
     * 要求的"缺证据就诚实降级"。
     */
    private ServerFacts readStudentFacts(SecurityUser user, AgentGraphRequest request,
                                        long deadlineNanos) {
        if (user == null || !Roles.STUDENT.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(403, "仅学生可以使用驾考 Agent");
        }
        int subject = studentSubject(request);
        int periodDays = request.periodDays() == null ? DEFAULT_PERIOD_DAYS : request.periodDays();
        int topK = request.topK() == null ? DEFAULT_TOP_K : request.topK();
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

        // 检索词由服务端从已确认的薄弱项派生，绝不采用客户端可控字段。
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
        // 两条事实行共享同一个 stableId（本人 id）与同一组数字，只有显示名不同：
        // “本人”让不带姓名的报告绑定，服务端显示名让"报告里写学员姓名"绑定。
        // 同一个 displayName 只对应一个身份，因此不会触发 Task 10 的 fail-closed 歧义判定。
        List<RoleAgentFactRows.TheoryPracticeRow> theoryRows = new ArrayList<>();
        theoryRows.add(studentTheoryRow(user, subject, stats, wrongBook,
                STUDENT_FACT_DISPLAY_NAME, now));
        String learnerName = learnerFactDisplayName(profile == null ? "" : profile.displayName());
        if (!learnerName.isEmpty() && !learnerName.equalsIgnoreCase(STUDENT_FACT_DISPLAY_NAME)) {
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
                // 服务端知识通道：唯一的写入点（注册表只搬运，工具工厂只读）。
                new GraphToolCallbackFactory.KnowledgeInputs(subject, serverQuery),
                partial);
    }

    /**
     * 学生侧聚合事实：把<strong>服务端工具自己给出的</strong>错题统计变成"可核验的数字"。
     *
     * <p><b>2026-09-19（学员角色真实运行 run 268）</b>：交付物写「每日练习题量为24题，
     * 共25题中完成24题；题型分布为单选题14题、判断题8题、多选题2题」——这些数字
     * <em>全部来自 {@link WrongBookTool.Result}</em>（{@code questionCount=24}、
     * {@code totalWrongTimes=25}、{@code typeCounts={单选14,判断8,多选2}}），
     * 却被判成"数字不在服务端事实中"而降级。</p>
     *
     * <p>根因：事实行 {@link RoleAgentFactRows.TheoryPracticeRow#wrongQuestionCount()} 装的是
     * {@code totalWrongTimes()}（=25），而 {@code questionCount} 与题型分布<strong>只以工具文本的形式
     * 经过模型</strong>，从未进入事实集。于是"服务端告诉模型的数字，模型引用时反而不算事实"——
     * 这正是之前给 {@code coach_count} / {@code stale_enrollment_total} 修过的同一类缺陷。</p>
     */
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
        // 章节分布同理（run 272 在题型被放行后改为引用章节分布：安全法19 / 记分3 / 交通信号1 / 高速公路1）。
        for (Map.Entry<String, Integer> chapter : wrongBook.chapterCounts().entrySet()) {
            if (chapter.getKey() == null || chapter.getKey().isBlank() || chapter.getValue() == null) {
                continue;
            }
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "wrong_book_chapter_count", chapter.getKey(), chapter.getValue(), now));
        }
        return List.copyOf(aggregates);
    }

    /** 学生理论事实行：显示名由调用方给出，stableId 永远是本人 id。 */
    private static RoleAgentFactRows.TheoryPracticeRow studentTheoryRow(
            SecurityUser user, int subject, MockExamStatsTool.Stats stats,
            WrongBookTool.Result wrongBook, String displayName, LocalDateTime now) {
        return new RoleAgentFactRows.TheoryPracticeRow(
                user.getId(), displayName, subject,
                stats.examCount(), BigDecimal.valueOf(stats.averageScore()), stats.latestScore(),
                BigDecimal.valueOf(stats.passRate()),
                wrongBook == null ? 0 : wrongBook.totalWrongTimes(),
                // 2026-09-19（线上 run 285）：错题本统计必须落在**该学员自己的事实行**上。
                // 只放进 wrong_book_* 聚合行时，写出"学员康诺波共积累错题24题"的句子会被绑定到
                // 这个 displayName，而这一行里没有 24——服务端工具自己给出的数字反而被判"不在事实中"。
                wrongBook == null ? 0 : wrongBook.questionCount(),
                wrongBookBreakdownCounts(wrongBook),
                null, now);
    }

    /**
     * 错题本的题型/章节分布计数（题型在前、章节在后），合并成一个不可变列表。
     *
     * <p>两个 map 的计数都是"该分类下的错题<strong>题数</strong>"，与 {@code questionCount} 同一口径
     * （{@code WrongBookTool} 按题目分组），因此它们与题数一样是可核验事实，而不是派生估算。</p>
     */
    private static List<Integer> wrongBookBreakdownCounts(WrongBookTool.Result wrongBook) {
        if (wrongBook == null) {
            return List.of();
        }
        List<Integer> counts = new ArrayList<>();
        counts.addAll(wrongBook.typeCounts().values());
        counts.addAll(wrongBook.chapterCounts().values());
        return counts.stream().filter(Objects::nonNull).toList();
    }

    /**
     * 学生事实行的服务端显示名：档案读到的昵称/登录名，先脱敏再限长，并按图链路既有惯例补
     * "学员"前缀（前缀让 {@code RoleAgentNarrativeVerifier} 的"事实外人名"形状抽取生效，
     * 于是报告里写<em>别的</em>学员会被拒绝）。
     *
     * <p>不可用（空白，或被敏感数据策略整体替换成 {@value #REDACTION_MARKER}）时返回空串：
     * 那样只保留 {@value #STUDENT_FACT_DISPLAY_NAME} 一行，行为与 Task 11 之前一致。</p>
     */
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
                return bound(redacted, MAX_FACT_DISPLAY_NAME_CODE_POINTS);
            }
        }
        return bound(LEARNER_FACT_PREFIX + redacted, MAX_FACT_DISPLAY_NAME_CODE_POINTS);
    }

    /**
     * 角色侧事实（finding 8）：委托 {@link RoleAgentFactCollector}——跨角色隔离的证明因此打在
     * <strong>生产协作者</strong>上，而不是测试自己重写的一份循环上。
     *
     * <p>{@code analysis} 由调用方（{@code run}）求值一次后传入（review fix round 2，Minor 1），
     * 这里不再二次查目录。</p>
     */
    private ServerFacts readRoleFacts(AgentScope scope, RoleAgentAnalysisType analysis,
                                      AgentGraphRequest request, long deadlineNanos,
                                      LocalDateTime factCutoffAt) {
        int periodDays = request.periodDays() == null ? DEFAULT_PERIOD_DAYS : request.periodDays();
        checkDeadline(deadlineNanos);
        // 截止点随上下文一起进工具：这批事实就是事实门禁唯一认可的那份"服务端事实"，而模型
        // 运行中途从工具读到的 AI 运行计数必须与它逐字一致（见 Prepared#factCutoffAt）。
        RoleAgentFactCollector.RoleFacts collected =
                factCollector.collect(scope, analysis, periodDays, factCutoffAt);
        checkDeadline(deadlineNanos);
        return new ServerFacts(collected.bundle(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(), null, GraphToolCallbackFactory.KnowledgeInputs.NONE, collected.partial());
    }

    private DrivingAgentToolContext toolContext(SecurityUser user, int subject, int periodDays,
                                                String goal, int topK) {
        return new DrivingAgentToolContext(user,
                new DrivingAgentRequest(subject, periodDays, goal, topK), Map.of());
    }

    /** 可选事实工具：失败或返回 null 都只表示"这项事实不可用"（finding 2）。 */
    private Object optionalDrivingTool(String name, DrivingAgentToolContext context) {
        try {
            return drivingTools.require(name).execute(context);
        }
        catch (RuntimeException failure) {
            return null;
        }
    }

    /** 必需事实工具：失败即受控 TOOL_FAILURE（只有 {@code MOCK_EXAM_STATS} 走这里）。 */
    private Object requiredDrivingTool(String name, DrivingAgentToolContext context) {
        Object result;
        try {
            result = drivingTools.require(name).execute(context);
        }
        catch (BusinessException failure) {
            throw failure;
        }
        catch (RuntimeException failure) {
            throw new BusinessException(502, "TOOL_FAILURE: " + MESSAGE_TOOL_FAILURE);
        }
        if (result == null) {
            throw new BusinessException(502, "TOOL_FAILURE: 模拟考试事实不可用，无法生成建议");
        }
        return result;
    }

    private static String knowledgeQuery(String fallback, MockExamStatsTool.Stats stats,
                                         WrongBookTool.Result wrongBook) {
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

    private static int studentSubject(AgentGraphRequest request) {
        Integer subject = request.subject() == null ? 1 : request.subject();
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return subject;
    }

    // ------------------------------------------------------------------
    // compatibility projection
    // ------------------------------------------------------------------

    private DrivingAgentResponse studentResponse(long runId, AgentGraphRequest request,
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
                // 兼容字段 replanningRounds 承载图的 Supervisor 轮次（turns()），
                // 绝不使用 llmCallCount——那个数包含每次真实模型调用（§6.5）。
                traced.result().orchestration().turns(),
                knowledge == null ? "NOT_EXECUTED" : knowledge.status());
        // 编排摘要挂在同一个响应上（设计 §8.3）：它已经在手里（traced.result().orchestration()），
        // 因此同步响应不需要为了这个字段再查一次运行记录。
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

    /**
     * 运行记录里的工具轨迹：只从 recorder 的 {@code tool} 事件派生，绝不重新执行工具。
     * 状态字面量与历史记录保持一致（{@code SUCCEEDED}/{@code FAILED}）。
     */
    private static List<AiAgentToolTrace> traceOf(AgentTrajectoryRecorder recorder) {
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

    /**
     * 把一次"部分事实"的运行标成显式 {@code PARTIAL}。
     *
     * <p>守卫（review fix round 2，Minor 2）：{@code response} 为空是调用方缺陷，按受控
     * {@code TOOL_FAILURE} 收场而不是 NPE；{@code dataCaveats} 里的 {@code null} 元素被过滤掉，
     * 绝不写进用户可见的告警列表（{@code RoleAgentFactBundle} 的 caveat 归一化保留 {@code null}，
     * 因此这条路径是可达的）。</p>
     */
    private static RoleAgentAnalysisResponse markPartial(RoleAgentAnalysisResponse response) {
        if (response == null) {
            throw new BusinessException(502, "TOOL_FAILURE: " + MESSAGE_TOOL_FAILURE);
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
        return new RoleAgentAnalysisResponse(
                response.runId(), response.agentType(), response.analysisType(), "PARTIAL", true,
                response.scopeLabel(), response.generatedAt(), response.summary(), response.priorities(),
                response.recommendations(), response.actions(), List.copyOf(caveats), response.sources(),
                response.steps(), response.situation(), response.facts(), response.coverage(),
                response.warnings(), response.delivery(), response.orchestration(), response.dashboard());
    }

    // ------------------------------------------------------------------
    // run-record failure contract (findings 3 + 4)
    // ------------------------------------------------------------------

    /**
     * 一次受控失败：<strong>稳定域代码 + 固定文案</strong>。
     *
     * <p>绝不把异常 message 落库：{@code ScopeUnavailableException extends BusinessException}
     * 且带内部前缀，tool/provider 异常也可能把 SQL、JWT、手机号或凭据嵌在 message 里。
     * 这里只按<em>类型</em>映射到闭集代码与一句服务端文案。</p>
     */
    private record RunFailure(String code, String message) {
    }

    private static RunFailure classifyFailure(RuntimeException failure) {
        if (failure instanceof ScopeUnavailableException) {
            return new RunFailure(CODE_SCOPE_UNAVAILABLE, MESSAGE_SCOPE_UNAVAILABLE);
        }
        if (failure instanceof DeadlineExceededException) {
            return new RunFailure(CODE_TIMEOUT, MESSAGE_TIMEOUT);
        }
        if (failure instanceof BusinessException business) {
            int code = business.getCode();
            if (code == 504) {
                return new RunFailure(CODE_TIMEOUT, MESSAGE_TIMEOUT);
            }
            if (code == 502) {
                return new RunFailure(CODE_TOOL_FAILURE, MESSAGE_TOOL_FAILURE);
            }
            return new RunFailure(CODE_INVALID_REQUEST, MESSAGE_INVALID_REQUEST);
        }
        return new RunFailure(CODE_AGENT_FAILURE, MESSAGE_AGENT_FAILURE);
    }

    // ------------------------------------------------------------------
    // small helpers
    // ------------------------------------------------------------------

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
        return bound(summary.toString(), MAX_TRAJECTORY_SUMMARY_CODE_POINTS);
    }

    /** 短摘要投影：按<strong>码点</strong>限长（不是 UTF-16 char 数），避免截断代理对。 */
    private static String summarize(String text) {
        String value = text == null ? "" : text.replaceAll("[\\r\\n\\t]+", " ").trim();
        return bound(value, MAX_ADVICE_PROJECTION_CODE_POINTS);
    }

    private static String subjectLabel(Integer subject) {
        return Integer.valueOf(4).equals(subject) ? "科目四" : "科目一";
    }

    private static String bound(String value, int maxCodePoints) {
        String text = value == null ? "" : value;
        return text.codePointCount(0, text.length()) <= maxCodePoints
                ? text
                : text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }

    private static TracedChatModel requireTracedChatModel(ChatModel chatModel) {
        if (chatModel instanceof TracedChatModel traced) {
            return traced;
        }
        throw new IllegalStateException("图链路必须使用唯一的 TracedChatModel 入口，实际解析到: "
                + (chatModel == null ? "null" : chatModel.getClass().getName()));
    }
}
