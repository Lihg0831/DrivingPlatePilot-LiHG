package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 11 的核心合同：<strong>两个旧入口都只经由 {@link AgentGraphExecutionService} 执行图</strong>，
 * 且服务端事实、重试预算、轨迹权威与降级状态都由图链路自身决定。
 *
 * <p>全部离线：stub {@link ChatModel}、stub 工具、mock 的 run 服务；不产生任何 DashScope 流量。</p>
 */
class AgentGraphExecutionServiceTest {

    private static final String PRODUCTION_YAML = "agent-graphs.yml";
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 9, 10, 9, 0);

    /** 通过事实门禁的教练交付物：人名与数字都来自服务端事实。 */
    private static final String COACH_DELIVERY = "学员甲：最近模拟成绩 55，平均分 58。";

    /**
     * 学员最终作者的 stub 交付物（重试那一轮）：同样必须是<strong>完整报告</strong>——
     * 重试与第一次交付物走同一套判据（见 {@code AgentGraphResultAssembler#isAcceptableRetry}），
     * 一句话的回复会被判成"重试没有产出"。
     */
    private static final String STUDENT_DELIVERY = studentReport("本人：最近模拟成绩 88。");

    /** 服务端档案里的学员显示名（事实行按"学员+姓名"成行）。 */
    private static final String LEARNER_NAME = "张三";

    private static final String STUDENT_PLAN =
            studentReport("练习计划：先复习交通标志，再做模拟考试。");

    /**
     * 把 stub 的"作者原话"补成一份<strong>完整</strong>的学员报告。
     *
     * <p>2026-09-20 的完整性门禁（{@code AgentGraphResultAssembler#isCompleteReport}）要求学员
     * 交付物体量高于 {@code NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200} 码点、末节
     * {@code ## 下一步行动} 落在后段、并以句末标点收尾。本类这些用例考的是编排、落库与投影，
     * 作者交付物只是它们的输入；一句话的 stub 会被判成"作者没写完"从而把运行打成 DEGRADED，
     * 因此 stub 在这里统一补成合格形状——被断言的那句 {@code lead} 一字不改地留在正文里，
     * 用例的意图因此逐字保留。</p>
     *
     * <p>除 {@code lead} 自带的内容外<strong>不含任何数字</strong>：数字必须逐字命中服务端事实，
     * 而本类各用例的事实集是逐个覆盖的，无数字的报告才在哪张图上都撞不上事实门禁。</p>
     */
    private static String studentReport(String lead) {
        return """
                ## 每日题量
                %s
                ## 复习频次
                复习频次按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                错题集中在交通标志与判断题两类，按错题本的既有题型逐类复练。
                ## 薄弱章节分布
                薄弱章节以交通标志为主，其次是判断题相关的章节内容。
                ## 针对性练习动作
                动作：复练交通标志类题目。目标：交通标志最多。完成标准：同类型题能连续两次做对。
                ## 下一步行动
                1. 核对交通标志错题记录，确认错因归类。
                2. 复练同类型题目，观察是否仍在同一章节出错，并做好记录。
                """.formatted(lead);
    }

    private AiAgentProperties properties;
    private AiAgentRunService runs;
    private GraphStubModel model;
    private AgentGraphRegistry registry;
    private AgentGraphExecutionService executionService;
    private DrivingAdviceAgentService studentService;
    private RoleAgentRuntime roleRuntime;
    private AgentScopeResolver scopes;
    private DrivingAgentToolRegistry drivingTools;
    private RoleAgentToolRegistry roleTools;
    private GraphToolCallbackFactory toolCallbackFactory;
    private final List<String> invokedTools = new CopyOnWriteArrayList<>();
    private final List<DrivingAgentToolContext> knowledgeContexts = new CopyOnWriteArrayList<>();
    private boolean roleFactsFail;
    private String failingRoleTool;
    private boolean optionalToolsFail;
    private boolean statsFail;
    private long factDelayMillis;
    private MockExamStatsTool.Stats statsOverride;
    private DrivingKnowledgeTool.Result knowledgeOverride;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);

        runs = mock(AiAgentRunService.class);
        when(runs.start(any(), any(), any(), any(), anyLong())).thenReturn(42L);
        drivingTools = drivingTools();
        roleTools = roleTools();
        toolCallbackFactory = new GraphToolCallbackFactory(
                drivingTools, roleTools, new com.fasterxml.jackson.databind.ObjectMapper());
        scopes = mock(AgentScopeResolver.class);
        when(scopes.resolve(any())).thenReturn(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 7L, "本人名下且同校的报名学员"));
        model = new GraphStubModel()
                .route("study_plan_author")
                .expert(STUDENT_PLAN);
        registry = registry(properties, PRODUCTION_YAML);
        executionService = executionService(registry);
        studentService = new DrivingAdviceAgentService(properties, executionService);
        roleRuntime = new RoleAgentRuntime(new RoleAgentProfileRegistry(), executionService);
    }

    // ------------------------------------------------------------------
    // Step 1: the two old entrances run through the graph
    // ------------------------------------------------------------------

    @Test
    void oldStudentEndpointUsesStudentDrivingGraphAndInternalStudyPlan() {
        DrivingAgentResponse response = studentService.advise(
                student(501L), new DrivingAgentRequest(1, 30, "复习交通标志", 3));

        Map<String, Object> recorded = recordedStartRequest();
        assertThat(recorded.get("graphId")).isEqualTo("student_driving_graph");
        assertThat(recorded.get("agentType")).isEqualTo("STUDENT_DRIVING");
        assertThat(recorded.get(AgentGraphExecutionService.INTERNAL_GOAL_KEY)).isEqualTo("STUDY_PLAN");
        assertThat(recorded.get("goal")).as("goal 仍是用户目标（历史语义）").isEqualTo("复习交通标志");
        assertThat(recorded.get("windowDays")).isEqualTo(30);
        assertThat(recorded.get("subject")).isEqualTo(1);
        assertThat(recorded).doesNotContainKey("analysisType");
        assertThat(response.getDelivery())
                .as("交付物必须来自图运行，而不是旧 Planner/Executor/Replanner 的编排结果")
                .contains("先复习交通标志");
        assertThat(response.getRunId()).isEqualTo(42L);
        assertThat(response.isDegraded()).isFalse();
        // Task 16 fix round 1（Important 1）：同步响应带图编排摘要，且它与终态写入的是同一个实例。
        assertThat(response.getOrchestration()).isNotNull();
        assertThat(response.getOrchestration().graphId()).isEqualTo("student_driving_graph");
        assertThat(response.getOrchestration().finalAuthor()).isNotBlank();
        verify(runs).complete(any(), eq(42L), eq(response), any(), eq(false), any(),
                any(), any(), any());
    }

    /**
     * Task 12：终态写入必须同时带上图身份、编排摘要与 recorder 的轨迹——它们才是运行详情的
     * 权威来源；这里的轨迹来自 stub 图真实产生的事件，而不是测试拼出来的形状。
     */
    @Test
    @SuppressWarnings("unchecked")
    void completionCarriesTheGraphIdentityTheOrchestrationAndTheRecorderTrajectory() {
        DrivingAgentResponse response = studentService.advise(
                student(501L), new DrivingAgentRequest(1, 30, "复习交通标志", 3));

        ArgumentCaptor<String> graphId = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<AgentOrchestration> orchestration =
                ArgumentCaptor.forClass(AgentOrchestration.class);
        ArgumentCaptor<List<AgentTrajectoryEvent>> trajectory = ArgumentCaptor.forClass(List.class);
        verify(runs).complete(any(), eq(42L), eq(response), any(), eq(false), any(),
                graphId.capture(), orchestration.capture(), trajectory.capture());

        assertThat(graphId.getValue()).isEqualTo("student_driving_graph");
        assertThat(orchestration.getValue().graphId()).isEqualTo("student_driving_graph");
        assertThat(orchestration.getValue().roleCode()).isEqualTo("STUDENT");
        assertThat(trajectory.getValue())
                .as("轨迹事件来自 recorder，且至少覆盖 route/model/finalize")
                .isNotEmpty()
                .extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.FINALIZE);
    }

    @Test
    void studentEntranceDefaultsTheWindowToAFullYear() {
        studentService.advise(student(501L), new DrivingAgentRequest(1, null, null, null));

        Map<String, Object> recorded = recordedStartRequest();
        // 2026-09-18：缺省 90 → 365（数据长期不更新时 90 天窗口会滤掉全部真实记录）。
        assertThat(recorded.get("windowDays")).isEqualTo(365);
        assertThat(recorded.get(AgentGraphExecutionService.INTERNAL_GOAL_KEY)).isEqualTo("STUDY_PLAN");
    }

    @Test
    void roleEntranceKeepsTheExistingCatalogAndMapsEveryAgentTypeToItsGraph() {
        model.route("teaching_plan_author").expert(COACH_DELIVERY);
        RoleAgentAnalysisResponse response = roleRuntime.analyze(
                coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "risk"));

        Map<String, Object> recorded = recordedStartRequest();
        assertThat(recorded.get("graphId")).isEqualTo("coach_teaching_graph");
        assertThat(recorded.get("agentType")).isEqualTo("COACH_TEACHING");
        assertThat(recorded.get("analysisType")).isEqualTo("TEACHING_PLAN");
        assertThat(recorded.get("periodDays")).isEqualTo(30);
        assertThat(recorded.get("focus")).isEqualTo("risk");
        assertThat(recorded).doesNotContainKey("windowDays");
        assertThat(response.analysisType()).isEqualTo("TEACHING_PLAN");
        assertThat(response.delivery()).contains("学员甲");
        // Task 16 fix round 1（Important 1）：角色同步响应同样带图编排摘要。
        assertThat(response.orchestration()).isNotNull();
        assertThat(response.orchestration().graphId()).isEqualTo("coach_teaching_graph");
        assertThat(response.orchestration().finalAuthor()).isNotBlank();
    }

    @Test
    void roleAnalysisTypeOnlyDescribesGoalAndDoesNotRestrictSupervisorTargets() {
        model.route("teaching_plan_author").expert(COACH_DELIVERY);
        roleRuntime.analyze(coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "risk"));

        assertThat(routeTargetsSeen())
                .as("analysisType 只描述目标；图的 YAML 闭集才是合法专家的唯一权威")
                .contains("coach_knowledge_expert", "readiness_expert");
    }

    /**
     * <strong>2026-09-20 设计 §3-D2 / §5-W3（线上 run 422 的形状）</strong>：教练图从零证据起步时，
     * 作者不得被首轮派发——否则作者只能如实写出「所有专家输出字段值均为 {@code <empty>}」。
     *
     * <p>脚本模型的第一条路由决策就是 {@code teaching_plan_author}。取证下限让这次选择成为非法值：
     * 重试也拿不到闭集内的目标时，控制器按角色卡顺序兜底到第一个「带工具且未产出」的专家；
     * 证据到位后作者才被派发，交付物因此带着专家节点的产出。</p>
     */
    @Test
    void coachGraphStartingWithNoExpertEvidenceDispatchesAnExpertBeforeTheAuthor() {
        model.route("teaching_plan_author").expert(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        AgentGraphResult run = execution.assembly().run();
        assertThat(run.delivery())
                .as("交付物非空，且带着专家节点的产出（stub 对专家与作者回同一段文本）")
                .isNotBlank()
                .contains(COACH_DELIVERY);
        assertThat(run.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(run.orchestration().degraded()).isFalse();
        assertThat(firstProducingOutputKey(execution))
                .as("零证据时第一个真正产出输出的节点必须是带工具的专家，而不是作者")
                .isEqualTo("coach_roster_digest");
    }

    /**
     * <strong>R19（2026-09-20 复审）</strong>：专家始终产出<em>空白</em>时，取证下限会一轮又一轮重派
     * 同一个专家（每次决策 3 次非法路由重试 + 1 次专家调用，全部计入同一条 {@code maxLlmCalls}）。
     * 调用预算将尽时必须关闭下限、把作者直接派出去；否则 {@code maxLlmCalls} 会先于作者触发，
     * finalize 只能写兜底文案——空交付物 + 降级，正是本任务要消除的失败。
     *
     * <p>空白产出算「未产出」（{@code GraphExpertFactory:241-242} 无条件写 {@code ""}），
     * 所以这条路径不会自己收敛；收敛只能来自调用预算的让位线。</p>
     */
    @Test
    void theAuthorStillDeliversWhenTheBlankExpertWouldEatTheCallBudget() {
        model.route("t4_author").expert("").author(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService(
                registry(properties, blankExpertYaml(16, 16))).executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        AgentGraphResult run = execution.assembly().run();
        assertThat(run.delivery())
                .as("预算将尽时作者必须已经写完交付物，而不是只剩兜底文案")
                .isNotBlank()
                .contains(COACH_DELIVERY);
        assertThat(run.orchestration().guardrailTripped())
                .as("maxLlmCalls 不得先于作者触发：那正是「没内容 + 降级」")
                .isEmpty();
        assertThat(run.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(firstProducingOutputKey(execution))
                .as("空白专家从未产出证据，第一个真正产出输出的只能是作者")
                .isEqualTo("t4_delivery");
    }

    /**
     * <strong>R21（2026-09-20 复审）：跨界的下限决策不得吃掉作者的调用预留。</strong>
     *
     * <p>触发线只在<em>决策起点</em>采样，因此在它上方一点开始的决策仍会花掉调用；如果下限的
     * 最坏消耗没有被算进让位线，一次跨界决策就能把作者挤到预算之外。本用例复现该形状，
     * 夹具是 {@code blankExpertYaml(16, 20)}，即 {@code maxLlmCalls = 20}：让位线
     * {@code FLOOR_CALL_BUDGET_FLOOR = FLOOR_DECISION_MAX_CALLS(3 + 2 = 5)
     * + AUTHOR_DELIVERY_CALL_RESERVE(3 + 6 = 9) = 14}，因此下限在开头仍然会取证若干轮。</p>
     *
     * <p>形状由夹具决定（每个决策都被喂非法目标，下限决策因此走满 {@code MAX_ATTEMPTS} 次重试
     * 并在耗尽后兜底派一个空白专家），<b>不是照抄某条历史轨迹</b>：断言的是结果 ——
     * 预算被吃到让位线以内之后，作者仍然写得完交付物，且 {@code maxLlmCalls} 没有先于作者触发。</p>
     *
     * <p>被修掉的形状（旧让位线只按"作者那一轮的失败形状"取常数）：一次跨界决策让作者写出交付物后，
     * 交稿后的收敛路由被拒 → {@code guardrail@coach_supervisor 模型调用已达上限} → 整次运行降级。</p>
     */
    @Test
    void theAuthorStillDeliversWhenAFloorDecisionStraddlesTheCallBudget() {
        // 每个决策都给非法目标：下限决策因此每次都要走满 3 次重试，并在耗尽后兜底派专家。
        model.routes("ghost_expert", "ghost_expert", "ghost_expert",
                        "ghost_expert", "ghost_expert", "ghost_expert",
                        "ghost_expert", "ghost_expert", "ghost_expert")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{}")
                .expert("")
                .author(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService(
                registry(properties, blankExpertYaml(16, 20))).executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        AgentGraphResult run = execution.assembly().run();
        assertThat(run.delivery())
                .as("预算被下限吃掉之后，作者仍然必须写完交付物（轨迹：%s）", trace(execution))
                .isNotBlank()
                .contains(COACH_DELIVERY);
        assertThat(run.orchestration().guardrailTripped())
                .as("跨界决策不得让 maxLlmCalls 先于作者触发（轨迹：%s）", trace(execution))
                .isEmpty();
        assertThat(run.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    /**
     * <strong>R23（2026-09-20 复审）：作者那一轮自身的复合最坏情况。</strong>
     *
     * <p>上一版把「交稿后的收敛路由」算成 1 次调用，但它走的是<strong>同一个 Supervisor 决策循环</strong>
     * （{@code TracedSupervisorEdgeAction:270-321}），上锁分支并不短路（{@code routingWindow:375-378}
     * 只裁剪闭集）；只有「模型又点名已上锁的作者」那一条（{@code :292-296}）才是 1 次调用的出口。
     * 因此收敛路由最坏 = {@code MAX_ATTEMPTS} = 3 次计数调用（两个非法值 + 一个合法值）。</p>
     *
     * <p>本用例把复合最坏情况全摆出来：触发决策被模型浪费满 3 次路由调用、作者生成 1 次、
     * 收敛路由 3 次（{@code ghost, ghost, FINISH}）、交付物事实门禁一次重试 1 次、兼容格式化 1 次
     * = 9 次 —— 这正是 {@code AUTHOR_DELIVERY_CALL_RESERVE}（{@code MAX_ATTEMPTS + AUTHOR_ROUND_CALLS}
     * = 3 + 6）。触发决策起点如果付不起这 9 次，第 9 次调用就会被
     * {@code AgentGraphGuardrail:385-387} 拒掉、{@code maxLlmCalls} 触发 → 内容有、运行降级 ——
     * 正是 R21/R23 要消除的形状。</p>
     *
     * <p>夹具 {@code blankExpertYaml(16, 18)}（{@code maxLlmCalls = 18}，高于让位线
     * {@code FLOOR_CALL_BUDGET_FLOOR = 14}，因此下限在开头仍会取证）。预锁脚本每次都让下限决策
     * 走满：{@code MAX_ATTEMPTS} 三次非法路由重试 + 专家一次工具往返
     * {@code FLOOR_EXPERT_CALL_BOUND}(=2)，即一次下限决策最多 5 次调用 —— 也就是
     * {@code FLOOR_DECISION_MAX_CALLS} 本身。**在 head 的夹具下这一次下限取证只会发生一次**
     * （起点 18 消耗 5 之后就到 13，已经落在让位线以内），第二次决策走的是预算维度的让位/反饿死那一支，
     * 不是又一次下限取证。</p>
     */
    @Test
    void theAuthorRoundSurvivesItsOwnCompoundWorstCase() {
        model.routes("ghost_expert", "ghost_expert", "ghost_expert",
                        "ghost_expert", "ghost_expert", "ghost_expert",
                        "ghost_expert", "ghost_expert", "ghost_expert")
                .lockedRoutes("ghost_expert", "ghost_expert", "FINISH")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{}")
                .expert("")
                // 首版交付物刻意违反事实门禁（触发一次重试），重试版通过 —— 于是重试那一次调用
                // 也必须被预留；两版都非空，门禁重试不会因为"空交付物"被跳过。
                .author("学员乙：最近模拟成绩 99 分。")
                .retry(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService(
                registry(properties, blankExpertYaml(16, 18))).executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        AgentGraphResult run = execution.assembly().run();
        assertThat(model.retryPrompts())
                .as("本用例必须真的走到事实门禁重试那一次调用（轨迹：%s）", trace(execution))
                .isEqualTo(1);
        assertThat(run.delivery())
                .as("作者的复合最坏情况之后交付物仍非空（轨迹：%s）", trace(execution))
                .isNotBlank()
                .contains(COACH_DELIVERY);
        assertThat(run.orchestration().guardrailTripped())
                .as("收敛路由的 3 次调用 + 重试 + 格式化都必须付得起（轨迹：%s）", trace(execution))
                .isEmpty();
        assertThat(run.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    // ------------------------------------------------------------------
    // carry-over 1: the trusted fact bundle is server-built and identity-consistent
    // ------------------------------------------------------------------

    @Test
    void trustedFactBundleKeepsOneStableIdentityPerDisplayName() {
        model.route("teaching_plan_author").expert(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        RoleAgentFactBundle facts = execution.facts();
        assertThat(facts).isNotNull();
        assertThat(facts.studentRisks())
                .extracting(RoleAgentFactRows.CoachStudentRiskRow::studentId)
                .as("同一显示名的可核验事实行必须共享同一个 stableId")
                .containsExactly(2L);
        assertThat(facts.theoryPractice())
                .extracting(RoleAgentFactRows.TheoryPracticeRow::studentId)
                .containsExactly(2L);
        assertThat(execution.assembly().deliveryDegraded())
                .as("stableId 一致时，引用该学员自己数字的正确报告必须通过事实门禁")
                .isFalse();
        assertThat(execution.assembly().run().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    // ------------------------------------------------------------------
    // carry-over 2: the final-author retry is charged through the traced seam
    // ------------------------------------------------------------------

    @Test
    void finalAuthorRetryIsChargedThroughTheTracedSeam() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        assertThat(execution.assembly().retried()).isTrue();
        assertThat(execution.assembly().run().status())
                .as("status=%s delivery=%s reason=%s",
                        execution.assembly().run().status(),
                        execution.assembly().run().delivery(),
                        execution.assembly().run().orchestration().degradedReason())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(execution.assembly().run().delivery()).contains("88");
        assertThat(model.retryPrompts())
                .as("重试必须真的把具体事实约束发给同一个模型入口")
                .isEqualTo(1);
        assertThat(execution.recorder().llmCallCount())
                .as("路由(t11_author) + 专家 + 路由(FINISH) + 重试 + 兼容格式化，全部计入同一条护栏")
                .isEqualTo(5);
    }

    /**
     * <strong>2026-09-18 线上 runs 191/195/199/203</strong>：被拒交付物里反复出现
     * {@code 张三，20240510，待审核}——占位名 + 示例编号。根因是生产重试<strong>没有</strong>用装配器里
     * 那份加固过的重试模板：{@link AgentGraphExecutionService#FINAL_AUTHOR_RETRY_INSTRUCTION}
     * 是另一份字面量，两处各自演进（我上一轮把禁令加在装配器那份上，真实运行里那条路径根本没收到）。
     *
     * <p>这条用例打在<strong>真实重试路径</strong>上（不是断言常量本身），因此模板再漂移一次也会被抓住。</p>
     */
    @Test
    void theProductionRetryPromptCarriesTheAntiPlaceholderProhibition() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        String retryPrompt = model.lastRetryInstruction();
        assertThat(execution.assembly().retried()).isTrue();
        assertThat(retryPrompt)
                .as("重试提示词必须逐字包含具体事实约束")
                .contains("服务端事实约束");
        assertThat(retryPrompt)
                .as("重试必须禁止示例/占位数据，否则模型会把「张三，20240510」整行写回来")
                .contains("张三")
                .contains("20240510");
    }

    /**
     * <strong>2026-09-19 线上 run 309（SCHOOL）</strong>：这次运行以
     * {@code DELIVERY_FACT_CONSTRAINT: 第4行的写操作动词 审批 不被允许} 降级，而被拒的单元格
     * <strong>不在</strong>已交付正文的同一行上——它是<em>重试那一轮</em>新写下的
     * {@code 审批…} 祈使句。根因是同一类缝：四条作者提示词（{@code agent-graphs.yml}）刚加上
     * "「建议…」只能写成只读动作、严禁写操作祈使句"这条规则，而重试走的是
     * {@link AgentGraphExecutionService#FINAL_AUTHOR_RETRY_INSTRUCTION}，没有这条规则
     * ——正是"上一轮加固的提示词，真实重试路径根本没收到"的旧形状（见占位数据那条用例）。
     *
     * <p>这条断言打在<strong>真实重试路径</strong>上：重试模板再漂移一次也会被抓住。</p>
     */
    @Test
    void theProductionRetryPromptCarriesTheReadOnlyRecommendationRule() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        assertThat(execution.assembly().retried()).isTrue();
        assertThat(model.lastRetryInstruction())
                .as("重试必须与作者提示词带同一条只读建议规则")
                .contains("只读动作")
                .contains("写操作祈使句")
                .contains("复核");
    }

    /**
     * <strong>2026-09-18 线上 run 207</strong>：重试只带着"上一版没通过 + 一句约束"去问模型，
     * 模型回了一句 {@code 无有效交付物可生成。}（10 字符）——它根本不知道自己刚才作为哪张角色卡
     * 在写什么。旧行为恰好能用是因为那一版作者提示词<em>要求输出 JSON</em>（实测回归文本是
     * {@code &lt;result&gt;\n&lt;name&gt;replanning_summary&lt;/name&gt;...}），格式恰好兜住了。
     *
     * <p>因此重试必须带上 final author 自己的 {@code system_prompt}：它才是"你是什么角色、
     * 要产出什么样的完整交付物"的唯一来源。这条断言打在真实重试路径上。</p>
     */
    @Test
    void theProductionRetryPromptCarriesTheFinalAuthorSystemPrompt() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        assertThat(execution.assembly().retried()).isTrue();
        assertThat(model.lastRetryInstruction())
                .as("重试必须带上 final author 的角色卡，模型才知道要产出完整交付物")
                .contains("你是 Task 11 测试的占位最终作者");
    }

    /**
     * <strong>D1（2026-09-19 线上 runs 239/236/240/244）</strong>：重试只带"上一版没通过 + 一句约束"
     * 时，模型根本看不到自己要修订的文本，于是从零编造——run 239 编出 {@code 共 18 题} 与
     * {@code 第一章/第三章/第五章}，run 240 编出事实里没有的教练 {@code 王磊}。
     *
     * <p>这条断言打在<strong>真实重试路径</strong>上：第一次交付物（{@code 本人：最近模拟 99 分。}，
     * 含事实外的 99）必须原样出现在重试提示词里，而且自成一条消息、不与指令拼接。</p>
     */
    @Test
    void theProductionRetryPromptCarriesTheDeliveryBeingRevised() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        assertThat(execution.assembly().retried()).isTrue();
        Prompt retryPrompt = model.lastRetryPrompt();
        List<Message> instructions = retryPrompt.getInstructions();
        assertThat(instructions)
                .as("角色卡 + 事实约束 + 事实摘要（E1）+ 上一版原文")
                .hasSize(4);
        assertThat(instructions.get(0)).isInstanceOf(SystemMessage.class);
        Message previous = instructions.get(instructions.size() - 1);
        assertThat(previous).isInstanceOf(UserMessage.class);
        assertThat(previous.getText())
                .as("重试必须拿到它正在修订的那份交付物原文")
                .contains("本人：最近模拟 99 分。");
        assertThat(instructions.get(1).getText())
                .as("指令那条只留事实约束，原文不串进来")
                .contains("99")
                .doesNotContain("本人：最近模拟 99 分。");
    }

    /**
     * <strong>E1（2026-09-19 线上 runs 327/329/330）</strong>：重试那一轮<em>没有任何事实</em>，
     * 于是它写下的每个数字都是自己现算的——run 327 由 30/80 算出 {@code 37.5}，run 329 由
     * 30+15 算出 {@code 45}，两条都不在事实集里，因此被门禁拒绝、运行降级；而这两次运行的
     * <em>第一次</em>交付物引用的正是服务端原值 {@code 43.75%}（它在事实里）。
     *
     * <p>根因是缝里缺东西：{@code FinalAuthorRetry.forChatModel} 只发角色卡 + 事实约束 + 上一版原文。
     * 模型看不到"可以引用哪些数字"，就只能算——算出来的每一个都会被事实门禁拒绝。</p>
     *
     * <p>这条断言打在<strong>真实重试路径</strong>上：重试提示词必须带上本次运行可引用的事实摘要
     * （数字 / 姓名 / 状态），而且自成一条消息。{@code 88} 是本次运行事实里的最近模拟成绩，
     * 它不是约束文本里的 99，也不是上一版原文里的 99——因此它的出现只可能来自事实摘要。</p>
     */
    @Test
    void theProductionRetryPromptCarriesTheFactDigestItMayCite() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 5);

        assertThat(execution.assembly().retried()).isTrue();
        String retryPrompt = model.lastRetryInstruction();
        assertThat(retryPrompt)
                .as("重试必须拿到本次运行允许引用的服务端事实数字，否则只能凭空计算")
                .contains("可引用的数字")
                .contains("88");
        assertThat(retryPrompt)
                .as("事实摘要必须有明确的分隔标记，不能被当成指令的一部分")
                .contains("服务端事实摘要结束");

        List<Message> instructions = model.lastRetryPrompt().getInstructions();
        assertThat(instructions)
                .as("角色卡 + 事实约束 + 事实摘要 + 上一版原文")
                .hasSize(4);
        assertThat(instructions.get(2)).isInstanceOf(UserMessage.class);
        assertThat(instructions.get(2).getText())
                .as("事实摘要自成一条 user 消息（与 previousDeliveryBlock 同一手法）")
                .contains("可引用的数字")
                .doesNotContain("上一版交付物原文");
        assertThat(instructions.get(instructions.size() - 1).getText())
                .as("上一版原文仍然必须是最后一条消息")
                .contains("本人：最近模拟 99 分。");
    }

    @Test
    void retryIsRefusedWhenTheGuardrailBudgetIsAlreadySpent() {
        AgentGraphExecutionService.Execution execution = retryRun(3, 3);

        assertThat(execution.assembly().retried())
                .as("status=%s delivery=%s calls=%d retryPrompts=%d",
                        execution.assembly().run().status(),
                        execution.assembly().run().delivery(),
                        execution.recorder().llmCallCount(),
                        model.retryPrompts())
                .isTrue();
        assertThat(execution.assembly().run().status())
                .as("重试的预算计费是结构性的：maxLlmCalls 已用尽时必须走显式降级出口")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execution.assembly().run().delivery())
                // 用户 2026-09-20：内部标识符不得出现在用户可见文案里
                //（「交付物事实约束」与前端 GUARDRAIL_LABELS 对 DELIVERY_FACT_CONSTRAINT 的映射一致）。
                .contains("交付物事实约束")
                .contains(AgentGraphResult.DEGRADE_LABEL);
        assertThat(execution.recorder().llmCallCount())
                .as("被拒绝的那次调用不计数，且绝不联系 provider")
                .isEqualTo(3);
    }

    // ------------------------------------------------------------------
    // carry-over 3/4: status, turns() and recorder authority
    // ------------------------------------------------------------------

    @Test
    void postDeliveryGuardrailTripIsNeverUpgradedToSucceeded() {
        model.route("t11_author");
        AgentGraphExecutionService.Execution execution = studentRun(1, 8);

        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execution.graphResult().orchestration().guardrailTripped()).isEqualTo("maxRounds");
        assertThat(execution.graphResult().orchestration().degraded()).isTrue();
        assertThat(execution.graphResult().delivery())
                .as("§13.1：作者已产出的原文必须保留在带标注的降级通知之下"
                        + "（这里用非敏感文本，因此脱敏不会动它）")
                .contains(AgentGraphResult.DEGRADE_LABEL)
                .contains("先复习交通标志");
        assertThat(execution.graphResult().orchestration().turns())
                .as("轮次口径必须来自 turns()，而不是模型调用计数")
                .isEqualTo(1);
        assertThat(execution.graphResult().orchestration().llmCallCount())
                .isNotEqualTo(execution.graphResult().orchestration().turns());
    }

    /**
     * C1：<strong>降级出口的交付物同样先脱敏再落库/返回</strong>（§7.1 / §10.1.1 / §11.2）。
     *
     * <p>作者在护栏触发<em>之前</em>已经写出的原文会以"降级标注 + 原文"的形状进入结果；这条路径
     * 曾经把未脱敏的原文直接交给 {@code result_json}、{@code summary} 列与两个同步响应。
     * 敏感字面量必须在这里就被消掉，而作者写下的<em>内容</em>仍然保留。</p>
     */
    @Test
    void degradedAuthorTextIsRedactedBeforeItReachesTheResponseAndTheRunRecord() {
        model.route("t11_author")
                .expert("本人：最近模拟成绩 88，联系电话 13800138000，password=hunter2。");

        AgentGraphExecutionService.Execution execution = studentRun(1, 8);

        AgentGraphResult result = execution.graphResult();
        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().guardrailTripped())
                .as("降级出口必须写明是哪条限制结束了运行")
                .isEqualTo("maxRounds");
        assertThat(result.delivery())
                .as("§12.2：降级交付物必须带显式标注并写明原因，绝不能是空串")
                .isNotBlank()
                .contains(AgentGraphResult.DEGRADE_LABEL)
                // 用户 2026-09-20：内部配置键不得出现在用户可见文案里（通知里说中文护栏名）。
                .contains("轮次上限")
                .doesNotContain("maxRounds");
        assertThat(result.delivery())
                .as("§10.1.1③：降级路径的交付物同样先脱敏再进入结果与轨迹。delivery=%s",
                        result.delivery())
                .doesNotContain("13800138000")
                .doesNotContain("password=hunter2");
        assertThat(result.delivery())
                .as("§13.1：只脱敏，绝不压平、绝不丢弃作者已经写出的内容")
                .contains("最近模拟成绩 88");

        DrivingAgentResponse response = execution.studentResponse();
        assertThat(response.isDegraded()).isTrue();
        assertThat(response.getDelivery())
                .as("同步学生响应 /api/ai/driving-agent/advice 的 delivery")
                .doesNotContain("13800138000")
                .doesNotContain("password=hunter2");
        assertThat(response.getAdvice())
                .as("学生 advice 与 delivery 同源，必须一并脱敏")
                .doesNotContain("13800138000")
                .doesNotContain("password=hunter2");
        assertThat(response.getAdvice()).isNotBlank();

        // 终态写入：result_json 就是上面这个响应对象（同一个实例），summary 列是它的短摘要。
        ArgumentCaptor<DrivingAgentResponse> persisted = ArgumentCaptor.forClass(DrivingAgentResponse.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(runs).complete(any(), eq(42L), persisted.capture(), any(), eq(true), summary.capture(),
                any(), any(), any());
        assertThat(persisted.getValue()).isSameAs(response);
        String resultJson = new AiHistoryJsonCodec(
                new com.fasterxml.jackson.databind.ObjectMapper())
                .writeAgentResult(persisted.getValue(), persisted.getValue().getOrchestration());
        assertThat(resultJson)
                .as("result_json 不得携带敏感字面量")
                .doesNotContain("13800138000")
                .doesNotContain("password=hunter2");
        assertThat(summary.getValue())
                .as("summary 列不得携带敏感字面量")
                .isNotBlank()
                .doesNotContain("13800138000")
                .doesNotContain("password=hunter2");
    }

    @Test
    void trajectoryIsReadFromTheRecorderAndTheLastFinalizeIsAuthoritative() {
        model.route("teaching_plan_author").expert("学员甲：最近模拟 99 分。");
        AgentGraphExecutionService.Execution execution = executionService.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        assertThat(execution.graphResult().trajectory())
                .as("结果轨迹就是 recorder 的事件序列")
                .isEqualTo(execution.recorder().events());
        List<AgentTrajectoryEvent> finalizes = execution.graphResult().trajectory().stream()
                .filter(event -> AgentTrajectoryEvent.FINALIZE.equals(event.event()))
                .toList();
        assertThat(finalizes)
                .as("交付物事实约束出口会在图的 finalize 之后再补一条降级 finalize")
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(finalizes.get(finalizes.size() - 1).degraded()).isTrue();
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
    }

    // ------------------------------------------------------------------
    // boundary: identity, graph and tools stay server-owned
    // ------------------------------------------------------------------

    @Test
    void clientCannotOverrideIdentityToolsOrRetries() {
        List<String> components = new ArrayList<>();
        for (java.lang.reflect.RecordComponent component : AgentGraphRequest.class.getRecordComponents()) {
            components.add(component.getName());
        }
        assertThat(components)
                .as("请求记录里不可能出现身份、工具或重试字段")
                .doesNotContain("userId", "studentId", "tool", "tools", "retries", "retry");

        assertThatThrownBy(() -> executionService.executeSync(student(501L),
                new AgentGraphRequest("coach_teaching_graph", "STUDENT_DRIVING",
                        "STUDY_PLAN", "x", 30, 1, 3, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("student_driving_graph");
        verify(runs, never()).start(any(), any(), any(), any(), anyLong());
    }

    @Test
    void studentEntranceRejectsNonStudentsBeforeAnyGraphRun() {
        assertThatThrownBy(() -> studentService.advise(coach(7L), new DrivingAgentRequest(1, 30, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅学生");
        verify(runs, never()).start(any(), any(), any(), any(), anyLong());
    }

    @Test
    void roleEntranceKeepsTheFlagCheckBeforeStartingAnyRun() {
        properties.getRoleAgents().setCoachEnabled(false);

        assertThatThrownBy(() -> roleRuntime.analyze(
                coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未启用");
        verify(runs, never()).start(any(), any(), any(), any(), anyLong());
    }

    // ------------------------------------------------------------------
    // carry-over 6: no per-run deadline on the shared registry bean
    // ------------------------------------------------------------------

    @Test
    void perRunDeadlineIsNeverStoredOnTheSharedRegistryBean() {
        AgentGraphRegistry overridden = registry.withDeadline(Duration.ofMillis(1));

        assertThat(overridden).isNotSameAs(registry);
        assertThat(registry.run("student_driving_graph", student(501L), "复习").status())
                .as("覆盖值只作用于返回的那个实例，共享 Bean 的缺省预算不受影响")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    // ------------------------------------------------------------------
    // degrade contract: the entrances no longer throw for in-run failures
    // ------------------------------------------------------------------

    @Test
    void disabledAgentRejectsBeforeReadingAnyStudentData() {
        properties.setEnabled(false);

        assertThatThrownBy(() -> studentService.advise(
                student(501L), new DrivingAgentRequest(1, 30, "复习", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未启用");

        assertThat(invokedTools).as("开关关闭时不得读取任何学员数据").isEmpty();
        verify(runs, never()).start(any(), any(), any(), any(), anyLong());
    }

    @Test
    void providerFailureEndsAsALabelledDegradedRunInsteadOfThrowing() {
        model.route("t11_author").failExpert(new IllegalStateException("provider exploded: token=secret"));

        AgentGraphExecutionService.Execution execution = studentRun(3, 8);

        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execution.graphResult().orchestration().guardrailTripped()).isEqualTo("provider");
        assertThat(execution.graphResult().delivery())
                .contains(AgentGraphResult.DEGRADE_LABEL)
                .doesNotContain("secret");
        assertThat(execution.studentResponse().isDegraded()).isTrue();
        verify(runs).complete(any(), eq(42L), any(), any(), eq(true), any(), any(), any(), any());
    }

    @Test
    void roleRunWithoutAnyFactFailsTheRunWithAControlledToolFailure() {
        roleFactsFail = true;

        assertThatThrownBy(() -> executionService.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TOOL_FAILURE");

        verify(runs).fail(any(), eq(42L), eq(AgentGraphExecutionService.CODE_TOOL_FAILURE),
                eq("Agent 数据读取失败"), any(), any(), any());
    }

    // ------------------------------------------------------------------
    // 裁定 1：服务端知识通道（subject + query 只由执行服务给出）
    // ------------------------------------------------------------------

    @Test
    void knowledgeExpertReturnsRealEvidenceThroughTheServerChannel() {
        model.routeSequence("knowledge_expert", "study_plan_author")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{}")
                .expert(STUDENT_PLAN);

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        // 服务端事实读取本身也会调用一次 KNOWLEDGE_SEARCH（合法、且由服务端给参），
        // 因此这里断言的是"图内那次调用"：工具轨迹里有一条成功的 KNOWLEDGE_SEARCH 事件。
        assertThat(knowledgeContexts)
                .as("服务端事实读取一次 + 图内知识专家一次；trace:%s", trace(execution))
                .hasSize(2);
        DrivingAgentToolContext graphCall = knowledgeContexts.get(knowledgeContexts.size() - 1);
        assertThat(graphCall.request().subject())
                .as("科目来自服务端规范化后的学生请求")
                .isEqualTo(1);
        assertThat(graphCall.request().goal())
                .as("检索词由服务端从已确认的薄弱章节派生")
                .contains("交通标志");
        assertThat(graphCall.inputs())
                .as("模型提出的参数一个字段都进不来（门 4 仍然拒绝 query/subject）")
                .isEmpty();
        assertThat(knowledgeToolCalls(execution))
                .as("知识检索必须真的执行成功（而不是像 Task 7 那样永远 RAG_DISABLED）")
                .isNotEmpty()
                .allMatch(AgentTrajectoryEvent.ToolCall::ok);
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    @Test
    void modelSuppliedQueryArgumentIsStillRejectedWithZeroToolInvocations() {
        model.routeSequence("knowledge_expert", "study_plan_author")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{\"query\":\"科目一易错点\",\"subject\":4}")
                .expert(STUDENT_PLAN);

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        assertThat(knowledgeContexts)
                .as("只有服务端事实读取那一次；图内工具调用被门 4 拒绝，原工具调用次数为 0。trace:%s",
                        trace(execution))
                .hasSize(1);
        assertThat(knowledgeToolCalls(execution))
                .as("被拒绝的调用在门 4 就停下，因此不会有任何 ok=true 的 tool 事件")
                .noneMatch(AgentTrajectoryEvent.ToolCall::ok);
        assertThat(execution.graphResult().status())
                .as("被拒绝的工具调用必须让本次运行以显式降级收场，而不是静默成功。status=%s delivery=%s",
                        execution.graphResult().status(), execution.graphResult().delivery())
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execution.graphResult().orchestration().guardrailTripped())
                .as("降级必须归因于门 4 抛出的拒绝（而不是别的失败）。reason=%s",
                        execution.graphResult().orchestration().degradedReason())
                .isEqualTo(SecurityException.class.getSimpleName());
    }

    private static List<AgentTrajectoryEvent.ToolCall> knowledgeToolCalls(
            AgentGraphExecutionService.Execution execution) {
        return execution.recorder().events().stream()
                .filter(event -> AgentTrajectoryEvent.TOOL.equals(event.event()))
                .flatMap(event -> event.toolCalls().stream())
                .filter(call -> DrivingKnowledgeTool.NAME.equals(call.name()))
                .toList();
    }

    // ------------------------------------------------------------------
    // 裁定 2：学生事实行同时携带"本人"与服务端显示名
    // ------------------------------------------------------------------

    @Test
    void studentReportNamingTheLearnerPassesTheFactGate() {
        model.route("study_plan_author")
                .expert(studentReport("学员" + LEARNER_NAME + "：最近模拟成绩 88。"));

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        assertThat(execution.facts().theoryPractice())
                .extracting(RoleAgentFactRows.TheoryPracticeRow::displayName)
                .as("两条事实行共享同一个 stableId，只差显示名")
                .containsExactly("本人", "学员" + LEARNER_NAME);
        assertThat(execution.facts().theoryPractice())
                .extracting(RoleAgentFactRows.TheoryPracticeRow::studentId)
                .containsOnly(501L);
        assertThat(execution.assembly().deliveryDegraded()).isFalse();
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    /**
     * <strong>2026-09-19（线上 run 285）</strong>：错题本统计必须落在<em>该学员自己的</em>事实行上。
     *
     * <p>只放进 {@code wrong_book_*} 聚合行时，{@code wrongBookAggregates} 的 displayName 是类别名，
     * 于是"学员康诺波共积累错题24题"这种点名句子绑定到该学员后，24 反而不在它的事实行里，
     * 被判"数字不在服务端事实中"降级——服务端工具给出的数字，模型引用时不算事实。</p>
     *
     * <p>这里同时验证接线（工具的数字真的进入事实行）与后果（点名学员引用这些数字的句子不再降级）。</p>
     */
    @Test
    void studentWrongBookFiguresRideOnTheStudentsOwnTheoryRow() {
        model.route("study_plan_author")
                .expert(studentReport("学员" + LEARNER_NAME + "：错题本共3题，其中交通标志2题、判断题1题。"));

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        assertThat(execution.facts().theoryPractice())
                .allSatisfy(row -> {
                    assertThat(row.wrongQuestionCount()).isEqualTo(4);
                    assertThat(row.wrongBookQuestionCount()).isEqualTo(3);
                    assertThat(row.wrongBookBreakdownCounts())
                            .as("题型分布与章节分布的计数都装在这一行上")
                            .containsExactlyInAnyOrder(1, 2);
                });
        assertThat(execution.assembly().deliveryDegraded())
                .as("点名学员引用错题本数字不应再降级；reason=%s", execution.assembly().factConstraint())
                .isFalse();
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    @Test
    void studentReportNamingADifferentStudentIsStillRejected() {
        model.route("study_plan_author").expert("学员李四：最近模拟成绩 88。");

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        assertThat(execution.assembly().deliveryDegraded())
                .as("同一显示名形状的别的学员必须被事实外姓名判定拒绝")
                .isTrue();
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execution.assembly().factConstraint()).contains("学员李四");
    }

    // ------------------------------------------------------------------
    // fix round 1: switches, optional facts, failure contract, budget, projection
    // ------------------------------------------------------------------

    @Test
    void roleEntranceIsGovernedByRoleSwitchesAloneNotTheGlobalFlag() {
        properties.setEnabled(false);
        properties.getRoleAgents().setCoachEnabled(true);
        model.route("teaching_plan_author").expert(COACH_DELIVERY);

        RoleAgentAnalysisResponse response = roleRuntime.analyze(
                coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "risk"));

        assertThat(response).isNotNull();
        assertThat(recordedStartRequest().get("graphId")).isEqualTo("coach_teaching_graph");
        assertThatThrownBy(() -> studentService.advise(
                student(501L), new DrivingAgentRequest(1, 30, "x", 3)))
                .as("学生入口仍受 ai.agent.enabled 管辖")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未启用");
    }

    @Test
    void optionalFactToolFailureDegradesInsteadOfFailingTheRun() {
        optionalToolsFail = true;
        model.route("study_plan_author").expert(STUDENT_PLAN);

        AgentGraphExecutionService.Execution execution = productionStudentRun();

        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(execution.studentResponse().isDegraded())
                .as("可选事实缺失只降级")
                .isTrue();
        assertThat(execution.studentResponse().getKnowledgeStatus()).isEqualTo("NOT_EXECUTED");
        assertThat(execution.facts().theoryPractice())
                .as("必需事实（模拟考试统计）仍在，事实行照常生成")
                .isNotEmpty();
        verify(runs).complete(any(), eq(42L), any(), any(), eq(true), any(), any(), any(), any());
        verify(runs, never()).fail(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void requiredFactToolFailureIsAControlledToolFailure() {
        statsFail = true;

        assertThatThrownBy(this::productionStudentRun).isInstanceOf(BusinessException.class);

        verify(runs).fail(any(), eq(42L), eq(AgentGraphExecutionService.CODE_TOOL_FAILURE),
                eq("Agent 数据读取失败"), any(), any(), any());
        verify(runs, never()).complete(any(), anyLong(), any(), any(), anyBoolean(), any(),
                any(), any(), any());
    }

    @Test
    void scopeFailureIsPersistedAsAFixedCodeWithoutInternalText() {
        when(scopes.resolve(any())).thenThrow(new ScopeUnavailableException(
                "教练档案或驾校关联不可用: jdbc:mysql://db/app?password=secret"));

        assertThatThrownBy(() -> roleRuntime.analyze(
                coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, null)))
                .isInstanceOf(ScopeUnavailableException.class);

        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(runs).fail(any(), eq(42L), code.capture(), message.capture(), any(), any(), any());
        assertThat(code.getValue()).isEqualTo(AgentGraphExecutionService.CODE_SCOPE_UNAVAILABLE);
        assertThat(message.getValue())
                .as("绝不落库异常原文")
                .isEqualTo("当前身份范围不可用")
                .doesNotContain("jdbc")
                .doesNotContain("password");
    }

    @Test
    void failureAfterTheGraphStillPersistsTheRecorderToolTrace() {
        doThrow(new IllegalStateException("run record write failed"))
                .when(runs).complete(any(), anyLong(), any(), any(), anyBoolean(), any(),
                        any(), any(), any());
        model.routeSequence("knowledge_expert", "study_plan_author")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{}")
                .expert(STUDENT_PLAN);

        assertThatThrownBy(this::productionStudentRun).isInstanceOf(IllegalStateException.class);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AiAgentToolTrace>> trace = ArgumentCaptor.forClass(List.class);
        verify(runs).fail(any(), eq(42L), eq(AgentGraphExecutionService.CODE_AGENT_FAILURE),
                eq("Agent 执行失败"), trace.capture(), any(), any());
        assertThat(trace.getValue()).extracting(AiAgentToolTrace::tool)
                .as("图已经跑起来之后的失败必须带上 recorder 的工具轨迹")
                .contains(DrivingKnowledgeTool.NAME);
    }

    @Test
    void persistedStudentRequestKeepsHistoricalKeysAndAddsGraphIdentity() {
        model.route("study_plan_author").expert(STUDENT_PLAN);

        studentService.advise(student(501L),
                new DrivingAgentRequest(4, 30, "13800138000 强化高速公路", 5));

        Map<String, Object> request = recordedStartRequest();
        assertThat(request.keySet())
                .containsExactlyInAnyOrderElementsOf(AgentGraphExecutionService.STUDENT_REQUEST_KEYS);
        assertThat(request.get("subject")).isEqualTo(4);
        assertThat(request.get("windowDays")).isEqualTo(30);
        assertThat(request.get("topK")).isEqualTo(5);
        assertThat(String.valueOf(request.get("goal")))
                .as("goal 仍是用户目标，且已脱敏")
                .contains("强化高速公路")
                .doesNotContain("13800138000");
        assertThat(request.get(AgentGraphExecutionService.INTERNAL_GOAL_KEY)).isEqualTo("STUDY_PLAN");
        assertThat(request.get("graphId")).isEqualTo("student_driving_graph");
    }

    @Test
    void persistedRoleRequestKeepsAnalysisTypePeriodDaysAndFocus() {
        model.route("teaching_plan_author").expert(COACH_DELIVERY);

        roleRuntime.analyze(coach(7L), new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "关注风险"));

        Map<String, Object> request = recordedStartRequest();
        assertThat(request.keySet())
                .containsExactlyInAnyOrderElementsOf(AgentGraphExecutionService.ROLE_REQUEST_KEYS);
        assertThat(request.get("analysisType")).isEqualTo("TEACHING_PLAN");
        assertThat(request.get("periodDays")).isEqualTo(30);
        assertThat(request.get("focus")).as("focus 不再被拼上 analysisType").isEqualTo("关注风险");
    }

    @Test
    void executionBudgetIsCappedBelowTheBrowserTimeout() {
        properties.getGraph().setSyncMaxExecutionMillis(90_000L);
        model.route("study_plan_author").expert(STUDENT_PLAN);

        productionStudentRun();

        assertThat(recordedStartBudget())
                .isEqualTo(AgentGraphExecutionService.MAX_BROWSER_SAFE_EXECUTION_MILLIS);
    }

    @Test
    void wholeRunDeadlineCoversTheFactReadsNotOnlyTheGraph() {
        factDelayMillis = 60L;
        properties.getGraph().setSyncMaxExecutionMillis(5L);

        assertThatThrownBy(this::productionStudentRun).isInstanceOf(BusinessException.class);

        verify(runs).fail(any(), eq(42L), eq(AgentGraphExecutionService.CODE_TIMEOUT),
                eq("Agent 执行超时"), any(), any(), any());
        verify(runs, never()).complete(any(), anyLong(), any(), any(), anyBoolean(), any(),
                any(), any(), any());
    }

    @Test
    void studentProjectionCarriesEveryServerFactField() {
        model.route("study_plan_author").expert(studentReport("本人：最近模拟成绩 88。"));

        AgentGraphExecutionService.Execution execution = productionStudentRun();
        DrivingAgentResponse response = execution.studentResponse();

        assertThat(response.getSubject()).isEqualTo(1);
        assertThat(response.getExamCount()).isEqualTo(2);
        assertThat(response.getLatestScore()).isEqualTo(88);
        assertThat(response.getAverageScore()).isEqualTo(86.0);
        assertThat(response.getPassRate()).isEqualTo(50.0);
        assertThat(response.getWrongQuestionCount()).isEqualTo(3);
        assertThat(response.getTotalWrongTimes()).isEqualTo(4);
        assertThat(response.getWeakChapters()).contains("交通标志");
        assertThat(response.getSources()).extracting(AiSource::id).containsExactly("question:11");
        assertThat(response.isBaseline()).isFalse();
        assertThat(response.isDegraded()).isFalse();
        assertThat(response.getKnowledgeStatus()).isEqualTo("READY");
        assertThat(response.getDelivery()).contains("88");
        assertThat(response.getAdvice()).isNotBlank();
        assertThat(response.getReplanningRounds())
                .isEqualTo(execution.graphResult().orchestration().turns());
        assertThat(response.getRunId()).isEqualTo(42L);
    }

    @Test
    void studentProjectionStaysTransparentWithoutExamHistory() {
        statsOverride = new MockExamStatsTool.Stats(1, 0, 0.0, null, 0.0, List.of(),
                "数据不足", List.of(), List.of(), List.of());
        model.route("study_plan_author").expert(STUDENT_PLAN);

        DrivingAgentResponse response = productionStudentRun().studentResponse();

        assertThat(response.isBaseline()).isTrue();
        assertThat(response.isDegraded()).isTrue();
        assertThat(response.getExamCount()).isZero();
        assertThat(response.getLatestScore()).isNull();
        assertThat(response.getAverageScore()).isNull();
        assertThat(response.getAdvice()).isNotBlank();
    }

    @Test
    void studentProjectionReportsRagDisabledInsteadOfFakingEvidence() {
        knowledgeOverride = new DrivingKnowledgeTool.Result(List.of(), false, "RAG_DISABLED");
        model.route("study_plan_author").expert(STUDENT_PLAN);

        DrivingAgentResponse response = productionStudentRun().studentResponse();

        assertThat(response.getKnowledgeStatus()).isEqualTo("RAG_DISABLED");
        assertThat(response.getSources()).isEmpty();
        assertThat(response.isDegraded()).isTrue();
    }

    @Test
    void roleKnowledgeExpertDegradesHonestlyInsteadOfFailingTheRun() {
        model.routeSequence("coach_knowledge_expert", "teaching_plan_author")
                .toolCallOnce(DrivingKnowledgeTool.NAME, "{}")
                .expert(COACH_DELIVERY);

        AgentGraphExecutionService.Execution execution = executionService.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        assertThat(knowledgeContexts)
                .as("角色图没有服务端科目，因此原工具绝不被调用")
                .isEmpty();
        assertThat(knowledgeToolCalls(execution))
                .as("留下一条 ok=false 的 tool 事件，而不是运行致命异常")
                .isNotEmpty()
                .noneMatch(AgentTrajectoryEvent.ToolCall::ok);
        assertThat(execution.graphResult().status())
                .as("缺证据只让这次专家轮次拿到诚实的不可用文本，运行照常完成")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    // ------------------------------------------------------------------
    // fix round 2: deadline hardening + partial-fact guards
    // ------------------------------------------------------------------

    @Test
    void deadlineArithmeticSurvivesANegativeNanoTime() {
        long budgetNanos = Duration.ofMillis(40_000L).toNanos();

        assertThat(AgentGraphExecutionService.deadlineFor(Long.MIN_VALUE, 40_000L))
                .as("负 nanoTime 合法：绝不能把 deadline 降级成 Long.MAX_VALUE（那会关掉整条运行的超时）")
                .isNotEqualTo(Long.MAX_VALUE)
                .isEqualTo(Long.MIN_VALUE + budgetNanos);
        assertThat(AgentGraphExecutionService.deadlineFor(0L, 40_000L))
                .isEqualTo(budgetNanos);
        assertThat(AgentGraphExecutionService.deadlineFor(Long.MAX_VALUE - 1, 40_000L))
                .as("真正接近上限时仍然饱和")
                .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void zeroOrNegativeRemainingBudgetRefusesToStartTheGraph() {
        assertThatThrownBy(() -> AgentGraphExecutionService.remainingFor(100L, 100L))
                .as("零剩余 = 拒绝，绝不是'无 deadline'")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> AgentGraphExecutionService.remainingFor(101L, 100L))
                .isInstanceOf(BusinessException.class);
        assertThat(AgentGraphExecutionService.remainingFor(40L, 100L))
                .isEqualTo(Duration.ofNanos(60L));
        assertThat(AgentGraphExecutionService.remainingFor(0L, Long.MAX_VALUE))
                .as("饱和 deadline 给一个足够大的有限预算")
                .isEqualTo(Duration.ofDays(1));
    }

    @Test
    void partialMarkerRefusesANullResponse() {
        failingRoleTool = "COACH_READINESS";
        RoleAgentResultAssembler stub = mock(RoleAgentResultAssembler.class);
        when(stub.assemble(anyLong(), any(), any(), any(), any())).thenReturn(null);

        AgentGraphExecutionService service = executionService(registry, stub);

        assertThatThrownBy(() -> service.executeSync(coach(7L), AgentGraphRequest.forRole(
                "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TOOL_FAILURE");
        verify(runs).fail(any(), eq(42L), eq(AgentGraphExecutionService.CODE_TOOL_FAILURE),
                eq("Agent 数据读取失败"), any(), any(), any());
    }

    @Test
    void partialMarkerFiltersNullCaveats() {
        failingRoleTool = "COACH_READINESS";
        RoleAgentResultAssembler stub = mock(RoleAgentResultAssembler.class);
        RoleAgentAnalysisResponse partial = mock(RoleAgentAnalysisResponse.class);
        when(partial.dataCaveats()).thenReturn(java.util.Arrays.asList("已有说明", null));
        when(stub.assemble(anyLong(), any(), any(), any(), any())).thenReturn(partial);

        AgentGraphExecutionService service = executionService(registry, stub);

        AgentGraphExecutionService.Execution execution = service.executeSync(
                coach(7L), AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        assertThat(execution.roleResponse().dataCaveats())
                .as("null caveat 绝不写进用户可见列表")
                .contains("已有说明", "部分事实读取失败，结果仅基于成功读取的数据")
                .doesNotContainNull();
    }

    // ------------------------------------------------------------------
    // harness
    // ------------------------------------------------------------------

    /** 学生入口 + 收紧护栏的最小图：第一次交付违规，重试给出合规文本。 */
    private AgentGraphExecutionService.Execution retryRun(int maxRounds, long maxLlmCalls) {
        model.route("t11_author").expert("本人：最近模拟 99 分。").retry(STUDENT_DELIVERY);
        return studentRun(maxRounds, maxLlmCalls);
    }

    /** 紧凑轨迹渲染（诊断用）：event@agent + 工具结果 + 路由决策。 */
    private static String trace(AgentGraphExecutionService.Execution execution) {
        StringBuilder text = new StringBuilder();
        for (AgentTrajectoryEvent event : execution.recorder().events()) {
            text.append('\n').append(event.event()).append('@').append(event.agent());
            for (AgentTrajectoryEvent.ToolCall call : event.toolCalls()) {
                text.append(" tool=").append(call.name()).append(" ok=").append(call.ok());
            }
            if (!event.decision().isBlank()) {
                text.append(" decision=").append(event.decision());
            }
        }
        return text.toString();
    }

    /** 生产学生图上的学生运行（知识专家与学习计划作者都真实存在）。 */
    private AgentGraphExecutionService.Execution productionStudentRun() {
        return executionService.executeSync(
                student(501L), AgentGraphRequest.forStudent("STUDY_PLAN", "复习", 30, 1, 3));
    }

    /** 轨迹里第一条<strong>真的产出了输出</strong>的 model 事件对应的 output key：谁先取证。 */
    private static String firstProducingOutputKey(AgentGraphExecutionService.Execution execution) {
        return execution.recorder().events().stream()
                .filter(event -> AgentTrajectoryEvent.MODEL.equals(event.event()))
                .filter(event -> event.outputChars() > 0)
                .map(AgentTrajectoryEvent::outputKey)
                .findFirst()
                .orElseThrow(() -> new AssertionError("本次运行没有任何节点产出输出"));
    }

    private AgentGraphExecutionService.Execution studentRun(int maxRounds, long maxLlmCalls) {
        AgentGraphRegistry tight = registry(properties, tightYaml(maxRounds, maxLlmCalls));
        return executionService(tight).executeSync(
                student(501L), AgentGraphRequest.forStudent("STUDY_PLAN", "复习", 30, 1, 3));
    }

    /** 运行记录里的请求摘要（Task 12/16 的历史读者输入）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> recordedStartRequest() {
        ArgumentCaptor<Object> request = ArgumentCaptor.forClass(Object.class);
        verify(runs).start(any(), any(), any(), request.capture(), anyLong());
        assertThat(request.getValue()).isInstanceOf(Map.class);
        return (Map<String, Object>) request.getValue();
    }

    /** 传给 {@code runService.start} 的整条运行预算。 */
    private long recordedStartBudget() {
        ArgumentCaptor<Long> budget = ArgumentCaptor.forClass(Long.class);
        verify(runs).start(any(), any(), any(), any(), budget.capture());
        return budget.getValue();
    }

    /** Supervisor 路由提示里给出的闭集（合法专家 + FINISH）。 */
    private Set<String> routeTargetsSeen() {
        Set<String> targets = new LinkedHashSet<>();
        for (Prompt prompt : model.prompts()) {
            String system = GraphStubModel.systemText(prompt);
            int start = system.indexOf("Allowed targets:");
            if (start < 0) {
                continue;
            }
            String line = system.substring(start);
            int open = line.indexOf('[');
            int close = line.indexOf(']');
            if (open < 0 || close < open) {
                continue;
            }
            for (String token : line.substring(open + 1, close).split(",")) {
                targets.add(token.trim());
            }
        }
        return targets;
    }

    private AgentGraphExecutionService executionService(AgentGraphRegistry graphs) {
        return executionService(graphs, new RoleAgentResultAssembler());
    }

    /** 结果装配器可替换（fix round 2 的 markPartial 守卫测试用）。 */
    private AgentGraphExecutionService executionService(AgentGraphRegistry graphs,
                                                        RoleAgentResultAssembler assembler) {
        return new AgentGraphExecutionService(
                properties,
                graphs,
                new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new RoleAgentProfileRegistry(),
                scopes,
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                assembler,
                ragAssembler(),
                runs);
    }

    private AgentGraphRegistry registry(AiAgentProperties props, String yaml) {
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(resource(yaml)),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(props)),
                new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new StudentAgentScopeResolver(),
                scopes,
                toolCallbackFactory);
    }

    private static Resource resource(String yaml) {
        return PRODUCTION_YAML.equals(yaml)
                ? new ClassPathResource(PRODUCTION_YAML)
                : new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8));
    }

    private static RagContextAssembler ragAssembler() {
        AiRagProperties rag = new AiRagProperties();
        rag.setEnabled(true);
        return new RagContextAssembler(rag, new RagProperties(), mock(RagSearchService.class));
    }

    private static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    private static SecurityUser coach(long id) {
        return new SecurityUser(id, "coach", "", "COACH", 11L, true);
    }

    /**
     * 最小学生图：graphId 与生产一致、final author 固定，护栏收紧到可精确控制重试预算。
     */
    private static String tightYaml(int maxRounds, long maxLlmCalls) {
        return """
                graphs:
                  - graphId: student_driving_graph
                    roleCode: STUDENT
                    agentType: STUDENT_DRIVING
                    supervisor:
                      name: student_supervisor
                      system_prompt: |
                        Task 11 测试用的占位调度者，只做路由决策。
                      instruction: 决定下一步调用哪个专家，或返回 FINISH。
                      allowed_targets: [t11_author, FINISH]
                    experts:
                      - name: t11_author
                        description: Task 11 测试的占位最终作者
                        system_prompt: |
                          你是 Task 11 测试的占位最终作者，只产出交付物。
                        output_key: t11_delivery
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: %d
                      maxLlmCalls: %d
                      maxTotalTokens: 60000
                      finalAuthorReserveMillis: 15000
                """.formatted(maxRounds, maxLlmCalls);
    }

    /**
     * Task 4 复审用的最小教练图：一位带工具、**总是回空白**的专家 + 占位作者。
     *
     * <p>空白产出让「证据就绪」永远为假，取证下限因此会一轮又一轮重派同一个专家——这正是
     * 检查调用预算让位线所需的形状。护栏收紧到可精确控制调用预算。</p>
     *
     * <p>角色卡里点名了工具（与生产角色卡一致），因此脚本模型可以用
     * {@link GraphStubModel#toolCallOnce} 让这个专家走一次完整的工具往返（2 次模型调用）。</p>
     */
    private static String blankExpertYaml(int maxRounds, long maxLlmCalls) {
        return """
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: |
                        Task 4 复审用的占位调度者，只做路由决策。
                      instruction: 决定下一步调用哪个专家，或返回 FINISH。
                      allowed_targets: [t4_blank_expert, t4_author, FINISH]
                    experts:
                      - name: t4_blank_expert
                        description: Task 4 复审用的空白专家
                        system_prompt: |
                          你是 Task 4 复审用的占位专家，只允许调用 KNOWLEDGE_SEARCH，且只回一段空白。
                        output_key: t4_blank_digest
                        tools: [KNOWLEDGE_SEARCH]
                        is_final_author: false

                      - name: t4_author
                        description: Task 4 复审用的占位最终作者
                        system_prompt: |
                          你是 Task 4 复审用的占位最终作者，只产出交付物。
                        output_key: t4_delivery
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: %d
                      maxLlmCalls: %d
                      maxTotalTokens: 60000
                      finalAuthorReserveMillis: 15000
                """.formatted(maxRounds, maxLlmCalls);
    }

    private DrivingAgentToolRegistry drivingTools() {
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, context -> {
                    sleepFactRead();
                    if (optionalToolsFail) {
                        throw new IllegalStateException("档案读取失败（不得回显）");
                    }
                    return new StudentProfileTool.Result(
                            true, "学员档案：科目一模拟记录可用。", LEARNER_NAME);
                }),
                drivingTool(WrongBookTool.NAME, context -> {
                    if (optionalToolsFail) {
                        throw new IllegalStateException("错题本读取失败（不得回显）");
                    }
                    return new WrongBookTool.Result(1, 3, 4,
                            List.of(), Map.of("交通标志", 2), Map.of("判断题", 1));
                }),
                drivingTool(MockExamStatsTool.NAME, context -> {
                    if (statsFail) {
                        throw new IllegalStateException("统计读取失败（不得回显）");
                    }
                    return statsOverride != null ? statsOverride : defaultStats();
                }),
                drivingTool(DrivingKnowledgeTool.NAME, context -> {
                    if (optionalToolsFail) {
                        throw new IllegalStateException("题库读取失败（不得回显）");
                    }
                    // 图内知识检索的真实入参由服务端通道决定，这里把它记下来供断言。
                    knowledgeContexts.add(context);
                    return knowledgeOverride != null ? knowledgeOverride : defaultKnowledge();
                })));
    }

    private static MockExamStatsTool.Stats defaultStats() {
        return new MockExamStatsTool.Stats(1, 2, 86.0, 88, 50.0,
                List.of(84, 88), "上升", List.of(11L),
                List.of("交通标志"), List.of("判断题"));
    }

    private static DrivingKnowledgeTool.Result defaultKnowledge() {
        return new DrivingKnowledgeTool.Result(List.of(new RagSearchItem(
                "question:11", 11L, 1, 2, "交通标志", "题库证据：交通标志共 2 类。",
                Map.of(), 0.92f)));
    }

    private void sleepFactRead() {
        if (factDelayMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(factDelayMillis);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private DrivingAgentTool drivingTool(String name, Function<DrivingAgentToolContext, Object> body) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                invokedTools.add(name);
                return body.apply(context);
            }
        };
    }

    /** 角色事实工具：按目录里的归属返回一份身份一致的 bundle。 */
    private RoleAgentToolRegistry roleTools() {
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        List<RoleAgentTool> tools = owners.entrySet().stream()
                .map(entry -> roleTool(entry.getKey(), entry.getValue()))
                .toList();
        return new RoleAgentToolRegistry(tools);
    }

    private RoleAgentTool roleTool(String name, RoleAgentType owner) {
        return new RoleAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public RoleAgentType owner() {
                return owner;
            }

            @Override
            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                if (roleFactsFail || name.equals(failingRoleTool)) {
                    throw new IllegalStateException("角色事实读取失败（不得回显）");
                }
                // 两份事实行共享同一个 stableId：这正是 Task 10 起会 fail-closed 的形状。
                return new RoleAgentFactBundle(
                        context.analysisType(),
                        List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                                2L, "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, AS_OF)),
                        List.of(),
                        List.of(),
                        List.of(new RoleAgentFactRows.TheoryPracticeRow(
                                2L, "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                                new BigDecimal("50.0"), 5, AS_OF, AS_OF)),
                        List.of(),
                        List.of(),
                        AS_OF);
            }
        };
    }

    /**
     * 内容驱动的离线 stub provider：路由 / 专家 / final-author 重试 / 兼容格式化四种请求各有判别标记。
     */
    static final class GraphStubModel implements ChatModel {

        private static final String FORMATTER_MARKER = "兼容格式化器";
        private static final String RETRY_MARKER = "上一版交付物未通过服务端事实约束";

        private final List<Prompt> prompts = new CopyOnWriteArrayList<>();
        private final java.util.ArrayDeque<String> routeQueue = new java.util.ArrayDeque<>();
        private final java.util.ArrayDeque<String> lockedQueue = new java.util.ArrayDeque<>();
        private String expertText = "";
        private String authorText;
        private String retryText = "";
        private String toolCallName;
        private String toolCallArgs = "{}";
        private boolean toolCallIssued;
        private RuntimeException expertFailure;

        GraphStubModel route(String target) {
            routeQueue.clear();
            routeQueue.add(target);
            return this;
        }

        /** 连续两次路由的目标（第一次给专家，第二次给 final author）。 */
        GraphStubModel routeSequence(String first, String second) {
            routeQueue.clear();
            routeQueue.add(first);
            routeQueue.add(second);
            return this;
        }

        /** 一段显式路由脚本（按调用序回放；用尽后回 FINISH）。 */
        GraphStubModel routes(String... targets) {
            routeQueue.clear();
            routeQueue.addAll(List.of(targets));
            return this;
        }

        /** 让声明了该工具的专家在第一轮里提出一次工具调用（只提一次）。 */
        GraphStubModel toolCallOnce(String toolName, String argsJson) {
            this.toolCallName = toolName;
            this.toolCallArgs = argsJson;
            this.toolCallIssued = false;
            return this;
        }

        GraphStubModel expert(String text) {
            this.expertText = text;
            return this;
        }

        /**
         * final author 单独的输出；未设置时与专家共用 {@link #expert(String)}。
         *
         * <p>「专家回空白、作者正常交付」这种形状（Task 4 复审的调用预算用例）需要两者分开。</p>
         */
        GraphStubModel author(String text) {
            this.authorText = text;
            return this;
        }

        GraphStubModel retry(String text) {
            this.retryText = text;
            return this;
        }

        /**
         * 作者<strong>上锁之后</strong>的路由脚本（按序回放；用尽后回 {@code FINISH}）。
         *
         * <p>交稿后的收敛路由走的是同一个 Supervisor 决策循环，因此它同样可能连给多个非法值、
         * 花满 {@code MAX_ATTEMPTS} 次调用——这条队列就是用来把那种最坏情况摆出来的。</p>
         */
        GraphStubModel lockedRoutes(String... targets) {
            lockedQueue.clear();
            lockedQueue.addAll(List.of(targets));
            return this;
        }

        GraphStubModel failExpert(RuntimeException failure) {
            this.expertFailure = failure;
            return this;
        }

        List<Prompt> prompts() {
            return List.copyOf(prompts);
        }

        /** 真正走 final-author 重试缝的调用次数。 */
        int retryPrompts() {
            return (int) prompts.stream()
                    .filter(prompt -> instructionText(prompt).contains(RETRY_MARKER))
                    .count();
        }

        /** 最后一次重试缝收到的完整提示词（system + user），用于断言重试模板本身。 */
        String lastRetryInstruction() {
            return prompts.stream()
                    .filter(prompt -> instructionText(prompt).contains(RETRY_MARKER))
                    .reduce((first, second) -> second)
                    .map(GraphStubModel::instructionText)
                    .orElseThrow(() -> new AssertionError("本次运行没有走 final-author 重试缝"));
        }

        /** 最后一次重试缝收到的提示词对象（D1：要断言消息结构，而不只是拼起来的文本）。 */
        Prompt lastRetryPrompt() {
            return prompts.stream()
                    .filter(prompt -> instructionText(prompt).contains(RETRY_MARKER))
                    .reduce((first, second) -> second)
                    .orElseThrow(() -> new AssertionError("本次运行没有走 final-author 重试缝"));
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return next(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(next(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder()
                    .model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        private ChatResponse next(Prompt prompt) {
            prompts.add(prompt);
            String system = systemText(prompt);
            String text = instructionText(prompt);
            if (text.contains(FORMATTER_MARKER)) {
                return response("{}");
            }
            if (text.contains(RETRY_MARKER)) {
                return response(retryText);
            }
            if (system.contains("Allowed targets:")) {
                // 每一次路由都意味着"上一个节点跑完了"：把工具往返的标记复位，于是每次派发专家都会
                // 重新走一次 model → tool → model（与生产形状一致）。既有用例只派发一次专家，不受影响
                // （脚本长度为 1 时，第一次调用就消费掉那个标记）。
                toolCallIssued = false;
                boolean locked = (system + "\n" + text).contains("final author is locked");
                String queueTarget = locked
                        ? (lockedQueue.isEmpty() ? "FINISH" : lockedQueue.poll())
                        : (routeQueue.isEmpty() ? "FINISH" : routeQueue.poll());
                return response(decisionJson(queueTarget));
            }
            if (toolCallName != null && !toolCallIssued && system.contains(toolCallName)) {
                toolCallIssued = true;
                return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .content("读取证据")
                        .toolCalls(List.of(new AssistantMessage.ToolCall(
                                "call-1", "function", toolCallName, toolCallArgs)))
                        .build())));
            }
            if (expertFailure != null) {
                throw expertFailure;
            }
            if (authorText != null && system.contains("最终作者")) {
                return response(authorText);
            }
            return response(expertText);
        }

        private static String decisionJson(String target) {
            return "{\"agent\":\"" + target + "\"}";
        }

        static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .findFirst()
                    .orElse("");
        }

        static String userText(Prompt prompt) {
            List<Message> instructions = prompt.getInstructions();
            for (int index = instructions.size() - 1; index >= 0; index--) {
                if (instructions.get(index) instanceof UserMessage userMessage) {
                    return userMessage.getText() == null ? "" : userMessage.getText();
                }
            }
            return "";
        }

        /** 整份提示词文本（system + user）；判别标记可能落在任一消息类型上。 */
        static String instructionText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .map(Message::getText)
                    .filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.joining("\n"));
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
