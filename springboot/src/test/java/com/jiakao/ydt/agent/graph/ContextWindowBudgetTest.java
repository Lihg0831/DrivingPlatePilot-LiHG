package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.GraphExpertFactory;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.io.ClassPathResource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.jiakao.ydt.agent.graph.ExpertInstructionInjectionTest.data;
import static com.jiakao.ydt.agent.graph.ExpertInstructionInjectionTest.state;
import static com.jiakao.ydt.agent.graph.ExpertInstructionInjectionTest.studentGraph;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * §7.2 的 {@code ai.agent.graph.message-window} 与 {@code ai.agent.graph.max-prompt-tokens}
 * 的<strong>真实读取点</strong>合同（设计 §6.2「上下文预算的实现落点」）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>{@code message-window} 真的截取最近 N 条：更旧的 messages 不进入专家用户消息；</li>
 *   <li>{@code max-prompt-tokens} 真的估算并在超预算时<strong>从最旧的 messages 开始丢弃</strong>，
 *       而且只丢 messages；</li>
 *   <li><strong>任何情况下都不丢弃专家 output key</strong>：即使预算小到把所有 messages 丢光，
 *       每个 output key 仍逐个出现在渲染后的用户消息里。</li>
 * </ol>
 *
 * <p>token 估算的口径：{@link GraphExpertFactory#tokenCounter()} 就是框架的
 * {@code TokenCounter.approximateMsgCounter()}（默认 4 字符/token，中文 prompt 下偏保守），
 * 测试直接用它算期望值，避免自造第二套公式。</p>
 */
class ContextWindowBudgetTest {

    private static final int WINDOW = 3;
    private static final int GENEROUS_BUDGET = 8_000;

    @Test
    void theMessageWindowKeepsTheNewestNHistoryMessages() {
        AgentGraphDefinition definition = studentGraph();

        GraphExpertFactory.ExpertConversation conversation =
                conversation(definition, history(6), WINDOW, GENEROUS_BUDGET);

        assertThat(conversation.windowedMessages()).extracting(Message::getText)
                .as("window=%d 必须保留最新的 %d 条历史消息", WINDOW, WINDOW)
                .containsExactly("m3-历史消息-abcdefghijkl", "m4-历史消息-abcdefghijkl",
                        "m5-历史消息-abcdefghijkl");
        assertThat(conversation.budgetDroppedCount()).isZero();
        assertThat(conversation.windowSize()).isEqualTo(WINDOW);
        assertThat(conversation.droppedMessageCount())
                .as("窗口外被裁掉的 3 条也计入未进入本次调用的历史")
                .isEqualTo(3);
    }

    @Test
    void theExpertUserMessageIsAlwaysTheRenderedInstructionAfterTheWindow() {
        AgentGraphDefinition definition = studentGraph();

        GraphExpertFactory.ExpertConversation conversation =
                conversation(definition, history(6), WINDOW, GENEROUS_BUDGET);

        List<Message> messages = conversation.messages();
        assertThat(messages).hasSize(WINDOW + 1);
        assertThat(messages.subList(0, WINDOW)).extracting(Message::getText)
                .containsExactly("m3-历史消息-abcdefghijkl", "m4-历史消息-abcdefghijkl",
                        "m5-历史消息-abcdefghijkl");
        assertThat(messages.get(WINDOW).getText())
                .as("窗口之后必须紧跟渲染过的 instruction 用户消息")
                .contains("student_profile_expert 的描述")
                .contains("制定学习计划");
    }

    @Test
    void overBudgetDropsTheOldestWindowMessagesFirstAndKeepsTheRecentOnes() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);
        List<Message> history = history(20);
        Map<String, Object> dataMap = data(history, "制定学习计划");

        GraphExpertFactory.ExpertConversation unbounded = GraphExpertFactory.expertConversation(
                definition, expert, state(dataMap), 12, GENEROUS_BUDGET, GraphExpertFactory.defaultInstruction());
        List<String> window = unbounded.windowedMessages().stream().map(Message::getText).toList();
        assertThat(window).as("窗口=12 时进入预算判定的就是这 12 条").hasSize(12);
        assertThat(unbounded.estimatedTokens()).isGreaterThan(1);

        // 预算砍到窗口原始用量的一半：必然要从最旧的 messages 开始丢若干条。
        int budget = unbounded.estimatedTokens() / 2;
        GraphExpertFactory.ExpertConversation trimmed = GraphExpertFactory.expertConversation(
                definition, expert, state(dataMap), 12, budget, GraphExpertFactory.defaultInstruction());

        List<String> kept = trimmed.windowedMessages().stream().map(Message::getText).toList();

        assertThat(budget)
                .as("预算必须小于窗口原始 token 数，否则本测试证明不了任何裁剪")
                .isLessThan(unbounded.estimatedTokens());
        assertThat(kept)
                .as("超预算时被丢的必须是最旧的 messages，保留的必须是窗口后缀")
                .isNotEmpty()
                .hasSizeLessThan(window.size());
        assertThat(kept).containsExactlyElementsOf(
                window.subList(window.size() - kept.size(), window.size()));
        assertThat(kept).contains("m19-历史消息-abcdefghijkl")
                .doesNotContain("m8-历史消息-abcdefghijkl");
        assertThat(trimmed.budgetDroppedCount()).isEqualTo(window.size() - kept.size());
        assertThat(trimmed.messages()).hasSize(kept.size() + 1);
        assertThat(trimmed.messages().get(trimmed.messages().size() - 1).getText())
                .as("裁剪只丢 messages，渲染后的 instruction 永远保留")
                .contains("study_plan_author 的描述");
    }

    @Test
    void everyExpertOutputKeySurvivesAVeryTightBudget() {
        AgentGraphDefinition definition = studentGraph();
        Map<String, Object> state = data(history(20), "制定学习计划");
        state.put("student_profile_digest", "学员档案：科目一 3 次模拟，最近 88 分");
        state.put("wrongbook_digest", "错题 41 题，薄弱章节：交通标志");

        GraphExpertFactory.ExpertConversation conversation = GraphExpertFactory.expertConversation(
                definition, definition.experts().get(0), state(state), 12, 1,
                GraphExpertFactory.defaultInstruction());
        String rendered = conversation.messages().get(conversation.messages().size() - 1).getText();

        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            assertThat(rendered)
                    .as("预算=1 也必须保留专家段落 %s", expert.description())
                    .contains(expert.description());
        }
        assertThat(conversation.knownOutputs()).isInstanceOf(String.class);
    }

    @Test
    void anEmptyHistoryStillRendersTheInstructionWithEveryOutputKey() {
        AgentGraphDefinition definition = studentGraph();

        GraphExpertFactory.ExpertConversation conversation =
                conversation(definition, List.of(), WINDOW, GENEROUS_BUDGET);

        assertThat(conversation.messages()).hasSize(1);
        assertThat(conversation.droppedMessageCount()).isZero();
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            assertThat(conversation.messages().get(0).getText()).contains(expert.description());
        }
    }

    @Test
    void theTightestAllowedBudgetNeverDropsTheExpertOutputKeysNorTheLatestMessage() {
        AgentGraphDefinition definition = studentGraph();

        // 1 是契约允许的最小值（0/负数会被 validateBudget 拒绝）：此时窗口只能丢到剩最新一条。
        GraphExpertFactory.ExpertConversation conversation = conversation(definition, history(4), WINDOW, 1);

        assertThat(conversation.messages())
                .as("预算为 1 时只能丢到只剩最新一条 messages 加渲染后的 instruction")
                .hasSize(2);
        assertThat(conversation.messages().get(0).getText())
                .as("window=3 时最近一条是 m3（偶数条是 user）")
                .isEqualTo("m3-历史消息-abcdefghijkl");
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            assertThat(conversation.messages().get(1).getText()).contains(expert.description());
        }
    }

    @Test
    void nonPositiveBudgetValuesAreRejectedByTheSameContractAsTheBuilder() {
        AgentGraphDefinition definition = studentGraph();

        assertThatThrownBy(() -> conversation(definition, history(4), 0, GENEROUS_BUDGET))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("message-window");
        assertThatThrownBy(() -> conversation(definition, history(4), WINDOW, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-prompt-tokens");
        assertThatThrownBy(() -> new AgentGraphBuilder(definition,
                new TracedChatModel(mock(ChatModel.class), AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode()))
                .withContextBudget(0, GENEROUS_BUDGET))
                .as("builder 与专家工厂必须给出同一份契约")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("message-window");
    }

    // ------------------------------------------------------------------
    // §7.2 配置的真实读取点（生产构造器 + AiAgentProperties）
    // ------------------------------------------------------------------

    @Test
    void theProductionConstructorReadsTheWindowAndBudgetFromAiAgentProperties() {
        AiAgentProperties properties = new AiAgentProperties();
        properties.getGraph().setMessageWindow(2);
        properties.getGraph().setMaxPromptTokens(1234);

        AgentGraphRegistry registry = productionRegistry(properties);

        assertThat(registry.messageWindow()).isEqualTo(2);
        assertThat(registry.maxPromptTokens()).isEqualTo(1234);
    }

    @Test
    void theDefaultsComeFromAiAgentPropertiesItself() {
        assertThat(productionRegistry(new AiAgentProperties()).messageWindow())
                .isEqualTo(new AiAgentProperties.Graph().getMessageWindow());
        assertThat(productionRegistry(new AiAgentProperties()).maxPromptTokens())
                .isEqualTo(new AiAgentProperties.Graph().getMaxPromptTokens());
    }

    @Test
    void anInvalidConfiguredWindowFailsTheRunInsteadOfSilentlyDroppingContext() {
        AiAgentProperties properties = new AiAgentProperties();
        properties.getGraph().setMessageWindow(0);

        assertThatThrownBy(() -> productionRegistry(properties)
                .run("placeholder_graph", studentUser(), "verify graph"))
                .as("配置值必须真的流到建图期校验，而不是只被 getter 读一下")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("message-window");
    }

    @Test
    void theBudgetIsEstimatedWithTheFrameworksApproximateTokenCounter() {
        AgentGraphDefinition definition = studentGraph();

        GraphExpertFactory.ExpertConversation conversation =
                conversation(definition, history(6), WINDOW, GENEROUS_BUDGET);

        assertThat(conversation.estimatedTokens())
                .as("估算必须来自框架的 TokenCounter（默认 4 字符/token），而不是自造公式")
                .isEqualTo(GraphExpertFactory.tokenCounter().countTokens(conversation.messages()));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static GraphExpertFactory.ExpertConversation conversation(AgentGraphDefinition definition,
                                                                     List<Message> history,
                                                                     int messageWindow,
                                                                     int maxPromptTokens) {
        return GraphExpertFactory.expertConversation(definition, definition.experts().get(0),
                state(data(history, "制定学习计划")), messageWindow, maxPromptTokens,
                GraphExpertFactory.defaultInstruction());
    }

    private static List<Message> history(int size) {
        return ExpertInstructionInjectionTest.alternatingHistory(size);
    }

    /**
     * 用<strong>生产构造器</strong>（带 {@code AiAgentProperties.Graph}）装配注册表，
     * 让 §7.2 的读取点由测试证明，而不是靠读代码。
     *
     * <p>M4（Task 14）起 {@code placeholder_fact_expert} 声明了真实只读工具
     * {@link com.jiakao.ydt.agent.tool.MockExamStatsTool#NAME}，因此这份最小 validator 必须把该工具名
     * 注册进来（本类只关心 message-window / max-prompt-tokens 的读取点，不装配工具回调）。
     * 工具名的真实性由 {@code PlaceholderGraphAcceptanceTest} 对<strong>真实两张注册表</strong>断言。</p>
     */
    private static AgentGraphRegistry productionRegistry(AiAgentProperties properties) {
        ChatModel delegate = mock(ChatModel.class);
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs-test.yml")),
                new AgentGraphConfigurationValidator(
                        Set.of(com.jiakao.ydt.agent.tool.MockExamStatsTool.NAME), Set.of(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                new TracedChatModel(delegate, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new StudentAgentScopeResolver(),
                null,
                null,
                properties.getGraph());
    }

    private static SecurityUser studentUser() {
        return new SecurityUser(42L, "student", "", "STUDENT", null, true);
    }
}
