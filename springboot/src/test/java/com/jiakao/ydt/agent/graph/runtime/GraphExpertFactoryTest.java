package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.serializer.AgentInstructionMessage;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专家节点的会话组装合同（上下文窗口 + instruction 注入）。
 *
 * <p>状态里的消息可能因为框架的 Jackson 克隆或上游写入而丢掉 {@code Message} 类型：这些元素必须
 * 被过滤掉，而不是把“看似有历史、实际不可渲染”的列表交给专家。无论窗口剩下什么，最后一条
 * <strong>必须</strong>是渲染过的 {@link AgentInstructionMessage}，因此专家的用户消息永不为空。</p>
 */
class GraphExpertFactoryTest {

    private static final int WINDOW = 8;
    private static final int BUDGET = 8_000;

    @Test
    void passesTheParentMessagesThroughTheWindowWhenTheyStillHoldMessages() {
        AssistantMessage parentMessage = new AssistantMessage("父图前序输出");
        OverAllState state = stateWith(List.of(parentMessage, Map.of("lost", "type")), "verify graph");

        GraphExpertFactory.ExpertConversation conversation = conversation(state);

        assertThat(conversation.windowedMessages()).containsExactly(parentMessage);
    }

    @Test
    void filtersOutElementsThatLostTheirMessageTypeInsteadOfPassingThemToTheExpert() {
        OverAllState state = stateWith(List.of(Map.of("lost", "type"), "plain-text"), "verify graph");

        GraphExpertFactory.ExpertConversation conversation = conversation(state);

        assertThat(conversation.windowedMessages()).isEmpty();
        assertThat(conversation.messages()).hasSize(1);
        assertThat(conversation.messages().get(0)).isInstanceOf(AgentInstructionMessage.class);
        assertThat(conversation.messages().get(0).getText()).contains("verify graph");
    }

    @Test
    void stillProducesARenderableInstructionWhenTheParentHasNoMessagesAtAll() {
        OverAllState state = stateWith(List.of(), "verify graph");

        GraphExpertFactory.ExpertConversation conversation = conversation(state);

        assertThat(conversation.windowedMessages()).isEmpty();
        assertThat(conversation.messages()).hasSize(1);
        assertThat(conversation.messages().get(0).getText()).contains("verify graph");
    }

    @Test
    void alwaysAppendsTheInstructionEvenWhenTheInputIsMissing() {
        OverAllState state = stateWith(List.of(), null);

        GraphExpertFactory.ExpertConversation conversation = conversation(state);

        assertThat(conversation.messages()).hasSize(1);
        assertThat(conversation.messages().get(0)).isInstanceOf(AgentInstructionMessage.class);
    }

    @Test
    void aNonPositiveWindowIsRejectedInsteadOfSilentlyDroppingAllHistory() {
        // 与 AgentGraphBuilder.withContextBudget 同一契约：非正数不是“不注入历史”，而是配置错误。
        UserMessage history = new UserMessage("历史消息");
        OverAllState state = stateWith(List.of(history), "verify graph");

        assertThatThrownBy(() -> GraphExpertFactory.expertConversation(
                definition(), definition().experts().get(0), state, 0, BUDGET,
                GraphExpertFactory.defaultInstruction()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("message-window");

        assertThatThrownBy(() -> GraphExpertFactory.expertConversation(
                definition(), definition().experts().get(0), state, WINDOW, 0,
                GraphExpertFactory.defaultInstruction()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-prompt-tokens");
    }

    /**
     * <strong>2026-09-18 线上 runs 185/186/169</strong>：交付物里出现了「PLATFORM_PULSE 第7轮」
     * 与「当前轮次15」——那是注入模板里的 {@code 当前轮次：{turn}} 被作者照抄进了<em>用户可见的报告</em>。
     *
     * <p>轮次是编排层自己的执行计数，对"这份报告该写什么"毫无信息量，却是**运行内部编号**：
     * 一旦进入交付物，事实门禁必然拒它（它不在任何服务端事实里）。因此 final author 的注入模板
     * 不再携带轮次——其余占位符（input / known_outputs / previous_feedback）逐字不变。</p>
     */
    @Test
    void theFinalAuthorInstructionDoesNotCarryTheInternalTurnCounter() {
        String expertTemplate = GraphExpertFactory.defaultInstruction();
        String authorTemplate = GraphExpertFactory.authorInstruction();

        // 先证明"确实摘掉了一行"：只断言 doesNotContain 的话，模板一旦改名（例如改成"轮次：{turn}"），
        // 替换会静默变成空操作，而用例照样是绿的——那正是这类缺陷最容易被放过的地方。
        assertThat(authorTemplate)
                .as("作者模板必须比专家模板**少**一行，而不是一模一样")
                .isNotEqualTo(expertTemplate);
        assertThat(expertTemplate.replace("当前轮次：{turn}\n", ""))
                .as("作者模板 = 专家模板去掉轮次那一行，其余逐字相同")
                .isEqualTo(authorTemplate);
        assertThat(expertTemplate)
                .as("专家模板仍带轮次：专家不产出用户可见交付物")
                .contains("当前轮次：{turn}");

        assertThat(authorTemplate)
                .as("作者模板不得出现轮次这一运行内部编号")
                .doesNotContain("当前轮次")
                .doesNotContain("{turn}")
                .as("其余注入内容必须逐字保留")
                .contains("{input}")
                .contains("{known_outputs}");
    }

    /**
     * SPEC-05 §8 #3/#4/#6 回归：SAA 1.1.2 的 {@code AgentLlmNode} 在 {@code AgentInstructionMessage.isRendered()}
     * 为 {@code true} 时不得再用 {@code StTemplateRenderer} 二次渲染，否则输入、已知输出或上一轮反馈里包含的
     * {@code {literal_braces}}、{@code ${placeholder}} 与 {@code $1 \backslash} 会触发模板解析异常或正则反向引用损坏。
     */
    @Test
    void adversarialBracesPlaceholdersAndBackslashesSurviveReactAgentCall() throws Exception {
        String adversarial = "{literal_braces} and ${placeholder} and $1 \\backslash";
        List<Prompt> capturedPrompts = new ArrayList<>();
        ChatModel stubModel = new StubExpertChatModel(prompt -> {
            capturedPrompts.add(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage("对抗输入安全完成"))));
        });

        AgentGraphDefinition graph = definition();
        AgentGraphDefinition.Expert expert = graph.experts().get(0);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(graph.graphId(), graph.roleCode());
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(graph, recorder);
        GraphExpertFactory factory = new GraphExpertFactory(new TracedChatModel(stubModel, "qwen-plus-stub"));
        GraphExpertFactory.ExpertNode node = factory.create(graph, expert, recorder, guardrail, List.of(), WINDOW, BUDGET);

        Map<String, Object> stateData = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState("任务 " + adversarial, "final_output"));
        stateData.put("first_output", "前置输出 " + adversarial);
        stateData.put(AgentGraphStateKeys.GUARDRAIL_STATE, "反馈 " + adversarial);
        OverAllState state = new OverAllState(stateData);

        Map<String, Object> update = node.action().apply(state).get();

        assertThat(update.get(expert.outputKey())).isEqualTo("对抗输入安全完成");
        assertThat(capturedPrompts).hasSize(1);
        String combinedMessages = capturedPrompts.get(0).getInstructions().stream()
                .map(Message::getText)
                .collect(Collectors.joining("\n"));
        assertThat(combinedMessages)
                .contains("任务 " + adversarial)
                .contains("前置输出 " + adversarial)
                .contains("反馈 " + adversarial);
    }

    /**
     * SPEC-05 §8 #5 回归：验证 {@code ExceptionPropagatingToolCallback} 与
     * {@code DefaultToolExecutionExceptionProcessor(true)} 在 SAA 1.1.2 {@code AgentToolNode} 中：
     * {@code SecurityException}、{@code BusinessException}、{@code GuardrailTripException}
     * 与已包装的 {@code ToolExecutionException} 均不会静默吞掉、不会二次套娃包装，且精确保留 {@link ToolDefinition} 与原因链。
     */
    @Test
    void toolExceptionsPropagateThroughReactAgentWithoutSwallowingOrDoubleWrapping() {
        ToolDefinition toolDef = DefaultToolDefinition.builder()
                .name("PROBE_TOOL")
                .description("probe tool")
                .inputSchema("{\"type\":\"object\",\"properties\":{}}")
                .build();

        SecurityException securityEx = new SecurityException("门4拒绝: clientId");
        assertSingleWrappedToolException(toolDef, () -> { throw securityEx; }, SecurityException.class, securityEx);

        BusinessException businessEx = new BusinessException(400, "业务校验失败");
        assertSingleWrappedToolException(toolDef, () -> { throw businessEx; }, BusinessException.class, businessEx);

        RuntimeException rootCause = new IllegalStateException("already wrapped root");
        ToolExecutionException preWrapped = new ToolExecutionException(toolDef, rootCause);
        assertSingleWrappedToolException(toolDef, () -> { throw preWrapped; }, IllegalStateException.class, rootCause);

        GuardrailTripException tripEx = new GuardrailTripException(
                "graph_factory_contract", AgentGraphGuardrail.MAX_LLM_CALLS, "expert", "模型调用上限");
        assertThatThrownBy(() -> invokeToolExpert(toolDef, () -> { throw tripEx; }))
                .isSameAs(tripEx);
    }

    private static void assertSingleWrappedToolException(ToolDefinition expectedDef,
                                                         Supplier<String> behavior,
                                                         Class<? extends Throwable> expectedRootType,
                                                         Throwable expectedRoot) {
        assertThatThrownBy(() -> invokeToolExpert(expectedDef, behavior))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("专家节点 expert 调用失败")
                .satisfies(thrown -> {
                    List<ToolExecutionException> toolExceptions = new ArrayList<>();
                    Throwable cursor = thrown;
                    while (cursor != null) {
                        if (cursor instanceof ToolExecutionException tee) {
                            toolExceptions.add(tee);
                        }
                        cursor = cursor.getCause();
                    }
                    assertThat(toolExceptions)
                            .as("ToolExecutionException 只能出现一次，禁止二次套娃包装")
                            .hasSize(1);
                    ToolExecutionException tee = toolExceptions.get(0);
                    assertThat(tee.getToolDefinition()).isEqualTo(expectedDef);
                    assertThat(tee.getCause())
                            .isInstanceOf(expectedRootType)
                            .isSameAs(expectedRoot);
                });
    }

    private static void invokeToolExpert(ToolDefinition toolDef, Supplier<String> behavior) throws Exception {
        AgentGraphDefinition graph = definition();
        AgentGraphDefinition.Expert expert = graph.experts().get(0);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(graph.graphId(), graph.roleCode());
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(graph, recorder);
        ChatModel stubModel = new StubExpertChatModel(prompt -> new ChatResponse(List.of(new Generation(
                AssistantMessage.builder()
                        .content("")
                        .toolCalls(List.of(new AssistantMessage.ToolCall("tc-1", "function", toolDef.name(), "{}")))
                        .build()))));
        ToolCallback failingCallback = new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return toolDef;
            }

            @Override
            public String call(String toolInput) {
                return behavior.get();
            }

            @Override
            public String call(String toolInput, ToolContext toolContext) {
                return behavior.get();
            }
        };
        GraphExpertFactory factory = new GraphExpertFactory(new TracedChatModel(stubModel, "qwen-plus-stub"));
        GraphExpertFactory.ExpertNode node = factory.create(
                graph, expert, recorder, guardrail, List.of(failingCallback), WINDOW, BUDGET);
        node.action().apply(stateWith(List.of(), "调用工具")).get();
    }

    private static final class StubExpertChatModel implements ChatModel {

        private final java.util.function.Function<Prompt, ChatResponse> responder;

        private StubExpertChatModel(java.util.function.Function<Prompt, ChatResponse> responder) {
            this.responder = responder;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return responder.apply(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-plus-stub").build();
        }
    }

    private static GraphExpertFactory.ExpertConversation conversation(OverAllState state) {
        return GraphExpertFactory.expertConversation(definition(), definition().experts().get(0),
                state, WINDOW, BUDGET, GraphExpertFactory.defaultInstruction());
    }

    private static AgentGraphDefinition definition() {
        return new AgentGraphDefinition(
                "graph_factory_contract",
                "STUDENT",
                "STUDENT_DRIVING",
                new AgentGraphDefinition.Supervisor("supervisor", "调度者", "决定下一步。",
                        List.of("expert", "author", "FINISH")),
                List.of(
                        new AgentGraphDefinition.Expert("expert", "契约专家", "输出事实。",
                                "first_output", List.of(), false),
                        new AgentGraphDefinition.Expert("author", "契约作者", "输出交付物。",
                                "final_output", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60_000));
    }

    private static OverAllState stateWith(List<?> messages, String input) {
        Map<String, Object> data = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState(input == null ? "" : input, "final_output"));
        if (messages != null) {
            data.put(AgentGraphStateKeys.MESSAGES, messages);
        }
        return new OverAllState(data);
    }
}
