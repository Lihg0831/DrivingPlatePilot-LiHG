package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.ai.AiRoleContextService;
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
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 生产图“真的在调模型”的参与度合同（设计 §6.5，计划 Step 5）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>每一次决策（{@code route}）、每一次专家动作（{@code model}）、每一次工具执行
 *       （{@code tool}）与 final author（{@code model} + {@code finalize}）
 *       都产生模型/轨迹事件，且模型调用次数与这些事件一一对应——专家没有被短路成固定脚本；</li>
 *   <li>正常路径<strong>没有固定专家顺序</strong>：换掉同一个 stub provider 的决策顺序，
 *       图的实际执行顺序随之改变，证明顺序来自模型而不是编排层的步骤表；
 *       <strong>但取证下限（2026-09-20，§5-W3）要求零证据时不得派发 final author</strong>，
 *       因此「模型先选作者」的脚本会被改成「先取证、再交稿」——顺序仍然由模型决定，
 *       专家与作者之间多出来的那次取证由下限保证；</li>
 *   <li>stub provider 抛异常时异常直接向上冒泡，<strong>不会</strong>被旧 Planner/Executor/Replanner
 *       接住重试：轨迹里只出现图运行时自己的事件类型，且异常之后不再有任何模型调用；</li>
 *   <li>最终交付物只从 YAML 声明的 final author output key（{@code student_study_plan}）读取。</li>
 * </ol>
 *
 * <p>这里的装配是生产路径：真实 YAML、严格 loader/validator、真实 18 个工具 Bean（只有外部协作者
 * 是 mock）、真实 {@link GraphToolCallbackFactory}。因此专家工具调用走的是 Task 6 的四道门，
 * 而不是测试自造的旁路。</p>
 */
class LlmParticipationTest {

    private static final String GRAPH_YAML = "agent-graphs.yml";
    private static final String STUDENT_GRAPH = "student_driving_graph";
    private static final String STUDY_PLAN_KEY = "student_study_plan";

    private static final List<String> GRAPH_RUNTIME_EVENTS =
            List.of(AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL,
                    AgentTrajectoryEvent.TOOL, AgentTrajectoryEvent.FINALIZE);

    @Test
    void everyDecisionExpertActionAndFinalAuthorProducesAModelEvent() {
        DispatcherModel model = new DispatcherModel();

        AgentGraphResult result = run(model);

        assertThat(model.callCount())
                .as("route 3 次（先补档案 → 交付 → FINISH）+ 档案专家 ReAct 2 次 + final author 1 次")
                .isEqualTo(6);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .containsExactly(AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.TOOL, AgentTrajectoryEvent.MODEL, AgentTrajectoryEvent.ROUTE,
                        AgentTrajectoryEvent.MODEL, AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.FINALIZE);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::agent)
                .containsExactly("student_supervisor", "student_profile_expert", "STUDENT_PROFILE",
                        "student_profile_expert", "student_supervisor", "study_plan_author",
                        "student_supervisor", "study_plan_author");
        assertThat(result.trajectory()).filteredOn(event -> !AgentTrajectoryEvent.TOOL.equals(event.event()))
                .allSatisfy(event -> assertThat(event.model())
                        .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("轨迹里只能出现图运行时自己的事件类型")
                .isSubsetOf(GRAPH_RUNTIME_EVENTS);
        // §11.2：真实工具路径的事件必须带结构化 toolCalls 与本次运行的 pinned 模型名。
        AgentTrajectoryEvent toolEvent = result.trajectory().stream()
                .filter(event -> AgentTrajectoryEvent.TOOL.equals(event.event()))
                .findFirst()
                .orElseThrow();
        assertThat(toolEvent.model())
                .as("tool 事件的 model 是本次运行的 qwen-plus，不是 null")
                .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        assertThat(toolEvent.toolCalls()).hasSize(1);
        assertThat(toolEvent.toolCalls().get(0).name()).isEqualTo("STUDENT_PROFILE");
        assertThat(toolEvent.toolCalls().get(0).ok()).isTrue();
        assertThat(toolEvent.toolCalls().get(0).argsHash()).hasSize(64);
        assertThat(toolEvent.usageSource())
                .as("工具事件不调用模型：usageSource 为空串")
                .isEmpty();
        assertThat(result.delivery()).contains("学员学习计划");
        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.orchestration().finalAuthor()).isEqualTo("study_plan_author");
        // Important 6：llm_call_count 必须等于<真正的>模型调用次数——包括档案专家在 ReAct
        // 循环里为了取工具而额外发起的那一轮。此前只在节点入口记一笔，这里会少 1。
        assertThat(result.orchestration().llmCallCount())
                .as("每一次真实模型调用都计数（含 ReAct 循环内的工具轮）")
                .isEqualTo(model.callCount())
                .isGreaterThan(5);
        assertThat(result.orchestration().turns())
                .as("轮次数与模型调用数是两个不同的口径")
                .isEqualTo(3);
        assertThat(result.orchestration().guardrailTripped())
                .as("正常路径的 guardrailTripped 为空串")
                .isEmpty();
    }

    @Test
    void theExpertOrderComesFromTheModelNotFromAFixedStepTable() {
        // 同一个 provider，只换决策序列：先跑错题本专家（不是默认计划里的第一位档案专家），
        // 再让 final author 交付。执行顺序随模型决策改变，证明它来自模型而不是编排层的步骤表。
        //
        // 2026-09-20 §5-W3 起，「直接选 final author、一个专家都不跑」不再是合法路径：
        // 零证据时作者被移出闭集。因此这里改用另一个专家来证明同一条不变式。
        DispatcherModel model = new DispatcherModel().decisions("wrongbook_expert", "study_plan_author");

        AgentGraphResult result = run(model);

        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("模型先选错题本专家、再选作者：两者之间没有编排层插入的固定步骤")
                .containsExactly(AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.FINALIZE);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::agent)
                .containsExactly("student_supervisor", "wrongbook_expert",
                        "student_supervisor", "study_plan_author",
                        "student_supervisor", "study_plan_author");
        assertThat(model.callCount()).isEqualTo(5);
        assertThat(result.delivery()).contains("通用练习计划");
    }

    @Test
    void anExpertOnlyProviderFailureDegradesTheRunInsteadOfWritingTheSentinelIntoTheOutputKey() {
        // 只有专家轮次失败：路由（第 1 次调用）是正常的。
        // 框架会把 provider 异常吞成 AssistantMessage("Exception: …")——专家节点必须把它重新变成异常，
        // 否则 output key（以及后续 known_outputs、最终交付物）里会出现 "Exception: "。
        DispatcherModel model = new DispatcherModel()
                .failOnTurn(DispatcherModel.CallKind.EXPERT, new IllegalStateException("expert provider exploded"));

        // Task 9：provider 失败不再抛给调用方，而是映射成显式的 DEGRADED 结果（§12.2）。
        AgentGraphResult result = run(model);

        assertThat(result.status())
                .as("provider 失败必须以显式 DEGRADED 收场")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.delivery())
                .as("降级交付物非空且写明原因")
                .isNotBlank()
                // 用户 2026-09-20：降级文案里的分类名与原因都改成纯中文
                //（旧断言认的是英文分类值 "provider"；契约值仍可从 guardrailTripped 读到）。
                .contains("模型服务异常")
                .contains("模型服务调用失败");
        assertThat(result.orchestration().degraded()).isTrue();
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("降级出口也必须留下 finalize 轨迹")
                .contains(AgentTrajectoryEvent.FINALIZE);
        assertThat(result.trajectory())
                .as("被吞的 provider 失败绝不能作为交付物落进轨迹")
                .noneSatisfy(event -> assertThat(String.valueOf(event.summary()))
                        .contains("Exception: "));
        assertThat(model.callCount())
                .as("专家轮次失败后图必须停止：不再有第 3 次路由决策（旧行为会继续跑路由）")
                .isEqualTo(2);
        assertThat(legacyPlanExecuteReplanOccurred(result))
                .as("轨迹里不得出现旧编排的 Planner/Executor/Replanner 步骤标记")
                .isFalse();
    }

    @Test
    void aFinalAuthorProviderFailureNeverBecomesTheDelivery() {
        // 先让档案专家取证（取证下限要求零证据时不得派发作者），第 2 次专家轮次（final author）失败。
        DispatcherModel model = new DispatcherModel()
                .decisions("student_profile_expert", "study_plan_author")
                .failOnExpertCall(2, new IllegalStateException("author provider exploded"));

        AgentGraphResult result = run(model);

        assertThat(result.status())
                .as("最终作者的 provider 失败必须让整次运行以显式 DEGRADED 收场，"
                        + "交付物键不得被写成 'Exception: …' 并上锁")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().finalAuthor()).isEqualTo("study_plan_author");
        assertThat(result.delivery())
                .as("降级交付物非空，且不是 provider 的哨兵文本")
                .isNotBlank()
                .doesNotContain("Exception: ")
                .doesNotContain("author provider exploded");
        assertThat(model.callCount())
                .as("交付物生成失败后不得继续推进编排（2 次路由 + 1 次取证专家 + 1 次作者轮次）")
                .isEqualTo(4);
        assertThat(legacyPlanExecuteReplanOccurred(result))
                .as("轨迹里不得出现旧编排的 Planner/Executor/Replanner 步骤标记")
                .isFalse();
    }

    @Test
    void aSwallowedProviderFailureLeavesNoSentinelTextInTheRecordedTrajectory() {
        // 直接建图并注入 recorder，就能在失败后检查“已经落盘的东西”里有没有哨兵文本。
        DispatcherModel model = new DispatcherModel()
                .failOnTurn(DispatcherModel.CallKind.EXPERT, new IllegalStateException("expert provider exploded"));
        AgentGraphDefinition definition = new AgentGraphConfigurationLoader(
                new ClassPathResource(GRAPH_YAML)).load().stream()
                .filter(graph -> STUDENT_GRAPH.equals(graph.graphId()))
                .findFirst()
                .orElseThrow();
        AgentTrajectoryRecorder recorder =
                new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode());
        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        Throwable failure = catchThrowable(() -> {
            CompiledGraph graph = new AgentGraphBuilder(definition, traced, recorder)
                    .withContextBudget(8, 8_000)
                    .build();
            graph.invoke(AgentGraphStateFactory.initialState("制定学习计划", STUDY_PLAN_KEY));
        });

        assertThat(failure).isNotNull();
        assertThat(recorder.events())
                .as("被吞的 provider 失败不得作为 model/finalize 事件落进轨迹")
                .noneSatisfy(event -> assertThat(String.valueOf(event.summary()))
                        .contains("Exception: "));
        assertThat(recorder.events()).extracting(AgentTrajectoryEvent::event)
                .as("交付物从未生成，因此不允许出现 finalize 事件")
                .doesNotContain(AgentTrajectoryEvent.FINALIZE);
    }

    @Test
    void theFinalOutputKeyIsReadFromTheYamlDeclaredFinalAuthorKey() {
        DispatcherModel model = new DispatcherModel().plan("study_plan_author");

        AgentGraphResult result = run(model);

        assertThat(result.delivery()).isEqualTo("学员学习计划：数据不足，仅给出通用练习计划。");
        assertThat(result.trajectory()).last()
                .extracting(AgentTrajectoryEvent::event).isEqualTo(AgentTrajectoryEvent.FINALIZE);
        assertThat(result.trajectory().stream()
                .filter(event -> AgentTrajectoryEvent.MODEL.equals(event.event()))
                .allMatch(event -> event.outputChars() > 0))
                .as("每个专家/final author 的 model 事件都必须带真实的输出字符数")
                .isTrue();
        assertThat(STUDY_PLAN_KEY).isEqualTo("student_study_plan");
    }

    @Test
    void routingPromptsCarryTheYamlSupervisorSystemPromptAndTheTaskUserMessage() {
        DispatcherModel model = new DispatcherModel().plan("study_plan_author");

        run(model);

        List<Message> firstCall = model.prompt(0).getInstructions();
        assertThat(firstCall.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(firstCall.get(0).getText())
                .contains("只做路由决策")
                .contains("Allowed targets:");
        assertThat(firstCall.get(1)).isInstanceOf(UserMessage.class);
        assertThat(firstCall.get(1).getText()).contains("制定学习计划");
    }

    // ------------------------------------------------------------------
    // production wiring under test
    // ------------------------------------------------------------------

    /**
     * 生产装配 + 离线 stub provider 的组合。
     *
     * <p>stub 注册在 auto-configured 原生模型的位置（{@code dashScopeChatModel}），再由
     * {@link AgentGraphModelConfiguration} 包装成唯一的 {@link TracedChatModel}，
     * 因此图链路解析到的就是脚本模型，且永远不产生 DashScope 流量。</p>
     */
    private static AgentGraphResult run(ChatModel stub) {
        AtomicReference<AgentGraphRegistry> holder = new AtomicReference<>();
        new ApplicationContextRunner()
                .withUserConfiguration(AgentGraphModelConfiguration.class,
                        AiAgentProperties.class, RealToolBeansConfiguration.class)
                .withBean("dashScopeChatModel", ChatModel.class, () -> stub)
                .run(context -> {
                    ChatModel graphModel = context.getBean(ChatModel.class);
                    assertThat(graphModel).isInstanceOf(TracedChatModel.class);
                    holder.set(newRegistry(context, (TracedChatModel) graphModel));
                });
        return holder.get().run(STUDENT_GRAPH, studentUser(42L), "制定学习计划");
    }

    private static AgentGraphRegistry newRegistry(ApplicationContext context, TracedChatModel graphModel) {
        DrivingAgentToolRegistry drivingTools = context.getBean(DrivingAgentToolRegistry.class);
        RoleAgentToolRegistry roleTools = context.getBean(RoleAgentToolRegistry.class);
        AiAgentProperties properties = context.getBean(AiAgentProperties.class);
        GraphToolCallbackFactory factory = new GraphToolCallbackFactory(drivingTools, roleTools,
                Jackson2ObjectMapperBuilder.json().build());
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource(GRAPH_YAML)),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                graphModel,
                new StudentAgentScopeResolver(),
                null,
                factory);
    }

    private static SecurityUser studentUser(Long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    private static List<String> causeChain(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current.getMessage() != null) {
                messages.add(current.getMessage());
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return messages;
    }

    private static String route(String target) {
        return "{\"agent\":\"" + target + "\"}";
    }

    private static AssistantMessage profileToolCall() {
        return AssistantMessage.builder()
                .content("读取学员档案")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function",
                        StudentProfileTool.NAME, "{}")))
                .build();
    }

    /**
     * 旧编排的步骤标记；图链路不允许出现它们。
     *
     * <p>M3 之前旧 Planner/Executor/Replanner 仍在代码库里，但图链路<strong>没有任何</strong>
     * 指向它们的依赖，所以它们的步骤标记只可能出现在“异常被旧编排接住重试”的情形。
     * Task 9 起 provider 失败不再抛给调用方，这条断言改为对轨迹文本做同一份检查
     * （更严格：连轨迹里都不允许出现旧编排标记）。</p>
     */
    private static boolean legacyPlanExecuteReplanOccurred(AgentGraphResult result) {
        return result.trajectory().stream()
                .map(AgentTrajectoryEvent::summary)
                .anyMatch(message -> message.contains("[Planner]") || message.contains("[Executor]")
                        || message.contains("[Replanner]") || message.contains("role.planner")
                        || message.contains("role.executor") || message.contains("role.replanner"));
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
            AiRoleContextService service = mock(AiRoleContextService.class);
            when(service.resolveProfile(any())).thenReturn(new AiRoleContextService.RoleContext(
                    "STUDENT", true, "学员档案：科目一模拟 3 次，最近 88 分。", true));
            return service;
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
     * 离线、确定性、<strong>内容驱动</strong>的 stub provider。
     *
     * <p>它按请求内容（system message）分派：带 {@code Allowed targets:} 的是 Supervisor 路由请求，
     * 其余是某个专家的 ReAct 轮次。调用计划由调用序号的显式状态机驱动，不做任何
     * “从提示词里猜证据”的启发式判断，因此断言的是“图如何调用模型”，而不是“脚本恰好对上号”。</p>
     *
     * <p>失败注入也按<em>轮次种类</em>（{@link CallKind}）而不是调用序号：只有专家轮次抛异常时，
     * 路由仍然正常工作，才能证明失败来自被框架吞掉的那条路径。</p>
     */
    static final class DispatcherModel implements ChatModel {

        /** 一次 stub 调用的种类：Supervisor 路由 vs 专家 ReAct 轮次。 */
        enum CallKind {
            ROUTE, EXPERT
        }

        private static final int MAX_SCRIPTED_CALLS = 12;

        private final List<Prompt> prompts = new ArrayList<>();
        /**
         * 固定决策序列：非空时路由决策按它逐条回放（用尽后重复最后一条），
         * 用于证明顺序由模型决定。空表示默认计划（见 {@link #nextTarget}）。
         */
        private final List<String> plannedDecisions;
        private int planCursor;
        private int routeDecisions;
        private boolean profileToolRequested;
        private CallKind failingKind;
        private int failingExpertCall;
        private int expertCalls;
        private RuntimeException failure;

        /** 默认计划：先补一次学员档案事实 → final author 交付 → FINISH。 */
        DispatcherModel() {
            this(List.of());
        }

        DispatcherModel(List<String> plannedDecisions) {
            this.plannedDecisions = List.copyOf(plannedDecisions);
        }

        DispatcherModel plan(String expert) {
            return new DispatcherModel(List.of(expert));
        }

        /** 一段显式路由决策序列（用尽后重复最后一条）。 */
        DispatcherModel decisions(String first, String... more) {
            List<String> sequence = new ArrayList<>();
            sequence.add(first);
            sequence.addAll(List.of(more));
            return new DispatcherModel(sequence);
        }

        /** 只让指定种类的轮次失败（专家轮次指任意一次）。 */
        DispatcherModel failOnTurn(CallKind kind, RuntimeException failure) {
            this.failingKind = kind;
            this.failure = failure;
            return this;
        }

        /**
         * 只让第 {@code ordinal} 次专家轮次失败（1 起数）；路由轮次不受影响。
         *
         * <p>用于「前面的专家取证成功、真正的 final author 轮次才失败」这种形状。</p>
         */
        DispatcherModel failOnExpertCall(int ordinal, RuntimeException failure) {
            this.failingKind = CallKind.EXPERT;
            this.failingExpertCall = ordinal;
            this.failure = failure;
            return this;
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
            return null;
        }

        int callCount() {
            return prompts.size();
        }

        Prompt prompt(int index) {
            return prompts.get(index);
        }

        private ChatResponse next(Prompt prompt) {
            prompts.add(prompt);
            if (prompts.size() > MAX_SCRIPTED_CALLS) {
                throw new IllegalStateException("图没有收敛：stub provider 已服务 "
                        + prompts.size() + " 次调用（正常路径远小于该值）");
            }
            String system = systemMessage(prompt);
            boolean route = system.contains("Allowed targets:");
            if (!route) {
                expertCalls++;
            }
            if (failure != null && failingKind == (route ? CallKind.ROUTE : CallKind.EXPERT)
                    && (route || failingExpertCall <= 0 || expertCalls == failingExpertCall)) {
                // 抛出点就在 provider 里：框架随后会把它吞成 "Exception: …"，这正是要被重新暴露的失败。
                throw failure;
            }
            if (route) {
                return response(route(nextTarget(system)));
            }
            return expertTurn(system);
        }

        /**
         * 专家轮次：声明了学生档案工具的卡片先要一次工具，工具结果回来后给出最终事实；
         * final author 直接产出交付物。
         */
        private ChatResponse expertTurn(String system) {
            if (plannedDecisions.isEmpty() && !profileToolRequested && system.contains("STUDENT_PROFILE")) {
                profileToolRequested = true;
                return new ChatResponse(List.of(new Generation(profileToolCall())));
            }
            if (system.contains("最终作者")) {
                return response("学员学习计划：数据不足，仅给出通用练习计划。");
            }
            return response("学员档案事实：科目一模拟 3 次，最近 88 分。");
        }

        /**
         * 路由决策：默认计划先补档案事实、再让 final author 交付、交付物上锁后 FINISH；
         * {@code plannedDecisions} 非空时按它逐条回放（用尽后重复最后一条），上锁后一律 FINISH。
         */
        private String nextTarget(String system) {
            String user = userText(prompt(prompts.size() - 1));
            boolean locked = system.contains("final author is locked") || user.contains("final author is locked");
            if (plannedDecisions.isEmpty()) {
                if (locked) {
                    return "FINISH";
                }
                return switch (routeDecisions++) {
                    case 0 -> "student_profile_expert";
                    case 1 -> "study_plan_author";
                    default -> "FINISH";
                };
            }
            if (locked) {
                return "FINISH";
            }
            String target = plannedDecisions.get(Math.min(planCursor, plannedDecisions.size() - 1));
            planCursor++;
            return target;
        }

        private static String systemMessage(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .findFirst()
                    .orElse("");
        }

        /** 路由请求的用户消息（YAML instruction + agentType + input + known_outputs）。 */
        private static String userText(Prompt prompt) {
            List<Message> instructions = prompt.getInstructions();
            for (int index = instructions.size() - 1; index >= 0; index--) {
                if (instructions.get(index) instanceof UserMessage userMessage) {
                    return userMessage.getText() == null ? "" : userMessage.getText();
                }
            }
            return "";
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
