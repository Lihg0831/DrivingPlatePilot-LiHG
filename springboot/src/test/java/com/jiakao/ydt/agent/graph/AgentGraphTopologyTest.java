package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.role.tool.RoleToolCatalog;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * M1 占位图的可运行性、生产隔离与启动期 fail-fast。
 *
 * <p>这个测试刻意跑在“真实生产装配”的上下文里：真实的 4 个学生工具 + 14 个角色工具
 * Bean（只有它们的外部协作者是 mock）、真实的两个 tool registry、真实的严格 loader 与
 * validator，以及 {@link AgentGraphRegistry} 这个生产 Bean。因此它同时证明两件事：</p>
 * <ol>
 *   <li>“恰好 18 个已注册工具名”是对真实 Spring Bean 成立的，而不是对测试里拼出来的
 *       name 常量集合成立；</li>
 *   <li>§5.2 的 fail-fast 真的挂在生产 Bean 上——坏定义会让上下文启动失败，而不是等到运行时。</li>
 * </ol>
 */
class AgentGraphTopologyTest {

    private static final String PRODUCTION_YAML = "agent-graphs.yml";
    private static final String TEST_YAML = "agent-graphs-test.yml";

    /**
     * 离线脚本（Task 7 之后由 {@link com.jiakao.ydt.agent.graph.runtime.TracedSupervisorEdgeAction}
     * 消费）：route -> 事实占位节点 -> route -> 占位作者 -> route FINISH。
     *
     * <p>三条 route 决策仍然全部来自脚本，证明顺序由模型（这里是 stub）决定而不是编排层的步骤表。</p>
     *
     * <p><b>M4（Task 14）起占位卡片的措辞与工具声明变了，但这段脚本不变</b>：
     * {@code placeholder_fact_expert} 现在声明了真实只读工具 {@code MOCK_EXAM_STATS}，
     * 而本测试的最小上下文<strong>没有装配</strong> {@code GraphToolCallbackFactory}，
     * 因此 {@code AgentGraphBuilder.expertToolCallbacks(...)} 返回空列表、
     * {@code ReactAgent} 一个工具回调都看不到——stub 只回文本时 ReAct 循环不会进入 tool 节点。
     * 那正是本测试关心的东西：拓扑、状态合并与生产隔离，不是工具往返。
     * 完整的 {@code route -> model -> tool -> model -> route -> model(author) -> FINISH -> finalize -> formatter}
     * 由 {@link PlaceholderGraphAcceptanceTest} 在真实工具装配上逐字断言。</p>
     */
    private static final String[] PLACEHOLDER_SCRIPT = {
            "{\"agent\":\"placeholder_fact_expert\"}",
            "占位事实输出：仅用于验证编排，不产出业务结论。",
            "{\"agent\":\"placeholder_author\"}",
            "占位交付物：仅用于验证编排，不产出业务结论。",
            "{\"agent\":\"FINISH\"}"
    };

    @Test
    void placeholderExistsOnlyInTestRegistryAndProductionContainsFourGraphs() {
        AgentGraphRegistry testRegistry = testRegistry();
        AgentGraphRegistry productionRegistry = productionRegistry();

        assertThat(testRegistry.ids()).contains("placeholder_graph");
        assertThat(productionRegistry.ids()).containsExactlyInAnyOrder(
                "student_driving_graph", "coach_teaching_graph",
                "school_operation_graph", "admin_governance_graph");
        assertThat(productionRegistry.ids()).doesNotContain("placeholder_graph");
    }

    @Test
    void placeholderRunsTwoExpertsAndEmitsTheTrajectorySkeleton() {
        AgentGraphRegistry testRegistry = testRegistry();

        AgentGraphResult result = testRegistry.run("placeholder_graph", studentUser(42L), "verify graph");

        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains("route", "model", "finalize");
        assertThat(result.orchestration().finalAuthor()).isEqualTo("placeholder_author");
    }

    @Test
    void placeholderRunRecordsTheWholeOfflineScriptWithContinuousSequenceNumbers() {
        AgentGraphRegistry testRegistry = testRegistry();

        AgentGraphResult result = testRegistry.run("placeholder_graph", studentUser(42L), "verify graph");

        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .containsExactly("route", "model", "route", "model", "route", "finalize");
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::seq)
                .containsExactly(0, 1, 2, 3, 4, 5);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::agent)
                .containsExactly("placeholder_supervisor", "placeholder_fact_expert",
                        "placeholder_supervisor", "placeholder_author",
                        "placeholder_supervisor", "placeholder_author");
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::model)
                .containsOnly(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        assertThat(result.trajectory()).allSatisfy(event -> assertThat(event.inputHash()).hasSize(64));
        assertThat(result.trajectory()).allSatisfy(event -> assertThat(event.summary()).isNotNull());

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.delivery()).contains("占位交付物");
        assertThat(result.orchestration().graphId()).isEqualTo("placeholder_graph");
        assertThat(result.orchestration().turns()).isEqualTo(3);
        assertThat(result.orchestration().llmCallCount())
                .as("每一次模型调用都计数：3 次路由 + 2 次专家（§6.5），不是每个 Supervisor 入口只记 1")
                .isEqualTo(5);
        assertThat(result.orchestration().guardrailTripped())
                .as("Task 9 起，护栏字段是护栏名而不是布尔：未触发时为空串")
                .isEmpty();
        assertThat(result.orchestration().degraded()).isFalse();
    }

    @Test
    void productionGraphsAreValidatedAtStartupAgainstTheRealSpringToolBeans() {
        graphContext(new ClassPathResource(PRODUCTION_YAML), mock(ChatModel.class)).run(context -> {
            assertThat(startupFailure(context)).isNull();

            // 真实 Spring 装配：6 个学生只读工具（含全量画像扩展 2 项）+ 14 个目录驱动角色工具 = 20 个注册名。
            assertThat(context.getBean(DrivingAgentToolRegistry.class).names())
                    .hasSize(6)
                    .containsExactlyInAnyOrder(
                            "STUDENT_PROFILE",
                            "MOCK_EXAM_STATS",
                            "WRONG_BOOK",
                            "KNOWLEDGE_SEARCH",
                            "STUDENT_QUESTION_ACTIONS",
                            "STUDENT_PROGRESS");
            assertThat(context.getBean(RoleAgentToolRegistry.class).names())
                    .hasSize(14)
                    .containsExactlyInAnyOrderElementsOf(RoleToolCatalog.names());
            assertThat(context.getBean(AgentGraphRegistry.class).ids()).containsExactlyInAnyOrder(
                    "student_driving_graph", "coach_teaching_graph",
                    "school_operation_graph", "admin_governance_graph");
        });
    }

    @Test
    void invalidGraphDefinitionFailsApplicationStartupWithTheValidatorMessage() {
        Resource broken = yamlWith("is_final_author: false", "is_final_author: true");

        graphContext(broken, mock(ChatModel.class)).run(context -> {
            Throwable failure = startupFailure(context);
            assertThat(failure).as("坏定义必须在启动期失败，而不是运行时跳过").isNotNull();
            assertThat(causeChainMessages(failure))
                    .anySatisfy(message -> assertThat(message)
                            .contains("placeholder_graph")
                            .contains("graphs[].experts[].is_final_author"));
        });
    }

    @Test
    void invalidYamlKeyFailsApplicationStartupBeforeAnyGraphIsBuilt() {
        Resource broken = yamlWith("output_key: placeholder_delivery", "outputKey: placeholder_delivery");

        graphContext(broken, mock(ChatModel.class)).run(context -> {
            Throwable failure = startupFailure(context);
            assertThat(failure).isNotNull();
            assertThat(causeChainMessages(failure))
                    .anySatisfy(message -> assertThat(message).contains("outputKey"));
        });
    }

    @Test
    void runningAStudentGraphWithAnotherRoleIsRefusedBeforeAnyModelCall() {
        ScriptedChatModel model = scriptedModel();
        AgentGraphRegistry testRegistry = registryFrom(new ClassPathResource(TEST_YAML), model);

        assertThatThrownBy(() -> testRegistry.run("placeholder_graph", coachUser(42L), "verify graph"))
                .isInstanceOf(BusinessException.class);
        assertThat(model.prompts()).as("身份校验必须在任何模型调用之前完成").isEmpty();
    }

    @Test
    void placeholderRouteDecisionsAreAppendedToTheStateChannel() {
        OverAllState state = runPlaceholderGraphDirectly();

        assertThat(state.<List<String>>value(AgentGraphStateKeys.DECISIONS, List.of()))
                .containsExactly("placeholder_fact_expert", "placeholder_author", "FINISH");
    }

    @Test
    void inStateCountersSurviveTheFrameworkStateCloneAsIntegers() {
        OverAllState state = runPlaceholderGraphDirectly();

        // 框架的 Jackson 状态克隆把装箱 Long 变成 ArrayList["java.lang.Long", n]，
        // 因此运行内计数器必须是 Integer：写成 0L 会在这里立刻暴露。
        assertThat(state.value(AgentGraphStateKeys.TOTAL_TOKENS).orElseThrow()).isInstanceOf(Integer.class);
        assertThat(state.value(AgentGraphStateKeys.TURN).orElseThrow()).isInstanceOf(Integer.class);
        assertThat(state.value(AgentGraphStateKeys.LLM_CALL_COUNT).orElseThrow()).isInstanceOf(Integer.class);
        // Task 9 关闭了“token 护栏读一个恒为 0 的键”这个缺口：现在每次 route/model 步骤
        // 都会把 recorder 的真实总数（provider + estimate）写进这个键。
        assertThat(state.value(AgentGraphStateKeys.TOTAL_TOKENS, -1))
                .as("total_tokens 有了真实写入者，不再恒为 0")
                .isInstanceOf(Integer.class)
                .isNotEqualTo(0);
    }

    @Test
    void placeholderRoutingFailureDegradesAndRedactsSensitiveModelEchoes() {
        // 生产路由器对同一个非法回复最多追问两次（共 3 次模型调用），因此脚本要给足 3 条。
        //
        // 2026-09-20（§5-W3）：取证下限生效时（零证据、且仍有带工具的专家没产出），重试耗尽不再抛
        // GraphRoutingException，而是兜底派发那个专家。因此本用例先让占位事实专家真的产出一次证据
        // ——证据就绪之后下限退场，连续三次非法路由仍然必须让这次运行以 routing 降级收场。
        //
        // 2026-09-20 R19/R20：轮次将尽或调用预算将尽时反饿死触发成立，非法路由同样改为兜底到作者；
        // 占位 fixture 是 maxRounds=3 / maxLlmCalls=8，第 2 轮就同时踩到两条让位线——那条路径由
        // SupervisorRoutingContractTest 与 theAuthorStillDeliversWhenTheBlankExpertWouldEatTheCallBudget
        // 覆盖。本用例要证明的是「路由闭集失败必须显式降级」，因此把轮次与调用预算都放宽到让位线以上。
        String illegalReply = "请联系 13800138000 或 teacher@example.com 获取路由目标";
        ScriptedChatModel model = new ScriptedChatModel(
                PLACEHOLDER_SCRIPT[0], PLACEHOLDER_SCRIPT[1],
                illegalReply, illegalReply, illegalReply);
        AgentGraphRegistry testRegistry = registryFrom(
                yamlWithAll(new String[]{"maxRounds: 3", "maxRounds: 8"},
                        new String[]{"maxLlmCalls: 8", "maxLlmCalls: 24"}), model);

        // Task 9：路由失败不再抛给调用方，而是映射成显式 DEGRADED 结果（§12.2）。
        AgentGraphResult result = testRegistry.run("placeholder_graph", studentUser(42L), "verify graph");

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().degradedReason())
                .as("降级原因必须说明是路由闭集失败")
                // 用户 2026-09-20：原因文案改成纯中文口语说法（旧文案以英文 "Supervisor" 开头）。
                .contains("调度未能在候选节点里给出合法目标");
        assertThat(result.orchestration().guardrailTripped())
                .as("§12.2：每条降级出口的 guardrailTripped 都非空，路由失败归为 routing")
                .isEqualTo("routing");
        // 脱敏本身由 SupervisorRoutingContractTest 在端口层逐字断言（异常信息里出现 [已隐藏]）；
        // 结果层的要求是“一个敏感字符都不出现”。
        assertThat(result.delivery() + " | " + result.orchestration().degradedReason() + " | "
                + result.trajectory().stream().map(AgentTrajectoryEvent::summary).toList())
                .as("降级结果与轨迹都不得回显模型输出里的敏感值")
                .doesNotContain("13800138000")
                .doesNotContain("teacher@example.com");
    }

    // ------------------------------------------------------------------
    // production wiring under test
    // ------------------------------------------------------------------

    /**
     * The real production wiring: strict loader + validator + registry bean, with the real
     * tool beans coming from a component scan of the two tool packages (only their external
     * collaborators are mocks, so the tool beans themselves stay real).
     */
    private static ApplicationContextRunner graphContext(Resource yaml, ChatModel nativeModel) {
        return new ApplicationContextRunner()
                .withUserConfiguration(AgentGraphModelConfiguration.class, RealToolBeansConfiguration.class,
                        AiAgentProperties.class, StudentAgentScopeResolver.class, AgentGraphRegistry.class)
                .withBean(GraphTestContext.GRAPH_YAML_RESOURCE_BEAN, Resource.class, () -> yaml)
                .withBean("dashScopeChatModel", ChatModel.class, () -> nativeModel);
    }

    private AgentGraphRegistry testRegistry() {
        return registryFrom(new ClassPathResource(TEST_YAML), scriptedModel());
    }

    private AgentGraphRegistry productionRegistry() {
        return registryFrom(new ClassPathResource(PRODUCTION_YAML), mock(ChatModel.class));
    }

    private static AgentGraphRegistry registryFrom(Resource yaml, ChatModel nativeModel) {
        AtomicReference<AgentGraphRegistry> holder = new AtomicReference<>();
        graphContext(yaml, nativeModel).run(context -> {
            assertThat(startupFailure(context)).isNull();
            holder.set(context.getBean(AgentGraphRegistry.class));
        });
        return holder.get();
    }

    private static ScriptedChatModel scriptedModel() {
        return new ScriptedChatModel(PLACEHOLDER_SCRIPT);
    }

    private static Throwable startupFailure(AssertableApplicationContext context) {
        return context.getStartupFailure();
    }

    private static List<String> causeChainMessages(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            messages.add(String.valueOf(current.getMessage()));
        }
        return messages;
    }

    private static Resource yaml(String text) {
        return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 从真实 fixture 派生非法变体：先断言原键存在，再替换，避免出现第二份“逐字一致”的
     * YAML 副本在 fixture 改名后继续验证过期文本。
     */
    private static Resource yamlWith(String original, String replacement) {
        String fixture = fixtureYaml();
        assertThat(fixture).as("负例必须建立在真实 fixture 的键上: %s", original).contains(original);
        return yaml(fixture.replace(original, replacement));
    }

    /**
     * 同 {@link #yamlWith} 的纪律，但允许多处替换（例如同时放宽轮次与调用预算）。
     *
     * @param replacements 每项是 {@code {原文, 替换}}；原文必须逐字出现在真实 fixture 里
     */
    private static Resource yamlWithAll(String[]... replacements) {
        String fixture = fixtureYaml();
        for (String[] pair : replacements) {
            assertThat(fixture).as("负例必须建立在真实 fixture 的键上: %s", pair[0]).contains(pair[0]);
            fixture = fixture.replace(pair[0], pair[1]);
        }
        return yaml(fixture);
    }

    private static String fixtureYaml() {
        try (InputStream input = new ClassPathResource(TEST_YAML).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            throw new IllegalStateException("无法读取测试图注册表 " + TEST_YAML, ex);
        }
    }

    /**
     * 直接走生产构建路径（loader + {@link AgentGraphBuilder} + 状态工厂 + TracedChatModel）
     * 跑一次占位图并返回最终状态，用来读回 append 通道与计数器。
     */
    private static OverAllState runPlaceholderGraphDirectly() {
        AgentGraphDefinition definition = new AgentGraphConfigurationLoader(new ClassPathResource(TEST_YAML))
                .load().get(0);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode());
        TracedChatModel traced = new TracedChatModel(scriptedModel(),
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        CompiledGraph graph;
        try {
            graph = new AgentGraphBuilder(definition, traced, recorder).build();
        }
        catch (GraphStateException ex) {
            throw new IllegalStateException("占位图编译失败", ex);
        }
        return graph.invoke(AgentGraphStateFactory.initialState("verify graph", "placeholder_delivery"))
                .orElseThrow(() -> new IllegalStateException("占位图未返回最终状态"));
    }

    private static SecurityUser studentUser(Long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    private static SecurityUser coachUser(Long id) {
        return new SecurityUser(id, "coach", "", "COACH", 11L, true);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(basePackages = {"com.jiakao.ydt.agent.tool", "com.jiakao.ydt.agent.role.tool"})
    static class RealToolBeansConfiguration {

        @Bean
        RoleAgentFactMapper roleAgentFactMapper() {
            return mock(RoleAgentFactMapper.class);
        }

        @Bean
        RoleAgentFactReader roleAgentFactReader(RoleAgentFactMapper mapper) {
            return new RoleAgentFactReader(mapper);
        }

        @Bean
        RagSearchService ragSearchService() {
            return mock(RagSearchService.class);
        }

        @Bean
        QuestionQueryService questionQueryService() {
            return mock(QuestionQueryService.class);
        }

        @Bean
        BizMockExamMapper bizMockExamMapper() {
            return mock(BizMockExamMapper.class);
        }

        @Bean
        BizWrongBookMapper bizWrongBookMapper() {
            return mock(BizWrongBookMapper.class);
        }

        @Bean
        AiRoleContextService aiRoleContextService() {
            return mock(AiRoleContextService.class);
        }

        @Bean
        BizQuestionActionMapper bizQuestionActionMapper() {
            return mock(BizQuestionActionMapper.class);
        }

        @Bean
        SysStudentMapper sysStudentMapper() {
            return mock(SysStudentMapper.class);
        }

        @Bean
        BizExamRegistrationMapper bizExamRegistrationMapper() {
            return mock(BizExamRegistrationMapper.class);
        }

        @Bean
        BizExamVenueMapper bizExamVenueMapper() {
            return mock(BizExamVenueMapper.class);
        }

        @Bean
        BizAppointmentMapper bizAppointmentMapper() {
            return mock(BizAppointmentMapper.class);
        }

        @Bean
        BizTrainingMapper bizTrainingMapper() {
            return mock(BizTrainingMapper.class);
        }
    }

    /**
     * Deterministic offline stand-in for the pinned DashScope model: it replays a fixed
     * script in call order and never touches the network. {@code call} serves the
     * supervisor route action, {@code stream} serves the framework's ReactAgent expert
     * nodes (which stream by default).
     */
    static final class ScriptedChatModel implements ChatModel {

        private final Deque<String> replies;
        private final List<String> prompts = new ArrayList<>();

        ScriptedChatModel(String... replies) {
            this.replies = new ArrayDeque<>(List.of(replies));
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return response(next(prompt));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(response(next(prompt)));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        List<String> prompts() {
            return List.copyOf(prompts);
        }

        private String next(Prompt prompt) {
            prompts.add(String.valueOf(prompt.getInstructions()));
            if (replies.isEmpty()) {
                throw new IllegalStateException("placeholder 脚本已耗尽，但图谱仍要求第 "
                        + (prompts.size()) + " 次模型调用");
            }
            return replies.poll();
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
