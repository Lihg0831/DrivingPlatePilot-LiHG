package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * M5 的<strong>真实 DashScope 验收</strong>（设计 §16.2 的六条断言）。
 *
 * <h3>双重开关，默认离线</h3>
 * <p>本类带两个 JUnit 5 <em>可重复</em>条件：{@code RUN_REAL_DASHSCOPE_TESTS=true}
 * <strong>且</strong> {@code DASHSCOPE_API_KEY} 非空。两者缺一，整个类在 JUnit 的条件求值阶段
 * 就被跳过——Spring 上下文根本不会建立（条件的求值早于 {@code BeforeAllCallback}），
 * 因此默认 {@code mvn test} 既不起这个（较重的）上下文，也不可能产生任何 DashScope 流量。
 * 运行命令见 {@code docs/agent-supervisor-graph-readme.md} 的"真实 DashScope 验收"一节。</p>
 *
 * <h3>六条断言</h3>
 * <ol>
 *   <li>{@link #theGraphChainResolvesToExactlyOneTracedQwenPlusEntryPoint()}：图链路注入点唯一解析到
 *       {@link TracedChatModel}，容器同时保留自动配置的原生 {@code DashScopeChatModel}
 *       （断言的是"唯一入口 + 原生模型仍在"，<strong>不是</strong> bean 总数）；</li>
 *   <li>同上：真实模型名是 {@code qwen-plus}（bean、wrapper、pinned options 三处一致）；</li>
 *   <li>{@link #aRealCallThroughTheWiredEntryPointExposesProviderPromptCompletionAndTotalTokens()}：
 *       provider usage 能取到 prompt/completion/total 三类 token；</li>
 *   <li>{@link #thePlaceholderGraphCoversTheWholeToolBearingTrajectoryWithTheRealModel()}：
 *       {@code placeholder_graph} 的轨迹覆盖
 *       {@code route -> model -> tool -> model -> ... -> FINISH -> finalize}；</li>
 *   <li>{@link #eachOfTheFourRolesGetsOneRealScopeSmokeRunOnItsProductionGraph()}：学生、教练、驾校、
 *       管理员各有一次真实 Scope 冒烟；</li>
 *   <li>{@link #theDeliveryComesFromTheLockedAuthorAndTheFactFieldsStayServerOwned()}：
 *       {@code delivery} 安全（服务端脱敏、原样、不拼 HTML、不回显凭据），事实字段由服务端提供。</li>
 * </ol>
 *
 * <h3>哪些是真的，哪些是替身（诚实边界）</h3>
 * <p><strong>真的</strong>：真实 Spring 上下文（含 DashScope 自动配置）、真实
 * {@link TracedChatModel}（pinned {@code qwen-plus}）、真实 {@code qwen-plus} provider 调用、
 * 真实生产图 YAML/角色卡、真实四门工具链（{@link GraphToolCallbackFactory}）、真实身份 Scope
 * 解析（{@link StudentAgentScopeResolver} / {@code AgentScopeResolver}）、真实轨迹记录。
 * <strong>替身</strong>：只有数据层（MySQL/RAG 的 mapper 与两个既有服务）被 {@code @MockBean}
 * 替换成"空记录"读法——本次验收不引入数据库依赖，也不写任何运行记录行（直接走
 * {@link AgentGraphRegistry#runTraced}，不经过 {@code AiAgentRunService}）。替身不影响本类断言的
 * 任何一条不变量：模型、图、工具门、Scope、轨迹都是生产实现。</p>
 *
 * <h3>不写真实凭据</h3>
 * <p>本类只通过环境变量读取 key，绝不把它写进任何文件、轨迹或断言消息；断言只检查交付物里
 * <strong>不</strong>出现凭据形状（{@code sk-} 前缀或环境里的 key 原文）。</p>
 */
@EnabledIfEnvironmentVariable(named = RealDashScopeGraphAcceptanceTest.RUN_SWITCH, matches = "true",
        disabledReason = "真实 DashScope 验收默认离线；需要 RUN_REAL_DASHSCOPE_TESTS=true")
@EnabledIfEnvironmentVariable(named = RealDashScopeGraphAcceptanceTest.API_KEY_ENV, matches = ".+",
        disabledReason = "真实 DashScope 验收需要 DASHSCOPE_API_KEY")
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789"
        }
)
class RealDashScopeGraphAcceptanceTest {

    /** 真实验收的总开关（设计 §16.2："真实验收命令单独运行，并通过环境变量保护"）。 */
    static final String RUN_SWITCH = "RUN_REAL_DASHSCOPE_TESTS";

    /** 真实凭据来源；只读环境变量，绝不落盘。 */
    static final String API_KEY_ENV = "DASHSCOPE_API_KEY";

    private static final String TEST_YAML = "agent-graphs-test.yml";
    private static final String PLACEHOLDER_GRAPH = "placeholder_graph";
    private static final String PLACEHOLDER_AUTHOR = "placeholder_author";

    /** 占位图真正执行的只读事实工具（与 {@code agent-graphs-test.yml} 的声明一致）。 */
    private static final String PLACEHOLDER_TOOL = MockExamStatsTool.NAME;

    private static final String FINISH = "FINISH";
    private static final String COMPLETED = AgentGraphResult.STATUS_COMPLETED;
    private static final String DEGRADED = AgentGraphResult.STATUS_DEGRADED;

    /** 轨迹事件类型的封闭集合（§11.2 + 阶段 2A EXPERT_ROUND_LIMIT + 阶段 3 span）；出现集合外的类型就是契约破坏。 */
    private static final Set<String> EVENT_VOCABULARY = Set.of(
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.TOOL,
            AgentTrajectoryEvent.GUARDRAIL,
            AgentTrajectoryEvent.FINALIZE,
            AgentTrajectoryEvent.SPAN,
            AgentGraphGuardrail.EXPERT_ROUND_LIMIT);

    /** 学生本人的服务端身份（与既有图测试同一形状：id + 角色码 + enabled）。 */
    private static final long STUDENT_ID = 42L;

    /** 教练/驾校/管理员的服务端身份：教练与驾校同属 schoolId 7。 */
    private static final long COACH_USER_ID = 1001L;
    private static final long SCHOOL_USER_ID = 1002L;
    private static final long ADMIN_USER_ID = 1003L;
    private static final long SCHOOL_ID = 7L;
    private static final long COACH_ID = 11L;

    /**
     * 占位图输入的<strong>引导</strong>（不是替身）：真实模型在真实工具 schema 面前自行决定是否调用。
     * 这一步只把"先调用 MOCK_EXAM_STATS"写成明确指令，工具调用本身仍然由模型发起、由四道门执行。
     */
    private static final String PLACEHOLDER_INPUT = """
            编排验收任务：第一步必须调用 MOCK_EXAM_STATS 工具（参数为空对象 {}）读取模拟考试统计，
            即使没有任何记录也必须先调用一次；第二步只回显固定的占位文本，不得写出任何真实数字、
            姓名或业务结论。""";

    /** 真实模型对"是否调用工具"有自己的判断，因此最多重跑占位图两次再看 tool 往返。 */
    private static final int PLACEHOLDER_ATTEMPTS = 2;

    /** 单张图的真实运行预算：真实 provider + 多轮 ReAct，取异步档位量级的 120 秒。 */
    private static final Duration REAL_RUN_DEADLINE = Duration.ofSeconds(120);

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private AgentGraphRegistry productionRegistry;

    @Autowired
    private DrivingAgentToolRegistry drivingAgentTools;

    @Autowired
    private RoleAgentToolRegistry roleAgentTools;

    @Autowired
    private GraphToolCallbackFactory graphToolCallbackFactory;

    @Autowired
    private AiAgentProperties properties;

    @Autowired
    private StudentAgentScopeResolver studentScopeResolver;

    /** 角色图的生产 Scope 解析器；与 {@code AgentGraphRegistry.roleScopeFor} 内部用的是同一个 Bean。 */
    @Autowired
    private AgentScopeResolver agentScopeResolver;

    // ------------------------------------------------------------------
    // 数据层替身：真实 Context 里唯一的非生产协作者
    // ------------------------------------------------------------------

    /**
     * 本机唯一被替换的外部依赖：MySQL。{@code @SpringBootTest} 会建立完整上下文，
     * 因此数据源必须换成替身，否则启动期的既有初始化器会尝试连库（Task 1 的全上下文核验同款做法）。
     */
    @MockBean
    private DataSource dataSource;

    @MockBean
    private RoleAgentFactMapper roleAgentFactMapper;

    @MockBean
    private BizMockExamMapper bizMockExamMapper;

    @MockBean
    private BizWrongBookMapper bizWrongBookMapper;

    @MockBean
    private QuestionQueryService questionQueryService;

    @MockBean
    private RagSearchService ragSearchService;

    @MockBean
    private AiRoleContextService aiRoleContextService;

    @MockBean
    private SysCoachMapper sysCoachMapper;

    @MockBean
    private SysSchoolMapper sysSchoolMapper;

    /**
     * 只读数据层的"空记录"读法：每个 mapper/service 都走自己的"没有数据"分支，
     * 而不是被 Mockito 的 {@code null} 打成 NPE（真实模型随时可能提出工具调用，
     * 一条 NPE 会把整次冒烟变成假降级）。
     */
    @BeforeEach
    void stubTheReadOnlyDataLayerWithEmptyRecords() {
        when(bizMockExamMapper.selectList(any())).thenReturn(List.of());
        when(bizWrongBookMapper.selectList(any())).thenReturn(List.of());
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of());
        when(ragSearchService.search(any())).thenReturn(new RagSearchResponse("", 1, 3, List.of()));
        when(aiRoleContextService.resolveProfile(any())).thenReturn(
                new AiRoleContextService.RoleContext("STUDENT", false, "", false, "本人"));
        // RoleAgentFactMapper 的每个方法都返回 List，Mockito 的默认答案已经是空列表；
        // 这里显式写一条最强的那个，作为"空记录"契约的锚点。
        when(roleAgentFactMapper.selectCoachStudentRisk(any(), any(), any())).thenReturn(List.of());

        SysCoach coach = new SysCoach();
        coach.setId(COACH_ID);
        coach.setUserId(COACH_USER_ID);
        coach.setSchoolId(SCHOOL_ID);
        when(sysCoachMapper.selectOne(any())).thenReturn(coach);

        SysSchool school = new SysSchool();
        school.setId(SCHOOL_ID);
        school.setUserId(SCHOOL_USER_ID);
        school.setStatus(1);
        when(sysSchoolMapper.selectById(any())).thenReturn(school);
    }

    // ------------------------------------------------------------------
    // 断言 1 + 2：唯一入口与 qwen-plus
    // ------------------------------------------------------------------

    @Test
    void theGraphChainResolvesToExactlyOneTracedQwenPlusEntryPoint() {
        ChatModel graphChain = applicationContext.getBean(ChatModel.class);

        assertThat(graphChain)
                .as("图链路注入点必须解析到唯一的 TracedChatModel 入口")
                .isInstanceOf(TracedChatModel.class);
        assertThat(graphChainBeanName())
                .as("唯一入口的 bean 名就是 AgentGraphModelConfiguration 声明的那个")
                .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN);
        assertThat(applicationContext.getBean(
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL_NAME_BEAN, String.class))
                .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL)
                .isEqualTo("qwen-plus");

        TracedChatModel traced = (TracedChatModel) graphChain;
        assertThat(traced.getModelName())
                .as("wrapper 固定的模型名")
                .isEqualTo("qwen-plus");
        assertThat(traced.getDefaultOptions().getModel())
                .as("wrapper 的默认 options 也被 pin 成 qwen-plus")
                .isEqualTo("qwen-plus");

        // "容器保留自动配置的原生模型"：它必须仍然在容器里，而且正是 wrapper 包住的那一个 delegate。
        assertThat(applicationContext.containsBean("dashScopeChatModel"))
                .as("原生自动配置的 DashScopeChatModel 不得被图链路装配删掉")
                .isTrue();
        assertThat(traced.getDelegate())
                .isSameAs(applicationContext.getBean("dashScopeChatModel"));
        assertThat(traced.getDelegate().getClass().getName())
                .as("delegate 必须是自动配置的原生 DashScope 模型，而不是另一个替身")
                .isEqualTo("com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel");

        // 唯一性口径是"TracedChatModel 形状的候选恰有一个"，不是 bean 总数。
        List<String> tracedCandidates = new ArrayList<>();
        for (Map.Entry<String, ChatModel> entry
                : applicationContext.getBeansOfType(ChatModel.class).entrySet()) {
            if (entry.getValue() instanceof TracedChatModel) {
                tracedCandidates.add(entry.getKey());
            }
        }
        assertThat(tracedCandidates)
                .as("图链路入口必须唯一，绝不能有两个 TracedChatModel 互相竞争")
                .containsExactly(AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN);

        // 生产注册表确实建在这个入口上（唯一入口不是装饰）。
        assertThat(productionRegistry.ids()).containsExactlyInAnyOrder(
                "student_driving_graph", "coach_teaching_graph",
                "school_operation_graph", "admin_governance_graph");
        assertThat(productionRegistry.ids()).doesNotContain(PLACEHOLDER_GRAPH);
    }

    // ------------------------------------------------------------------
    // 断言 3：provider usage 三类 token
    // ------------------------------------------------------------------

    @Test
    void aRealCallThroughTheWiredEntryPointExposesProviderPromptCompletionAndTotalTokens() {
        TracedChatModel traced = (TracedChatModel) applicationContext.getBean(ChatModel.class);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("acceptance", "STUDENT");
        AgentModelCallScope scope = new AgentModelCallScope("acceptance", "STUDENT",
                "student_acceptance", AgentTrajectoryEvent.MODEL, recorder);

        ChatResponse response = traced.call(new Prompt("只回复两个字：收到"), scope);

        assertThat(response).as("真实 provider 必须返回一个响应").isNotNull();
        assertThat(response.getMetadata()).isNotNull();
        Usage usage = response.getMetadata().getUsage();
        assertThat(usage).as("provider usage 必须存在（真实 HTTP 响应，不是估算）").isNotNull();
        assertThat(usage.getPromptTokens()).as("prompt tokens").isNotNull().isPositive();
        assertThat(usage.getCompletionTokens()).as("completion tokens").isNotNull().isPositive();
        assertThat(usage.getTotalTokens()).as("total tokens").isNotNull();
        assertThat(usage.getTotalTokens())
                .as("provider 的 total 必须等于 prompt + completion")
                .isEqualTo(usage.getPromptTokens() + usage.getCompletionTokens());

        AgentTrajectoryEvent recorded = recorder.last(AgentTrajectoryEvent.MODEL);
        assertThat(recorded).as("唯一模型入口必须把这次真实调用记进轨迹").isNotNull();
        assertThat(recorded.model()).isEqualTo("qwen-plus");
        assertThat(recorded.usageSource())
                .as("真实 provider 给了 usage，轨迹就必须标 provider，而不是 estimate")
                .isEqualTo(AgentTrajectoryEvent.USAGE_PROVIDER);
        assertThat(recorded.promptTokens()).isPositive();
        assertThat(recorded.completionTokens()).isPositive();
        assertThat(recorded.totalTokens())
                .isEqualTo(recorded.promptTokens() + recorded.completionTokens());
    }

    // ------------------------------------------------------------------
    // 断言 4：placeholder_graph 的完整轨迹
    // ------------------------------------------------------------------

    @Test
    void thePlaceholderGraphCoversTheWholeToolBearingTrajectoryWithTheRealModel() {
        AgentGraphRegistry placeholder = placeholderRegistry();
        assertThat(placeholder.ids())
                .as("占位图只注册在测试 YAML 里，生产注册表不含它（上面已断言）")
                .containsExactly(PLACEHOLDER_GRAPH);

        List<AgentTrajectoryEvent> events = null;
        List<String> observedShapes = new ArrayList<>();
        for (int attempt = 1; attempt <= PLACEHOLDER_ATTEMPTS; attempt++) {
            AgentGraphRegistry.TracedRun traced = placeholder.runTraced(
                    AgentGraphRequest.forStudent("STUDY_PLAN", PLACEHOLDER_INPUT, null, 1, 3)
                            .withGraphId(PLACEHOLDER_GRAPH),
                    studentUser(STUDENT_ID), REAL_RUN_DEADLINE,
                    new GraphToolCallbackFactory.KnowledgeInputs(1, "科目一 模拟考试统计"),
                    0L, "real-acceptance");
            events = traced.result().trajectory();
            observedShapes.add(shape(events));
            if (events.stream().anyMatch(event -> AgentTrajectoryEvent.TOOL.equals(event.event()))) {
                break;
            }
        }
        assertThat(events).as("真实模型必须让占位图产生轨迹").isNotNull().isNotEmpty();
        assertThat(events.size())
                .as("真实运行至少要留下 route 与 finalize 两条事件（观测到的序列：%s）", observedShapes)
                .isGreaterThanOrEqualTo(2);

        // 形状：事件类型封闭、seq 连续、首尾固定。
        for (AgentTrajectoryEvent event : events) {
            assertThat(EVENT_VOCABULARY)
                    .as("观测到的序列：%s", observedShapes)
                    .contains(event.event());
        }
        assertThat(events).extracting(AgentTrajectoryEvent::seq)
                .as("seq 必须从 0 开始连续无缺口")
                .containsExactlyElementsOf(sequenceOf(events.size()));
        assertThat(events.get(0).event())
                .as("轨迹必须以 supervisor 的 route 开头")
                .isEqualTo(AgentTrajectoryEvent.ROUTE);
        assertThat(events.get(events.size() - 1).event())
                .as("轨迹必须以 finalize 收尾")
                .isEqualTo(AgentTrajectoryEvent.FINALIZE);
        assertThat(events.stream().filter(event -> AgentTrajectoryEvent.MODEL.equals(event.event())))
                .as("route -> model -> ... 的 model 步必须由真实模型产生（序列：%s）", observedShapes)
                .isNotEmpty();

        // 尾巴：... -> FINISH(route) -> finalize，且 FINISH 是 route 的决策文本而不是事件类型。
        AgentTrajectoryEvent lastRoute = events.get(events.size() - 2);
        assertThat(lastRoute.event())
                .as("finalize 之前必须是那条 FINISH 路由")
                .isEqualTo(AgentTrajectoryEvent.ROUTE);
        assertThat(lastRoute.decision()).isEqualTo(FINISH);

        // 真实 provider usage 也出现在图内的 route/model 事件上（断言 3 的图内形态）。
        assertThat(events)
                .filteredOn(event -> AgentTrajectoryEvent.ROUTE.equals(event.event())
                        || AgentTrajectoryEvent.MODEL.equals(event.event()))
                .anySatisfy(event -> {
                    assertThat(event.usageSource()).isEqualTo(AgentTrajectoryEvent.USAGE_PROVIDER);
                    assertThat(event.promptTokens()).isPositive();
                    assertThat(event.completionTokens()).isPositive();
                    assertThat(event.totalTokens())
                            .isEqualTo(event.promptTokens() + event.completionTokens());
                });

        // tool 往返：每个 tool 事件都被 model 事件夹住，工具就是占位卡声明的那一个只读工具，
        // 而且真的通过了四道门并执行成功（不是被某道门拒掉）。
        for (int index = 0; index < events.size(); index++) {
            AgentTrajectoryEvent event = events.get(index);
            if (!AgentTrajectoryEvent.TOOL.equals(event.event())) {
                continue;
            }
            assertThat(index).as("tool 事件不能是第一条").isGreaterThan(0);
            assertThat(events.get(index - 1).event())
                    .as("tool 之前必须是发起它那次 model 调用")
                    .isEqualTo(AgentTrajectoryEvent.MODEL);
            assertThat(index + 1)
                    .as("tool 之后必须还有一次 model 调用把工具结果读回 ReAct 循环")
                    .isLessThan(events.size());
            assertThat(events.get(index + 1).event())
                    .isEqualTo(AgentTrajectoryEvent.MODEL);
            assertThat(event.toolCalls()).hasSize(1);
            assertThat(event.toolCalls().get(0).name()).isEqualTo(PLACEHOLDER_TOOL);
            assertThat(event.toolCalls().get(0).ok())
                    .as("工具必须真的执行成功（四道门全过）")
                    .isTrue();
        }
        assertThat(events)
                .as("placeholder_graph 的 tool 步必须由真实模型真实发起（观测到的序列：%s）；"
                        + "若两次都没有出现，说明真实模型拒绝了这次工具调用，"
                        + "请检查占位卡片提示词或把该人工验收项单独复核", observedShapes)
                .anySatisfy(event -> assertThat(event.event()).isEqualTo(AgentTrajectoryEvent.TOOL));

        // 交付物来自 final author 的 output key（占位文本本身由真实模型写出）。
        List<AgentTrajectoryEvent> finalizes = events.stream()
                .filter(event -> AgentTrajectoryEvent.FINALIZE.equals(event.event()))
                .toList();
        assertThat(finalizes).as("一次运行只允许一条 finalize 事件").hasSize(1);
        assertThat(finalizes.get(0).agent()).isEqualTo(PLACEHOLDER_AUTHOR);
    }

    // ------------------------------------------------------------------
    // 断言 5：四个角色各一次真实 Scope 冒烟
    // ------------------------------------------------------------------

    @Test
    void eachOfTheFourRolesGetsOneRealScopeSmokeRunOnItsProductionGraph() {
        List<RoleCase> cases = roleCases();
        assertThat(cases).extracting(RoleCase::role)
                .as("四个角色一个都不能少")
                .containsExactly("STUDENT", "COACH", "SCHOOL", "ADMIN");

        for (RoleCase roleCase : cases) {
            AgentGraphRegistry.TracedRun traced = productionRegistry.runTraced(
                    roleCase.request(), roleCase.user(), REAL_RUN_DEADLINE, roleCase.knowledge(),
                    0L, "real-acceptance");
            assertScopeSmoke(roleCase, traced);
        }
    }

    // ------------------------------------------------------------------
    // 断言 6：delivery 安全 + 事实字段由服务端提供
    // ------------------------------------------------------------------

    @Test
    void theDeliveryComesFromTheLockedAuthorAndTheFactFieldsStayServerOwned() {
        RoleCase coach = roleCases().stream()
                .filter(roleCase -> "COACH".equals(roleCase.role()))
                .findFirst()
                .orElseThrow();
        AgentGraphRegistry.TracedRun traced = productionRegistry.runTraced(
                coach.request(), coach.user(), REAL_RUN_DEADLINE, coach.knowledge(),
                0L, "real-acceptance");
        AgentGraphResult run = traced.result();

        // 1) delivery 的唯一天然来源是 final author 的 output key（YAML 上锁定的那一张卡）。
        assertThat(run.orchestration().finalAuthor())
                .isEqualTo(productionRegistry.definition(coach.graphId())
                        .experts().stream()
                        .filter(AgentGraphDefinition.Expert::finalAuthor)
                        .findFirst().orElseThrow().name());
        assertThat(run.delivery()).as("真实作者的交付物不得为空").isNotBlank();
        if (DEGRADED.equals(run.status())) {
            assertThat(run.delivery())
                    .as("降级出口的交付物必须带显式标注，不得伪装成正常交付物")
                    .contains(AgentGraphResult.DEGRADE_LABEL);
        }
        assertThat(run.orchestration().degraded()).isEqualTo(run.degraded());

        // 2) 安全：服务端交付物是脱敏后的纯文本/Markdown——不拼 HTML、不回显凭据、不带凭据形状。
        assertThat(run.delivery())
                .as("服务端不生成 HTML，交付物里不得出现脚本注入面")
                .doesNotContain("<script", "javascript:", "onerror=");
        assertThat(run.delivery())
                .as("交付物里绝不能回显 DashScope 凭据")
                .doesNotContain("sk-");
        String environmentKey = System.getenv(API_KEY_ENV);
        if (environmentKey != null && !environmentKey.isBlank()) {
            assertThat(run.delivery())
                    .as("交付物里绝不能回显环境里的 key 原文")
                    .doesNotContain(environmentKey);
        }

        // 3) 事实字段由服务端提供：装配投影只从服务端基线取 facts/coverage/sources/steps，
        //    模型的叙事只能影响叙事字段，不能改写事实字段。
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, SCHOOL_ID, COACH_ID,
                "本人名下且同校的报名学员");
        RoleAgentAnalysisType analysisType = RoleAgentAnalysisType.STUDENT_RISK_REVIEW;

        // I1：基线与投影必须建立在**非空**的事实集上。全空 bundle 会让下面每一条"服务端字段归属"
        // 的断言退化成恒等式（空 == 空），一个把模型输出当事实字段的回归会照样通过。
        String sentinelName = "学员哨兵";
        LocalDateTime asOf = LocalDateTime.now();
        RoleAgentFactBundle serverFacts = new RoleAgentFactBundle(analysisType,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        9001L, sentinelName, 2, null, null, "SUBJECT2", 55, "PENDING", true, asOf)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        9001L, sentinelName, 1, 6, new BigDecimal("58.0"), 55,
                        new BigDecimal("50.0"), 5, asOf, asOf)),
                List.of(), List.of(), asOf);
        assertThat(serverFacts.isEmpty())
                .as("哨兵事实行必须真的非空，否则这一节的断言没有判别力")
                .isFalse();

        RoleAgentAnalysisResponse serverBaseline = new RoleAgentResultAssembler().assemble(
                0L, scope, analysisType, serverFacts, List.of());
        assertThat(serverBaseline.facts().studentRisks())
                .as("服务端基线必须带哨兵事实行")
                .isNotEmpty();
        assertThat(serverBaseline.coverage().studentRiskRows()).isEqualTo(1);
        assertThat(serverBaseline.coverage().theoryPracticeRows()).isEqualTo(1);

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(new AgentGraphResultAssembler.AssemblyRequest(
                        run, traced.recorder(), analysisType.name(), serverFacts,
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, List.of(),
                        "真实 DashScope 冒烟", null));
        RoleAgentAnalysisResponse projection = new AgentGraphResultAssembler()
                .attachDelivery(serverBaseline, assembly);

        // (a) 哨兵事实行必须原样活到兼容投影里：facts/coverage/sources/steps 只来自服务端基线。
        assertThat(projection.facts())
                .as("事实字段是服务端基线，模型输出改写不了")
                .isEqualTo(serverBaseline.facts());
        assertThat(projection.facts().studentRisks())
                .extracting(RoleAgentPublicFacts.StudentRisk::displayName)
                .containsExactly(sentinelName);
        assertThat(projection.coverage())
                .as("覆盖是服务端算出来的")
                .isEqualTo(serverBaseline.coverage());
        assertThat(projection.coverage().studentRiskRows()).isEqualTo(1);
        assertThat(projection.sources()).isEqualTo(serverBaseline.sources());
        assertThat(projection.steps()).isEqualTo(serverBaseline.steps());
        assertThat(projection.delivery())
                .as("兼容 DTO 的 delivery 就是装配后的唯一权威交付物")
                .isEqualTo(assembly.run().delivery());
        assertThat(projection.orchestration())
                .as("编排摘要与交付物同源（都来自本次 assembly）")
                .isEqualTo(assembly.run().orchestration());

        // (b) 模型即使写出 facts/coverage/sources/steps 这些同名键，也绝不能改写服务端字段。
        //     这里用一个「已通过事实门禁」的合成运行，保证兼容格式化真的被调用一次 —— 否则这条
        //     断言会因为格式化器压根没跑而空转。
        String compliantDelivery = sentinelName + "：最近模拟成绩 55。";
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        assertThat(verifier.deliveryViolation(compliantDelivery, serverFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("哨兵交付物必须先通过事实门禁，下面的字段归属断言才有效")
                .isEmpty();
        AtomicInteger formatterCalls = new AtomicInteger();
        AgentCompatibilityFormatter hostileFormatter = new AgentCompatibilityFormatter(prompt -> {
            formatterCalls.incrementAndGet();
            return """
                    {"summary":"模型自己写的摘要",
                     "facts":[{"displayName":"攻击者"}],
                     "coverage":{"studentRiskRows":999},
                     "sources":[{"id":"evil:1","chapter":"攻击"}],
                     "steps":["evil-step"]}""";
        });
        AgentGraphResult compliantRun = new AgentGraphResult(run.graphId(),
                AgentGraphResult.STATUS_COMPLETED, compliantDelivery, run.orchestration(),
                run.trajectory());
        AgentGraphResultAssembler.Assembly modelAssembly = new AgentGraphResultAssembler(
                verifier, hostileFormatter)
                .assemble(new AgentGraphResultAssembler.AssemblyRequest(
                        compliantRun, traced.recorder(), analysisType.name(), serverFacts,
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, List.of(),
                        "真实 DashScope 冒烟", null));
        assertThat(formatterCalls.get())
                .as("兼容格式化必须真的被调用一次，否则下面的断言是空转")
                .isEqualTo(1);
        assertThat(modelAssembly.narrative().degradedFields())
                .as("模型写出的服务端自有键必须被记成字段降级，而不是被采纳")
                .contains("facts", "coverage", "sources", "steps");

        RoleAgentAnalysisResponse modelProjection = new AgentGraphResultAssembler()
                .attachDelivery(serverBaseline, modelAssembly);
        assertThat(modelProjection.facts())
                .as("模型产的 facts 键绝不能顶替服务端事实")
                .isEqualTo(serverBaseline.facts());
        assertThat(modelProjection.facts().studentRisks())
                .extracting(RoleAgentPublicFacts.StudentRisk::displayName)
                .containsExactly(sentinelName);
        assertThat(modelProjection.coverage()).isEqualTo(serverBaseline.coverage());
        assertThat(modelProjection.coverage().studentRiskRows()).isEqualTo(1);
        assertThat(modelProjection.sources()).isEqualTo(serverBaseline.sources());
        assertThat(modelProjection.steps()).isEqualTo(serverBaseline.steps());
    }

    // ------------------------------------------------------------------
    // 生产装配 under test
    // ------------------------------------------------------------------

    /**
     * 占位图注册表：与生产注册表共用同一套<strong>真实</strong>协作对象
     * （唯一 {@link TracedChatModel}、真实四门工具工厂、真实学生 Scope 解析器），
     * 只有 YAML 资源指向测试专用的 {@code agent-graphs-test.yml}。
     */
    private AgentGraphRegistry placeholderRegistry() {
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource(TEST_YAML)),
                new AgentGraphConfigurationValidator(drivingAgentTools.names(), roleAgentTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                applicationContext.getBean(ChatModel.class),
                studentScopeResolver,
                null,
                graphToolCallbackFactory);
    }

    /** 四个角色的生产图 + 服务端身份 + 服务端知识通道。 */
    private static List<RoleCase> roleCases() {
        return List.of(
                new RoleCase("STUDENT", "student_driving_graph",
                        studentUser(STUDENT_ID),
                        AgentGraphRequest.forStudent("STUDY_PLAN",
                                        "请基于本人最近练习数据给出一份学习计划", null, 1, 3)
                                .withGraphId("student_driving_graph"),
                        new GraphToolCallbackFactory.KnowledgeInputs(1, "科目一 错题 练习计划")),
                new RoleCase("COACH", "coach_teaching_graph",
                        new SecurityUser(COACH_USER_ID, "coach", "", "COACH", SCHOOL_ID, true),
                        AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING",
                                RoleAgentAnalysisType.STUDENT_RISK_REVIEW.name(),
                                "盘点本人名下学员的近期学习风险", 30),
                        GraphToolCallbackFactory.KnowledgeInputs.NONE),
                new RoleCase("SCHOOL", "school_operation_graph",
                        new SecurityUser(SCHOOL_USER_ID, "school", "", "SCHOOL", SCHOOL_ID, true),
                        AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION",
                                RoleAgentAnalysisType.OPERATIONS_PULSE.name(),
                                "盘点本驾校的运营健康度", 30),
                        GraphToolCallbackFactory.KnowledgeInputs.NONE),
                new RoleCase("ADMIN", "admin_governance_graph",
                        new SecurityUser(ADMIN_USER_ID, "admin", "", "ADMIN", null, true),
                        AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE",
                                RoleAgentAnalysisType.PLATFORM_PULSE.name(),
                                "给出平台运营总览", 30),
                        GraphToolCallbackFactory.KnowledgeInputs.NONE));
    }

    /**
     * 一次真实 Scope 冒烟的断言：图身份、真实 provider 参与、闭集路由、工具身份范围、终态与交付物。
     *
     * <p><b>刻意不断言 {@code status == completed}</b>：真实模型的路由与工具选择不受测试控制，
     * 护栏/provider/路由降级都是<em>合法</em>终态（设计 §12.2）。这里断言的是"这条链路真的用真实
     * 模型跑完了，而且每一步都在服务端边界内"，而不是"模型必须给出成功结论"。</p>
     */
    private void assertScopeSmoke(RoleCase roleCase, AgentGraphRegistry.TracedRun traced) {
        String role = roleCase.role();
        AgentGraphResult result = traced.result();
        List<AgentTrajectoryEvent> events = result.trajectory();
        List<String> allowedTargets = productionRegistry.definition(roleCase.graphId())
                .supervisor().allowedTargets();

        assertThat(result.graphId()).as("%s：必须跑在服务端选定的生产图上", role)
                .isEqualTo(roleCase.graphId());
        assertThat(result.orchestration().roleCode()).as("%s：角色码", role)
                .isEqualTo(roleCase.graphId().startsWith("student") ? "STUDENT" : role);
        assertThat(events).as("%s：真实运行必须留下轨迹", role).isNotEmpty();
        assertThat(events.get(0).event()).as("%s：首事件", role)
                .isEqualTo(AgentTrajectoryEvent.ROUTE);
        assertThat(events.get(events.size() - 1).event()).as("%s：末事件", role)
                .isEqualTo(AgentTrajectoryEvent.FINALIZE);
        assertThat(events).extracting(AgentTrajectoryEvent::event)
                .as("%s：事件类型必须在封闭集合内", role)
                .allSatisfy(event -> assertThat(EVENT_VOCABULARY).contains(String.valueOf(event)));

        // 真实 provider 参与的证据：至少一次 route/model 事件带 provider usage（不是估算）。
        assertThat(events)
                .as("%s：真实模型必须参与本次运行", role)
                .filteredOn(event -> AgentTrajectoryEvent.ROUTE.equals(event.event())
                        || AgentTrajectoryEvent.MODEL.equals(event.event()))
                .isNotEmpty()
                .anySatisfy(event -> {
                    assertThat(event.model()).isEqualTo("qwen-plus");
                    assertThat(event.usageSource())
                            .as("%s：真实 provider usage 必须落进轨迹", role)
                            .isEqualTo(AgentTrajectoryEvent.USAGE_PROVIDER);
                    assertThat(event.promptTokens()).isPositive();
                });
        assertThat(traced.recorder().providerCompletionTokens())
                .as("%s：recorder 必须记到 provider 的 completion tokens", role)
                .isPositive();

        // 闭集路由：真实模型给出的每一个<strong>被采纳</strong>的决策都必须落在 YAML 声明的闭集内。
        // 空决策不是合法目标——那是"模型给了一个闭集外的值、被拒绝后重试"留下的 route 事件
        // （TracedSupervisorEdgeAction 只在命中闭集时才用 relabelLastWithDecision 补上决策文本），
        // 因此这里只看非空决策，但仍然要求至少有一个被采纳的决策。
        assertThat(allowedTargets).as("%s：闭集必须显式包含 FINISH", role).contains(FINISH);
        List<String> decisions = events.stream()
                .filter(event -> AgentTrajectoryEvent.ROUTE.equals(event.event()))
                .map(AgentTrajectoryEvent::decision)
                .filter(decision -> decision != null && !decision.isBlank())
                .toList();
        assertThat(decisions)
                .as("%s：真实模型必须在闭集内给出至少一个被采纳的路由决策", role)
                .isNotEmpty();
        for (String decision : decisions) {
            assertThat(allowedTargets)
                    .as("%s：真实模型被采纳的路由决策 %s 必须落在闭集内", role, decision)
                    .contains(decision);
        }

        // 真实 Scope（I1）：用<strong>生产解析器</strong>把同一个身份再解析一次，逐角色断言解析出来的
        // 字段。只断言 result.graphId()（它回显的是测试自己给的值）、静态的
        // GraphToolScope.forRoleCode 映射，以及一个"零工具调用时恒为空"的循环，会让
        // COACH/SCHOOL/ADMIN 的 Scope 解析回归静默通过。
        GraphToolScope resolvedScope = resolveProductionScope(roleCase);
        assertThat(resolvedScope)
                .as("%s：生产解析器给出的身份范围必须与本角色一致", role)
                .isEqualTo(GraphToolScope.forRoleCode(role));

        // 真实 Scope：任何被执行的工具都必须属于该角色的身份范围（公开知识证据除外）。
        GraphToolScope expectedScope = GraphToolScope.forRoleCode(role);
        for (AgentTrajectoryEvent event : events) {
            if (!AgentTrajectoryEvent.TOOL.equals(event.event())) {
                continue;
            }
            for (AgentTrajectoryEvent.ToolCall call : event.toolCalls()) {
                GraphToolScope required = GraphToolCallbackFactory.requiredScope(call.name());
                if (required != null) {
                    assertThat(required)
                            .as("%s：工具 %s 必须归本角色的身份范围", role, call.name())
                            .isEqualTo(expectedScope);
                }
            }
        }

        assertThat(result.delivery()).as("%s：交付物非空（降级出口也有显式文本）", role).isNotBlank();
        assertThat(result.status()).as("%s：终态必须是被明确标注的状态", role)
                .isIn(COMPLETED, AgentGraphResult.STATUS_INCOMPLETE, DEGRADED);
        if (DEGRADED.equals(result.status())) {
            assertThat(result.orchestration().guardrailTripped())
                    .as("%s：降级出口必须写明是哪条限制/哪类失败", role)
                    .isNotBlank();
            assertThat(result.delivery()).as("%s：降级交付物必须带显式标注", role)
                    .contains(AgentGraphResult.DEGRADE_LABEL);
        }
    }

    /**
     * 用<strong>生产解析器</strong>解析本次冒烟的身份范围（与 {@code AgentGraphRegistry.runTraced}
     * 内部走的是同一对解析器：学生 {@link StudentAgentScopeResolver}，角色
     * {@link AgentScopeResolver}），并逐角色断言解析出来的字段。
     *
     * @return 该角色的图工具身份范围（{@code AgentScope.toolScope()} / 学生本人范围的映射）
     */
    private GraphToolScope resolveProductionScope(RoleCase roleCase) {
        String role = roleCase.role();
        if ("STUDENT".equals(role)) {
            StudentAgentScopeResolver.StudentScope studentScope = studentScopeResolver.resolve(
                    roleCase.user(), roleCase.request().periodDays());
            assertThat(studentScope.userId())
                    .as("学生 Scope 只能指向登录主体本人（客户端字段不参与解析）")
                    .isEqualTo(STUDENT_ID);
            assertThat(studentScope.roleCode()).isEqualTo(StudentAgentScopeResolver.STUDENT_ROLE_CODE);
            int requestedPeriodDays = roleCase.request().periodDays() == null
                    ? StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS
                    : roleCase.request().periodDays();
            assertThat(studentScope.periodDays())
                    .as("学生窗口由服务端规范化（请求没给时取后端缺省）")
                    .isEqualTo(requestedPeriodDays);
            return studentScope.toolScope();
        }

        AgentScope resolved = agentScopeResolver.resolve(roleCase.user());
        assertThat(resolved.agentType())
                .as("%s：角色 Agent 类型必须由登录角色码解析出来", role)
                .isEqualTo(RoleAgentType.forRole(role));
        switch (role) {
            case "COACH" -> {
                assertThat(resolved.schoolId())
                        .as("教练 Scope 的驾校必须来自本人档案")
                        .isEqualTo(SCHOOL_ID);
                assertThat(resolved.coachId())
                        .as("教练 Scope 的教练 ID 必须来自本人档案，而不是登录用户 ID")
                        .isEqualTo(COACH_ID);
            }
            case "SCHOOL" -> {
                assertThat(resolved.schoolId())
                        .as("驾校 Scope 的驾校必须来自本人档案")
                        .isEqualTo(SCHOOL_ID);
                assertThat(resolved.coachId())
                        .as("驾校 Scope 不是任何单个教练")
                        .isNull();
            }
            case "ADMIN" -> {
                assertThat(resolved.schoolId())
                        .as("管理员是平台聚合，不指向任何单个驾校")
                        .isNull();
                assertThat(resolved.coachId())
                        .as("管理员是平台聚合，不指向任何单个教练")
                        .isNull();
                assertThat(resolved.scopeLabel())
                        .as("管理员的聚合形状（不含个人明细）")
                        .contains("平台聚合");
            }
            default -> throw new AssertionError("未覆盖的角色: " + role);
        }
        return resolved.toolScope();
    }

    private String graphChainBeanName() {
        ChatModel resolved = applicationContext.getBean(ChatModel.class);
        for (Map.Entry<String, ChatModel> entry
                : applicationContext.getBeansOfType(ChatModel.class).entrySet()) {
            if (entry.getValue() == resolved) {
                return entry.getKey();
            }
        }
        throw new AssertionError("图链路 ChatModel 没有可解析的 bean 名");
    }

    private static List<Integer> sequenceOf(int size) {
        List<Integer> sequence = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            sequence.add(index);
        }
        return sequence;
    }

    private static String shape(List<AgentTrajectoryEvent> events) {
        return events.stream().map(AgentTrajectoryEvent::event).collect(Collectors.joining(" -> "));
    }

    private static SecurityUser studentUser(Long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    /** 一个角色的真实冒烟输入。 */
    private record RoleCase(String role, String graphId, SecurityUser user,
                            AgentGraphRequest request,
                            GraphToolCallbackFactory.KnowledgeInputs knowledge) {
    }
}
