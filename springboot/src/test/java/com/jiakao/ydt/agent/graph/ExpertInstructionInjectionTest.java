package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.serializer.AgentInstructionMessage;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.runtime.GraphExpertFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家 instruction 注入合同（设计 §6.2 的“instruction 显式注入为辅”）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>专家节点渲染出的用户消息<strong>实际包含</strong>每个专家 output key 名称——断言的是渲染结果，
 *       不是状态里的 {@code known_outputs} 值；</li>
 *   <li>{@code known_outputs} 渲染进 instruction 的是预拼好的 <strong>String</strong>
 *       （{@code key | chars=NNN | 首 200 字脱敏摘要}），不是 {@code List}：框架
 *       {@code AgentLlmNode.renderTemplatedUserMessage()} 会跳过 {@code messages} 键与所有
 *       {@code List} 值，用 List 会让占位符<em>静默</em>渲染为空，而“静默为空”正是本测试要防的失败模式；</li>
 *   <li>注入模板带 {@code input}/{@code turn}/{@code known_outputs} 占位符，
 *       {@code messages} 占位符<strong>永不出现</strong>（消息历史由编排层按窗口透传）。</li>
 * </ol>
 */
class ExpertInstructionInjectionTest {

    static final int MESSAGE_WINDOW = 8;
    static final int MAX_PROMPT_TOKENS = 8_000;

    /**
     * <strong>2026-09-18 用户要求</strong>：注入给模型的段落标题必须是<strong>角色卡描述（人话）</strong>，
     * 不能是内部 output key。
     *
     * <p>为什么：作者会把注入里看到的名字原样写进用户可见的报告——实测 runs 215/217/218/219/221/222
     * 都出现"来自 {@code exam_stats_digest}"。提示词里写"不要输出字段名"治不住，
     * 把键名从模型视野里拿掉才是根治；顺带也没有了用表名/字段名探测库表的线索。</p>
     */
    @Test
    void knownOutputsInjectsExpertDescriptionsInsteadOfInternalOutputKeys() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);

        List<Message> messages = render(definition, expert, data(List.of(), "制定学习计划"));
        Message rendered = messages.get(messages.size() - 1);

        assertThat(rendered).isInstanceOf(AgentInstructionMessage.class);
        assertThat(rendered.getText())
                .as("内部 output key 一律不得出现在注入给模型的文本里")
                .doesNotContain("student_profile_digest")
                .doesNotContain("wrongbook_digest")
                .doesNotContain("knowledge_evidence")
                .doesNotContain("student_study_plan")
                .doesNotContain("_digest")
                .as("改为注入每个专家的角色卡描述，模型照样知道每段上下文是什么")
                .contains("student_profile_expert 的描述")
                .contains("wrongbook_expert 的描述")
                .contains("knowledge_expert 的描述")
                .contains("study_plan_author 的描述")
                .contains("制定学习计划");
    }

    @Test
    void knownOutputsIsRenderedAsTheFlattenedStringNotAsAList() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);

        List<Message> messages = render(definition, expert, data(List.of(), "制定学习计划"));
        String rendered = messages.get(messages.size() - 1).getText();

        assertThat(rendered)
                .as("每段必须带 标题 | chars=NNN | 摘要 三段，List 会渲染成空串")
                .containsPattern("student_profile_expert 的描述 \\| chars=\\d+ \\|")
                .containsPattern("study_plan_author 的描述 \\| chars=\\d+ \\|");
    }

    @Test
    void theInjectedTemplateCarriesInputTurnAndKnownOutputsAndNeverMessages() {
        String template = GraphExpertFactory.defaultInstruction();

        assertThat(template)
                .contains("{input}")
                .contains("{turn}")
                .contains("{known_outputs}")
                .as("上一轮反馈是注入模板的第四个占位符，同样必须由状态渲染")
                .contains("{previous_feedback}")
                .as("instruction 不得引用 {messages}：框架会跳过该键，占位符会静默渲染为空")
                .doesNotContain("{messages}");
    }

    /**
     * <strong>Task 5（四张图的提示词契约改写）之后的生产注入契约</strong>：作者卡换成了填空式骨架、
     * 专家卡去掉了缺口叙述，但注入那条链路（{@code {input}} / {@code {turn}} /
     * {@code {known_outputs}} / {@code {previous_feedback}}）与 {@code known_outputs} 的
     * <em>原始长度 + 200 字脱敏摘要</em>口径<strong>一个字都不许变</strong>。
     *
     * <p>判据打在<strong>生产 YAML 载入的</strong>图上，而不是本文件手写的夹具上：提示词改写若带上
     * 未闭合的花括号、或把摘要口子撑大，必须在这里被发现。</p>
     */
    @Test
    void productionPromptsStillRenderThroughTheInjectionTemplateWithABoundedDigest() {
        AgentGraphDefinition definition = productionStudentGraph();
        AgentGraphDefinition.Expert author = definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .findFirst()
                .orElseThrow();
        Map<String, Object> state = data(List.of(), "制定学习计划");
        // 300 个汉字：既证明 chars= 记的是**原始**长度，也证明摘要被截到 200 字。
        state.put("wrongbook_digest", "长".repeat(300));

        List<Message> messages = render(definition, author, state);
        String rendered = messages.get(messages.size() - 1).getText();

        assertThat(rendered)
                .as("占位符必须全部被状态参数渲染，绝不能把 {…} 原样发给模型")
                .doesNotContain("{input}", "{turn}", "{known_outputs}", "{previous_feedback}")
                .contains("制定学习计划");
        assertThat(rendered)
                .as("角色卡描述（不是内部 output key）必须仍在注入里")
                .contains("统计当前学员错题本的题目数、错误次数、薄弱章节与薄弱题型");
        assertThat(rendered)
                .as("chars= 记的是原始长度：截断不得改变它")
                .containsPattern("\\| chars=300 \\|");
        assertThat(rendered)
                .as("摘要必须截到 200 字：第 201 个字之后的内容不得出现在提示词里")
                .contains("长".repeat(200))
                .doesNotContain("长".repeat(201));
    }

    private static AgentGraphDefinition productionStudentGraph() {
        return new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml"))
                .load().stream()
                .filter(definition -> definition.graphId().equals("student_driving_graph"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void anExplicitInstructionIsRenderedWithTheSameStateParameters() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(3);
        String explicitTemplate = "任务={input} 轮次={turn} 已知输出: {known_outputs}";

        List<Message> messages = GraphExpertFactory.expertConversation(definition, expert,
                state(data(List.of(), "复核错题")), MESSAGE_WINDOW, MAX_PROMPT_TOKENS, explicitTemplate).messages();

        String rendered = messages.get(messages.size() - 1).getText();
        assertThat(rendered).contains("任务=复核错题").contains("轮次=0");
        assertThat(rendered).contains("student_profile_expert 的描述", "wrongbook_expert 的描述", "study_plan_author 的描述");
    }

    @Test
    void expertOutputKeysResolveToEmptySummariesWhenNoExpertHasProducedAnythingYet() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);

        List<Message> messages = render(definition, expert, data(List.of(), "制定学习计划"));
        String rendered = messages.get(messages.size() - 1).getText();

        assertThat(rendered)
                .as("尚未产出的 output key 必须仍以 chars=0 出现，而不是消失")
                .containsPattern("student_profile_expert 的描述 \\| chars=0 \\|");
    }

    @Test
    void previouslyProducedOutputsAppearAsRedactedSummariesWithTheirCharacterCount() {
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);
        Map<String, Object> state = data(List.of(), "制定学习计划");
        state.put("wrongbook_digest", "错题 12 题，联系方式 13800138000");

        List<Message> messages = render(definition, expert, state);
        String rendered = messages.get(messages.size() - 1).getText();

        assertThat(rendered)
                .containsPattern("wrongbook_expert 的描述 \\| chars=\\d+ \\|")
                .as("摘要必须先脱敏，手机号不得进入提示词")
                .doesNotContain("13800138000");
    }

    @Test
    void thePreviousRoundFeedbackComesFromGuardrailStateNotGuardrailTripped() {
        // 设计 §6.2 的分工：guardrail_tripped 只记护栏名，guardrail_state 记“剩余预算与触发原因”。
        // 专家要的是能据以改写的原因文本，所以 previous_feedback 读 guardrail_state。
        AgentGraphDefinition definition = studentGraph();
        AgentGraphDefinition.Expert expert = definition.experts().get(0);
        Map<String, Object> data = data(List.of(), "制定学习计划");
        data.put(AgentGraphStateKeys.GUARDRAIL_STATE, "上一轮触碰轮次护栏：轮次预算已用尽。");
        data.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, "maxRounds");

        List<Message> messages = render(definition, expert, data);
        String rendered = messages.get(messages.size() - 1).getText();

        assertThat(rendered)
                .as("guardrail_state 的原因文本必须被渲染成上一轮反馈")
                .contains("轮次预算已用尽");
        assertThat(rendered)
                .as("护栏名留在 guardrail_tripped 里，不单独占反馈行")
                .doesNotContain("maxRounds");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    static List<Message> render(AgentGraphDefinition definition,
                                AgentGraphDefinition.Expert expert,
                                Map<String, Object> data) {
        return render(definition, expert, data, GraphExpertFactory.defaultInstruction());
    }

    static List<Message> render(AgentGraphDefinition definition,
                                AgentGraphDefinition.Expert expert,
                                Map<String, Object> data,
                                String instructionTemplate) {
        return GraphExpertFactory.expertConversation(definition, expert, state(data),
                MESSAGE_WINDOW, MAX_PROMPT_TOKENS, instructionTemplate).messages();
    }

    /** 测试用状态视图；统一的 {@link OverAllState} 构造点。 */
    static OverAllState state(Map<String, Object> data) {
        return new OverAllState(data);
    }

    static Map<String, Object> data(List<Message> messages, String input) {
        Map<String, Object> data = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState(input == null ? "" : input, "student_study_plan"));
        data.put(AgentGraphStateKeys.MESSAGES, messages == null ? List.of() : messages);
        return data;
    }

    static AgentGraphDefinition studentGraph() {
        return new AgentGraphDefinition(
                "student_driving_graph",
                "STUDENT",
                "STUDENT_DRIVING",
                new AgentGraphDefinition.Supervisor("student_supervisor", "调度者", "决定下一步。",
                        List.of("student_profile_expert", "wrongbook_expert", "knowledge_expert",
                                "study_plan_author", "FINISH")),
                List.of(
                        expert("student_profile_expert", "student_profile_digest", List.of("STUDENT_PROFILE"), false),
                        expert("wrongbook_expert", "wrongbook_digest", List.of("WRONG_BOOK"), false),
                        expert("knowledge_expert", "knowledge_evidence", List.of("KNOWLEDGE_SEARCH"), false),
                        expert("study_plan_author", "student_study_plan", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60_000));
    }

    static AgentGraphDefinition.Expert expert(String name, String outputKey, List<String> tools, boolean finalAuthor) {
        return new AgentGraphDefinition.Expert(name, name + " 的描述", name + " 的 system prompt",
                outputKey, tools, finalAuthor);
    }

    static UserMessage user(String text) {
        return new UserMessage(text);
    }

    static AssistantMessage assistant(String text) {
        return new AssistantMessage(text);
    }

    /**
     * user/assistant 交替的历史消息，每条都足够长（>=16 字符），预算裁剪的断言才不会被
     * “token 数小到根本不会超预算”掩盖。
     */
    static List<Message> alternatingHistory(int size) {
        List<Message> messages = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            String text = "m" + index + "-历史消息-abcdefghijkl";
            messages.add(index % 2 == 0 ? user(text) : assistant(text));
        }
        return List.copyOf(messages);
    }
}
