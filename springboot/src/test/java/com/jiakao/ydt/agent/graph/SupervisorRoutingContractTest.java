package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.Command;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import com.jiakao.ydt.agent.graph.runtime.GraphRoutingException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.runtime.TracedSupervisorEdgeAction;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import org.assertj.core.api.InstanceOfAssertFactories;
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
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 5 的 Supervisor 闭集路由合同（设计 §6.3 / §6.4）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>合法值只用 1 次模型调用；</li>
 *   <li>连续非法值最多 3 次调用后抛 {@link GraphRoutingException}，绝不改选默认专家或固定顺序；</li>
 *   <li>每次非法值都作为 {@code previousInvalidValue} 与合法闭集一起注入下一次用户消息；</li>
 *   <li>final author 上锁后从合法集合移除，模型再请求它时立刻拒绝（不重试、不改选）；</li>
 *   <li>{@code agentType}（旧链路的 analysisType 语义）只出现在用户上下文，绝不过滤 YAML 闭集；</li>
 *   <li>失败信息与喂回模型的非法值都先经 {@code RoleAgentSensitiveDataPolicy} 脱敏；</li>
 *   <li>路由模型就是容器里的 {@code @Primary agentGraphChatModel}，离线 stub 不产生 DashScope 流量。</li>
 *   <li><strong>取证下限（2026-09-20，设计 §3-D2 / §5-W3）</strong>：零证据、且仍有带工具专家没产出过
 *       输出时，final author 与 {@code FINISH} 一起被移出闭集（否则 {@code FINISH} 会被改道到作者，
 *       run 422 的失败形状）；重试耗尽不抛异常，按角色卡顺序落到第一个「带工具且未产出」的专家；
 *       但 {@code turn >= maxRounds - 1} 的反饿死规则优先，最后一轮作者照常派发。</li>
 * </ol>
 */
class SupervisorRoutingContractTest {

    private static final String SUPERVISOR_SYSTEM_PROMPT = "你是契约调度者，只依据闭集做路由决策。";
    private static final String SUPERVISOR_INSTRUCTION = "基于当前输入与已知专家输出，选择下一个专家或 FINISH。";
    private static final String FINAL_AUTHOR = "author";
    private static final Set<String> CLOSED_SET = Set.of("expert_a", FINAL_AUTHOR, "FINISH");

    /**
     * 带工具专家的闭集：两位专家都声明了工具、都还没产出输出——这是取证下限真正生效的形状
     * （生产四张图的专家都带工具，{@link #CLOSED_SET} 里的 {@code expert_a} 不带工具，
     * 因此那套既有用例的闭集裁剪不生效、行为逐字不变）。
     */
    private static final Set<String> FLOOR_CLOSED_SET =
            Set.of("expert_a", "expert_b", FINAL_AUTHOR, "FINISH");
    private static final String SENSITIVE_OUTPUT = "请联系 13800138000 或 teacher@example.com 获取路由目标";

    @Test
    void legalValueOnTheFirstCallIsReturnedAfterExactlyOneModelCall() {
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");
        AgentTrajectoryRecorder recorder = recorder();

        Command command = action(model, CLOSED_SET, recorder).apply(state(false), null).join();

        assertThat(command.gotoNode()).isEqualTo("expert_a");
        assertThat(model.calls()).isEqualTo(1);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, "expert_a");
        assertThat(command.update().get(AgentGraphStateKeys.TRAJECTORY_EVENTS))
                .asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactlyElementsOf(recorder.events());

        // P21：route 事件必须真的携带决策（decision + summary），而不是只记模型原文。
        AgentTrajectoryEvent route = recorder.last(AgentTrajectoryEvent.ROUTE);
        assertThat(route).isNotNull();
        assertThat(route.decision())
                .as("route 事件的 decision 就是选中的目标")
                .isEqualTo("expert_a");
        assertThat(route.summary())
                .as("route 事件的 summary 必须以决策开头并包含目标")
                .startsWith("expert_a")
                .contains("expert_a");
        assertThat(route.llmCallIndex()).isZero();
        assertThat(route.systemPromptHash()).hasSize(64);
    }

    @Test
    void theSystemMessageCarriesTheYamlSupervisorPromptPlusTheRenderedClosedSet() {
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");

        action(model, CLOSED_SET, recorder()).apply(state(false), null).join();

        List<Message> instructions = model.prompt(0).getInstructions();
        assertThat(instructions).hasSize(2);
        assertThat(instructions.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(instructions.get(0).getText())
                .contains(SUPERVISOR_SYSTEM_PROMPT)
                .contains("Allowed targets:")
                .contains("expert_a", FINAL_AUTHOR, "FINISH")
                .doesNotContain(SUPERVISOR_INSTRUCTION);
        assertThat(instructions.get(1)).isInstanceOf(UserMessage.class);
        assertThat(instructions.get(1).getText())
                .as("合法集合在首次调用时只出现在 system message")
                .contains(SUPERVISOR_INSTRUCTION)
                .doesNotContain("Allowed targets:");
    }

    @Test
    void retriesTwoTimesThenFailsInsteadOfChoosingAFixedExpert() {
        StubChatModel model = replies("bad", "{\"agent\":\"unknown\"}", "still-bad");
        AgentTrajectoryRecorder recorder = recorder();
        TracedSupervisorEdgeAction action = action(model, CLOSED_SET, recorder);

        assertThatThrownBy(() -> action.apply(state(false), null))
                .isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("Supervisor returned no legal target after 3 calls");
        assertThat(model.calls()).isEqualTo(3);
        assertThat(userText(model, 1))
                .as("第一次非法值必须与合法闭集一起反馈给下一次调用")
                .contains("previousInvalidValue", "bad", "Allowed targets:");
        assertThat(userText(model, 2)).contains("previousInvalidValue", "unknown");
        assertThat(recorder.events())
                .as("每次真实模型调用都留下 route 轨迹")
                .hasSize(3);
    }

    @Test
    void legalValueOnTheThirdCallStillSucceedsWithoutAnyFallback() {
        StubChatModel model = replies("bad", "unknown", "{\"agent\":\"FINISH\"}");
        AgentTrajectoryRecorder recorder = recorder();

        // state(true) = 作者已经上锁（跑过），此时 FINISH 被原样尊重；
        // 作者还没跑过时 FINISH 会被改道，见 finishingBeforeTheAuthorRanIsRedirectedToTheAuthor。
        Command command = action(model, CLOSED_SET, recorder).apply(state(true), null).join();

        assertThat(command.gotoNode()).isEqualTo("FINISH");
        assertThat(model.calls()).isEqualTo(3);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, "FINISH");
        assertThat(recorder.events()).hasSize(3);
    }

    /**
     * <strong>2026-09-18 线上根因</strong>：作者还没跑过时 {@code FINISH} 必须改道到作者。
     *
     * <p>交付物只从 final author 的 output key 读，因此"作者没跑就 FINISH"等于这次运行注定没有
     * 交付物——线上四个角色的运行几乎次次如此（school 图 run 98：作者在轨迹 seq 22 才被调用，
     * 产出了带 3 条 priorities 的 JSON，但已经没有任何地方接收）。</p>
     */
    @Test
    void finishingBeforeTheAuthorRanIsRedirectedToTheAuthor() {
        StubChatModel model = replies("{\"agent\":\"FINISH\"}");
        AgentTrajectoryRecorder recorder = recorder();

        Command command = action(model, CLOSED_SET, recorder).apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("作者没跑过时 FINISH 不能直接收尾")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, FINAL_AUTHOR);
        assertThat(recorder.events())
                .as("轨迹里记的决策必须与真实去向一致")
                .hasSize(1);
    }

    // ------------------------------------------------------------------
    // 取证下限（2026-09-20，设计 §3-D2 / §5-W3）：零证据时作者不得被派发
    // ------------------------------------------------------------------

    /**
     * <strong>run 422 的失败形状</strong>：首轮就直接选 final author。零证据（没有任何非作者专家
     * 产出过输出）且仍有带工具专家没产出时，作者不在闭集里，因此这一次选择是一次<em>非法值</em>：
     * 沿用既有的 {@code previousInvalidValue} 反馈重试，模型自己改选专家才算合法。
     *
     * <p>下限只裁剪闭集，不替模型选具体专家——这里的 {@code expert_a} 仍然是模型自己选的。</p>
     */
    @Test
    void supervisorChoosingTheFinalAuthorWithNoExpertEvidenceIsReroutedToAnExpert() {
        StubChatModel model = replies("{\"agent\":\"author\"}", "{\"agent\":\"expert_a\"}");
        AgentTrajectoryRecorder recorder = recorder();

        Command command = floorAction(model, recorder).apply(state(false), null).join();

        assertThat(command.gotoNode()).isEqualTo("expert_a");
        assertThat(model.calls())
                .as("作者被移出闭集 ⇒ 选作者是一次非法值：沿用既有反馈重试，不新增第二条计数")
                .isEqualTo(2);
        assertThat(userText(model, 1)).contains("previousInvalidValue");
        assertThat(systemText(model, 0))
                .as("零证据窗口里渲染给模型的闭集必须与实际可去之处一致：既没有作者，也没有 FINISH")
                .contains("Allowed targets:", "expert_a", "expert_b")
                .doesNotContain(FINAL_AUTHOR)
                .doesNotContain(AgentGraphBuilder.FINISH_TARGET);
    }

    /**
     * <strong>三条强制路径的第一条</strong>：{@code target == FINISH} 会被
     * {@code redirectedToFinalAuthor} 改道到作者，而 FINISH <em>本来就在闭集里</em>，
     * 因此只把作者移出闭集挡不住它（run 422 就是这个形状）。
     *
     * <p>零证据窗口里 FINISH 必须同样不可达：它按非法值走反馈重试，绝不落到作者。</p>
     */
    @Test
    void finishAtAnEarlyTurnWithNoExpertEvidenceIsNotRedirectedToTheAuthor() {
        StubChatModel model = replies("{\"agent\":\"FINISH\"}", "{\"agent\":\"FINISH\"}",
                "{\"agent\":\"expert_b\"}");
        AgentTrajectoryRecorder recorder = recorder();

        Command command = floorAction(model, recorder).apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("零证据时 FINISH 不得改道到作者；模型自己改选专家才算合法")
                .isEqualTo("expert_b");
        assertThat(model.calls()).isEqualTo(3);
        assertThat(userText(model, 1))
                .as("FINISH 在这个窗口里是非法值：作为 previousInvalidValue 反馈回去重试")
                .contains("previousInvalidValue");
    }

    /**
     * <strong>三条强制路径的第二条（反饿死规则，run 143/116）绝不能被下限挡住</strong>：
     * 到达 {@code turn >= maxRounds - 1} 时，无论模型选什么、无论有没有证据，都必须把作者派出去，
     * 否则交付物只剩兜底文案——那是把「内容差」换成「没内容 + 降级」，正是本计划要消除的失败。
     */
    @Test
    void atTheLastRoundTheAuthorIsDispatchedEvenWithNoExpertEvidence() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        for (int round = 0; round < contract.guardrails().maxRounds() - 1; round++) {
            guardrail.checkBeforeRouteStep("contract_supervisor");
        }
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(guardrail.turn()).isEqualTo(contract.guardrails().maxRounds() - 1);
        assertThat(command.gotoNode())
                .as("最后一轮：反饿死规则优先，作者照常派发（即使专家带工具且没产出）")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(model.calls()).isEqualTo(1);
        assertThat(systemText(model, 0))
                .as("窗口已经关闭：作者重新出现在闭集里")
                .contains(FINAL_AUTHOR);
    }

    /** 任一非作者专家产出过输出即「证据就绪」：作者重新可选，闭集回到既有合同。 */
    @Test
    void finalAuthorBecomesSelectableOnceAnyExpertHasProducedOutput() {
        StubChatModel model = replies("{\"agent\":\"author\"}");

        Command command = floorAction(model, recorder())
                .apply(stateWith("expert_a_output", "已产出的事实摘要"), null).join();

        assertThat(command.gotoNode()).isEqualTo(FINAL_AUTHOR);
        assertThat(model.calls())
                .as("证据就绪 ⇒ 作者是合法目标，一次调用就够（没有重试）")
                .isEqualTo(1);
        assertThat(systemText(model, 0))
                .contains("Allowed targets:", FINAL_AUTHOR, AgentGraphBuilder.FINISH_TARGET);
    }

    /**
     * <strong>重试耗尽不再抛 {@link GraphRoutingException}</strong>（抛出去会让整图降级）：
     * 取证下限成立时改为按角色卡 {@code experts} 顺序落到第一个「带工具且未产出」的专家，
     * 并把这次决定以可审计的方式记进轨迹（决策文本里带中文兜底标记）。
     */
    @Test
    void exhaustedRetriesFallBackToTheFirstToolBearingExpertInsteadOfFailing() {
        StubChatModel model = replies("not-json", "{\"agent\":\"unknown\"}", "still-not-json");
        AgentTrajectoryRecorder recorder = recorder();

        Command command = floorAction(model, recorder).apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("角色卡顺序里第一个「带工具且未产出」的专家")
                .isEqualTo("expert_a");
        assertThat(model.calls())
                .as("兜底是控制器的确定性选择，不额外消耗模型调用")
                .isEqualTo(3);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, "expert_a");
        assertThat(recorder.last(AgentTrajectoryEvent.ROUTE).decision())
                .as("兜底决定必须以中文兜底标记写进轨迹，可审计")
                .contains("兜底", "expert_a");
    }

    /**
     * <strong>R19（2026-09-20 复审）</strong>：调用预算将尽时下限必须让位，并把作者直接派出去。
     *
     * <p>下限开着时，一次决策最坏要花 3 次非法路由重试 + 1 次专家调用；专家若一直产出空白，
     * 它会一轮又一轮重派同一个专家，直到 {@code maxLlmCalls} 先于作者触发——作者一次都没跑，
     * 交付物只剩兜底文案。这正是本任务存在的理由，因此预算维度必须有和 {@code maxRounds}
     * 一样的让位线。</p>
     */
    @Test
    void whenTheCallBudgetIsNearlySpentTheAuthorIsDispatchedInsteadOfAnotherExpert() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        // 把「已用调用」推到只剩很少的余量（剩 5 次：作者那一轮仍然拿得到）。
        for (int used = 0; used < contract.guardrails().maxLlmCalls() - 5; used++) {
            guardrail.checkBeforeModelStep("contract_supervisor");
        }
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("预算将尽：作者必须拿到自己那一轮，模型再选专家也不理会")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(model.calls()).isEqualTo(1);
        assertThat(systemText(model, 0))
                .as("让位之后闭集里作者与 FINISH 都回来了")
                .contains("Allowed targets:", FINAL_AUTHOR, AgentGraphBuilder.FINISH_TARGET);
    }

    /** 预算充足时下限照常生效：让位线不能提前把作者放回来。 */
    @Test
    void whileTheCallBudgetIsAmpleTheFloorStillHoldsTheAuthorBack() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        StubChatModel model = replies("{\"agent\":\"author\"}", "{\"agent\":\"expert_b\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode()).isEqualTo("expert_b");
        assertThat(model.calls()).isEqualTo(2);
        assertThat(userText(model, 1)).contains("previousInvalidValue");
    }

    /**
     * <strong>R20（2026-09-20 复审）</strong>：反饿死触发时（轮次将尽或预算将尽），模型三次都没给出
     * 闭集内的目标也不能抛 {@link GraphRoutingException}——抛出去会让整图降级、交付物只剩兜底文案。
     * 作者至少能用现有证据产出一份交付物，因此改为把作者派出去。
     */
    @Test
    void illegalRoutingAtTheAntiStarvationTriggerFallsBackToTheAuthorInsteadOfFailing() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        for (int round = 0; round < contract.guardrails().maxRounds() - 1; round++) {
            guardrail.checkBeforeRouteStep("contract_supervisor");
        }
        StubChatModel model = replies("not-json", "{\"agent\":\"unknown\"}", "still-not-json");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("最后一轮：模型不给合法目标也必须把作者派出去，而不是让整图降级")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(model.calls()).isEqualTo(3);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, FINAL_AUTHOR);
        assertThat(recorder.last(AgentTrajectoryEvent.ROUTE).decision())
                .as("反饿死兜底同样要可审计")
                .contains("兜底", FINAL_AUTHOR);
    }

    /**
     * 反饿死判定取本次决策<strong>开始时</strong>的快照：三次重试中途把剩余调用花到让位线以内，
     * 也仍然是路由失败（显式降级），不会翻转成作者兜底——「路由闭集失败必须显式降级」这条既有合同
     * （{@code GuardrailTest.providerAndRoutingExitsAlsoReportANonEmptyFailureKind}）不能被静默改掉。
     *
     * <p><strong>这条用例真的区分</strong>：把已用调用推到「剩余 15」——正好在让位线 14 的上方，
     * 三次重试之后落到 12，也就是<em>决策结束时已经越线</em>的位置。若实现改成重试之后再判一次，
     * 这里会变成作者兜底、异常不再抛出，用例立刻失败。</p>
     */
    @Test
    void theAntiStarvationTriggerIsSampledAtTheDecisionStartNotAfterTheRetries() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        // 剩余 15 > 让位线 14：本次决策开始时反饿死<strong>未</strong>成立。
        for (int used = 0; used < contract.guardrails().maxLlmCalls() - 15; used++) {
            guardrail.checkBeforeModelStep("contract_supervisor");
        }
        StubChatModel model = replies("not-json", "not-json", "not-json");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Throwable failure = catchThrowable(
                () -> action.apply(stateWith("expert_a_output", "已产出的事实摘要"), null));

        assertThat(failure).isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("Supervisor returned no legal target after 3 calls");
        assertThat(guardrail.tripped()).as("路由失败不是护栏触发").isEmpty();
        assertThat(model.calls()).isEqualTo(3);
    }

    /**
     * <strong>R23 的不变量</strong>：下限只允许在「扣掉一次最坏下限决策之后仍付得起作者那一轮」的
     * 位置开始，即 {@code remaining - FLOOR_DECISION_MAX_CALLS >= AUTHOR_DELIVERY_CALL_RESERVE}。
     *
     * <p>边界两侧各断言一次（契约只描述可观察行为，不引用私有常量）：</p>
     * <ol>
     *   <li>剩余 14（= 让位线）：反饿死触发，模型即使选合法专家也被改道到作者；</li>
     *   <li>剩余 15（= 让位线 + 1）：下限仍然取证 —— 最坏一次决策（5）之后仍剩 10，
     *       大于作者那一轮所需的最坏 9（3 次路由重试 + 生成 1 + 收敛路由 3 + 重试 1 + 格式化 1）。</li>
     * </ol>
     */
    @Test
    void theFloorMayOnlyStartWhileTheAuthorReserveSurvivesItsWorstCase() {
        AgentGraphDefinition contract = toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING");

        // ① 剩余 14：正好在让位线上，作者必须拿到一轮，下限不取证。
        AgentTrajectoryRecorder atReserve = recorder();
        AgentGraphGuardrail reserveGuardrail = AgentGraphGuardrail.of(contract, atReserve);
        for (int used = 0; used < contract.guardrails().maxLlmCalls() - 14; used++) {
            reserveGuardrail.checkBeforeModelStep("contract_supervisor");
        }
        StubChatModel expertChoice = replies("{\"agent\":\"expert_a\"}");
        Command atBoundary = new TracedSupervisorEdgeAction(
                contract, traced(expertChoice), atReserve, reserveGuardrail)
                .apply(state(false), null).join();

        assertThat(atBoundary.gotoNode())
                .as("剩余正好等于让位线：作者被强制派发，下限不得再花调用")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(expertChoice.calls()).isEqualTo(1);

        // ② 剩余 15：让位线上方一次调用，下限仍可取证（最坏决策之后仍剩 10 ≥ 作者那一轮 9）。
        AgentTrajectoryRecorder aboveReserve = recorder();
        AgentGraphGuardrail floorGuardrail = AgentGraphGuardrail.of(contract, aboveReserve);
        for (int used = 0; used < contract.guardrails().maxLlmCalls() - 15; used++) {
            floorGuardrail.checkBeforeModelStep("contract_supervisor");
        }
        StubChatModel floorChoice = replies("{\"agent\":\"expert_a\"}");
        Command above = new TracedSupervisorEdgeAction(
                contract, traced(floorChoice), aboveReserve, floorGuardrail)
                .apply(state(false), null).join();

        assertThat(above.gotoNode())
                .as("剩余高于让位线：下限照常取证（模型自己选的合法专家）")
                .isEqualTo("expert_a");
        assertThat(systemText(floorChoice, 0))
                .as("下限生效时闭集里没有作者")
                .doesNotContain(FINAL_AUTHOR);
    }

    /**
     * 小预算图的语义是<strong>显式</strong>的：{@code maxLlmCalls} 放不下「一次最坏下限决策（5）
     * + 作者那一轮所需的决策起点预留（9）」时 —— 也就是连让位线本身
     * （{@code FLOOR_CALL_BUDGET_FLOOR}，{@code FLOOR_DECISION_MAX_CALLS + AUTHOR_DELIVERY_CALL_RESERVE
     * = 5 + 9 = 14}）都装不下时 —— ①下限整轮关闭（不取证、不花预算），作者仍然可选；
     * ②预算维度的反饿死触发不启用，否则每一次路由都会被强制改道到作者，路由闭集失败的显式降级合同
     * 也会被悄悄改掉（{@code GuardrailTest} 的 8 次调用 fixture 正是这个形状）。</p>
     */
    @Test
    void aBudgetTooSmallForTheFloorNeitherGathersEvidenceNorForcesTheAuthor() {
        AgentGraphDefinition contract = smallBudgetDefinition(8);

        // ① 下限关闭：模型选作者是合法的（作者在闭集里），一次调用就派发。
        //    注意必须带真实护栏：小预算语义只在真的有一条调用预算时存在。
        AgentTrajectoryRecorder firstRecorder = recorder();
        AgentGraphGuardrail firstGuardrail = AgentGraphGuardrail.of(contract, firstRecorder);
        StubChatModel authorChoice = replies("{\"agent\":\"author\"}");
        Command command = new TracedSupervisorEdgeAction(
                contract, traced(authorChoice), firstRecorder, firstGuardrail)
                .apply(state(false), null).join();
        assertThat(command.gotoNode())
                .as("小预算图不取证：作者与 FINISH 都留在闭集里")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(authorChoice.calls()).isEqualTo(1);
        assertThat(systemText(authorChoice, 0)).contains(FINAL_AUTHOR, AgentGraphBuilder.FINISH_TARGET);

        // ② 预算维度不触发：三次非法值仍然是路由失败（显式降级），不是作者兜底。
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        StubChatModel garbage = replies("not-json", "not-json", "not-json");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(garbage), recorder, guardrail);

        Throwable failure = catchThrowable(() -> action.apply(state(false), null));

        assertThat(failure).isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("Supervisor returned no legal target after 3 calls");
        assertThat(guardrail.tripped()).isEmpty();
    }

    /**
     * 闭集里一个可派专家都不剩时（这里：带工具的专家存在但不在 {@code allowed_targets} 里），
     * 作者必须重新可选——否则模型无处可去，图只会空转。
     */
    @Test
    void whenNoExpertRemainsTheFinalAuthorIsSelectableAgain() {
        StubChatModel model = replies("{\"agent\":\"author\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                toolBearingDefinition(Set.of(FINAL_AUTHOR, AgentGraphBuilder.FINISH_TARGET),
                        "COACH_TEACHING"),
                traced(model), recorder());

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("带工具的专家不在闭集里 ⇒ 下限让位，作者仍是唯一出路")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(model.calls()).isEqualTo(1);
        assertThat(systemText(model, 0))
                .contains("Allowed targets:", FINAL_AUTHOR, AgentGraphBuilder.FINISH_TARGET);
    }

    @Test
    void lockedFinalAuthorIsRemovedFromAllowedTargets() {
        StubChatModel model = replies("{\"agent\":\"author\"}");
        TracedSupervisorEdgeAction action = action(model, CLOSED_SET, recorder());

        assertThatThrownBy(() -> action.apply(state(true), null))
                .isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("final author is locked");
        assertThat(model.calls())
                .as("锁定请求必须立刻拒绝：不重试，也不改选另一个专家")
                .isEqualTo(1);
    }

    /**
     * 锁定之后模型仍能看到闭集（作者已从中移除），但它挑专家时会被收口改道到 FINISH——
     * 交稿即定稿，继续跑专家没有收益。断言模型**仍然只被调用一次**：收口发生在路由之后，
     * 不额外消耗一次模型调用。
     */
    @Test
    void afterTheLockExpertsAreNoLongerRoutableAndTheGraphCloses() {
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");

        Command command = action(model, CLOSED_SET, recorder()).apply(state(true), null).join();

        assertThat(command.gotoNode())
                .as("交付物已定稿 → 收尾，不再派发专家")
                .isEqualTo("FINISH");
        assertThat(model.calls()).isEqualTo(1);
        assertThat(systemText(model, 0))
                .contains("Allowed targets:", "expert_a", "FINISH")
                .doesNotContain(FINAL_AUTHOR);
    }

    @Test
    void graphAgentTypeIsGoalContextAndNeverFiltersTheYamlClosedSet() {
        StubChatModel model = replies("{\"agent\":\"FINISH\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                definition(CLOSED_SET, "COACH_TEACHING"), traced(model), recorder());

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("作者还没跑过，因此 FINISH 被改道到作者")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(userText(model, 0)).contains("COACH_TEACHING");
        assertThat(systemText(model, 0))
                .contains("Allowed targets:", "expert_a", FINAL_AUTHOR, "FINISH");
    }

    /**
     * <strong>2026-09-18 线上 run 99</strong>：路由调用被预算拒绝时，必须<strong>登记护栏并改道 finalize</strong>，
     * 绝不能让 {@code DeadlineExceededException} 冒泡。
     *
     * <p>冒泡的后果是 {@code AgentGraphRegistry.degradeAfterAbort}：整张图就地结束，
     * <strong>finalize 与作者一次都不跑</strong>——run 99 的轨迹里 {@code operations_author} 一个事件都没有，
     * 交付物只剩兜底文案，而作者当时其实还握着 30 秒专属预留。</p>
     */
    @Test
    void aRefusedRouteCallIsRegisteredAsDeadlineAndRoutedToFinalizeInsteadOfAborting() {
        AgentGraphDefinition contract = definition(CLOSED_SET, "COACH_TEACHING");
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder());
        ChatModel refusing = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                throw new DeadlineExceededException("routing_contract_graph", "contract_supervisor",
                        Duration.ZERO, AgentGraphRunContext.MINIMUM_VIABLE_TIMEOUT);
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.error(new UnsupportedOperationException());
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
            }
        };
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract,
                new TracedChatModel(refusing, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                recorder(), guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("被拒的路由必须去 finalize（作者才有机会跑），而不是让图就地结束")
                .isEqualTo("FINISH");
        assertThat(guardrail.tripped())
                .as("必须登记成 maxDeadline 护栏，运行才会如实降级")
                .isEqualTo(AgentGraphGuardrail.MAX_DEADLINE);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.GUARDRAIL_TRIPPED,
                AgentGraphGuardrail.MAX_DEADLINE);
    }

    /**
     * <strong>2026-09-18 线上 run 116</strong>：轮次将尽、作者还没跑过时，必须把作者派出去，
     * 而不是继续按模型的意思挑专家直到 {@code maxRounds} 截停。
     *
     * <p>实测形状：学生图 run 116 用满 16 轮 / 34 次调用，作者一次都没跑，30 秒专属预留原封不动
     * 浪费掉，交付物只剩 156 字的兜底文案。</p>
     */
    @Test
    void theAuthorIsDispatchedBeforeTheRoundBudgetRunsOut() {
        AgentGraphDefinition contract = definition(CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        // 把轮次推到上限：这一轮就是最后一轮。
        for (int i = 0; i < contract.guardrails().maxRounds(); i++) {
            guardrail.checkBeforeRouteStep("contract_supervisor");
        }
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("最后一轮不能再挑专家：作者还没跑，交付物就靠它")
                .isEqualTo(FINAL_AUTHOR);
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, FINAL_AUTHOR);
    }

    /**
     * <strong>2026-09-18 交稿即收尾</strong>：作者已经产出（{@code final_author_locked}）之后，
     * 即便模型还想继续挑专家，也必须直接收尾——专家不能再覆盖交付物，继续跑只会把轮次烧到
     * {@code maxRounds}，把一份已经写好的交付物标成降级（线上学员 run 149 就是这个形状）。
     */
    @Test
    void afterTheAuthorDeliveredTheGraphClosesInsteadOfRunningMoreExperts() {
        AgentGraphDefinition contract = definition(CLOSED_SET, "COACH_TEACHING");
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(contract, recorder);
        StubChatModel model = replies("{\"agent\":\"expert_a\"}");
        TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                contract, traced(model), recorder, guardrail);

        Command command = action.apply(state(true), null).join();

        assertThat(command.gotoNode())
                .as("交付物已定稿：不能再派发专家，直接收尾")
                .isEqualTo("FINISH");
        assertThat(command.update()).containsEntry(AgentGraphStateKeys.DECISIONS, "FINISH");
    }

    @Test
    void anEmptyModelOutputIsIllegalAndNeverBecomesATarget() {
        StubChatModel model = replies("", "", "");
        AgentTrajectoryRecorder recorder = recorder();

        Throwable failure = catchThrowable(() -> action(model, CLOSED_SET, recorder).apply(state(false), null));

        assertThat(failure).isInstanceOf(GraphRoutingException.class);
        assertThat(failure.getMessage()).contains("Supervisor returned no legal target after 3 calls", "<empty>");
        assertThat(model.calls()).isEqualTo(3);
        assertThat(recorder.events()).hasSize(3);
    }

    @Test
    void aTargetMentionedInReasoningBeforeTheConclusionDoesNotHijackTheDecision() {
        // Task 5 遗留项：左到右第一个 "agent" 子串会被推理文本里的提及劫持。
        StubChatModel model = replies("我先考虑 {\"agent\":\"author\"}，但它没有事实依据，"
                + "最终决定 {\"agent\":\"expert_a\"}");

        Command command = action(model, CLOSED_SET, recorder()).apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("结论是最后一个对象，推理里的提及不算数")
                .isEqualTo("expert_a");
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void aTargetMentionedInAStringValueDoesNotHijackTheTopLevelDecision() {
        StubChatModel model = replies("{\"reason\":\"他提到 \\\"agent\\\":\\\"author\\\"，但那是引用，"
                + "我们仍然需要事实\",\"agent\":\"expert_a\"}");

        Command command = action(model, CLOSED_SET, recorder()).apply(state(false), null).join();

        assertThat(command.gotoNode())
                .as("字符串值里的转义提及不是顶层 agent 字段")
                .isEqualTo("expert_a");
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void aTargetMentionedInANestedObjectDoesNotHijackTheTopLevelDecision() {
        StubChatModel model = replies("{\"note\":{\"agent\":\"author\"},\"agent\":\"expert_a\"}");

        Command command = action(model, CLOSED_SET, recorder()).apply(state(false), null).join();

        assertThat(command.gotoNode()).isEqualTo("expert_a");
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void aTruncatedConclusionAfterAMentionIsIllegalAndNeverFallsBackToTheMention() {
        // 尾部 JSON 被截断：最后那个“平衡”对象其实是推理里的提及，不能当成结论。
        String truncated = "我先考虑 {\"agent\":\"expert_a\"}，但真正要写的是 {\"agent\":\"author\"";
        StubChatModel model = replies(truncated, truncated, "{\"agent\":\"FINISH\"}");

        // state(true)：作者已上锁，因此这次 FINISH 被原样尊重（本轮验证的是"截断值判非法、不改选提及"）。
        Command command = action(model, CLOSED_SET, recorder()).apply(state(true), null).join();

        assertThat(command.gotoNode())
                .as("截断的结论判非法并重试；第三次的合法对象才被接受")
                .isEqualTo("FINISH");
        assertThat(model.calls())
                .as("前两次截断的结论各算一次非法值")
                .isEqualTo(3);
    }

    @Test
    void aTruncatedConclusionThatNeverRecoversFailsInsteadOfRoutingToTheMention() {
        String truncated = "先提 {\"agent\":\"expert_a\"}，结论 {\"agent\":\"author\"";

        Throwable failure = catchThrowable(
                () -> action(replies(truncated, truncated, truncated), CLOSED_SET, recorder())
                        .apply(state(false), null));

        assertThat(failure).isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("Supervisor returned no legal target after 3 calls");
    }

    @Test
    void aJsonObjectWrappedInAMarkdownFenceIsStillAccepted() {
        StubChatModel model = replies("```json\n{\"agent\":\"FINISH\"}\n```");

        Command command = action(model, CLOSED_SET, recorder()).apply(state(true), null).join();

        assertThat(command.gotoNode()).isEqualTo("FINISH");
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void routingFailureRedactsSensitiveModelEchoes() {
        StubChatModel model = replies(SENSITIVE_OUTPUT, SENSITIVE_OUTPUT, SENSITIVE_OUTPUT);

        Throwable failure = catchThrowable(() -> action(model, CLOSED_SET, recorder()).apply(state(false), null));

        assertThat(failure).isInstanceOf(GraphRoutingException.class);
        assertThat(failure.getMessage())
                .as("异常信息不得回显模型输出里的敏感值")
                .doesNotContain("13800138000")
                .doesNotContain("teacher@example.com")
                .contains("[已隐藏]");
        assertThat(failure.getMessage())
                .as("异常信息里也不允许出现 prompt 文本或用户输入")
                .doesNotContain(SUPERVISOR_SYSTEM_PROMPT)
                .doesNotContain(SUPERVISOR_INSTRUCTION)
                .doesNotContain("跑一次闭集路由");
        assertThat(userText(model, 1))
                .as("喂回模型的非法值同样必须先脱敏")
                .doesNotContain("13800138000")
                .doesNotContain("teacher@example.com")
                .contains("[已隐藏]");
    }

    @Test
    void routingRunsOnThePrimaryGraphChatModelBeanWithoutDashScopeTraffic() {
        GraphTestContext graphContext = new GraphTestContext();
        graphContext.run(context -> {
            ChatModel nativeModel = context.getBean("dashScopeChatModel", ChatModel.class);
            when(nativeModel.call(any(Prompt.class)))
                    .thenReturn(response("{\"agent\":\"expert_a\"}"));
            ChatModel graphModel = graphContext.graphModelForGraphRuntime(context);

            assertThat(graphContext.graphModelBeanName(context))
                    .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN);
            assertThat(graphModel).isInstanceOf(TracedChatModel.class);

            AgentTrajectoryRecorder recorder = recorder();
            TracedSupervisorEdgeAction action = new TracedSupervisorEdgeAction(
                    definition(CLOSED_SET, "STUDENT_DRIVING"), (TracedChatModel) graphModel, recorder);

            Command command = action.apply(state(false), null).join();

            assertThat(command.gotoNode()).isEqualTo("expert_a");
            assertThat(recorder.events()).extracting(AgentTrajectoryEvent::model)
                    .containsExactly(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
            verify(nativeModel, times(1)).call(any(Prompt.class));
        });
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static TracedSupervisorEdgeAction action(ChatModel delegate,
                                                     Set<String> allowedTargets,
                                                     AgentTrajectoryRecorder recorder) {
        return new TracedSupervisorEdgeAction(definition(allowedTargets, "STUDENT_DRIVING"),
                traced(delegate), recorder);
    }

    /** 取证下限用例的动作：两位带工具、尚未产出的专家。 */
    private static TracedSupervisorEdgeAction floorAction(ChatModel delegate,
                                                          AgentTrajectoryRecorder recorder) {
        return new TracedSupervisorEdgeAction(toolBearingDefinition(FLOOR_CLOSED_SET, "STUDENT_DRIVING"),
                traced(delegate), recorder);
    }

    /**
     * 与 {@link #definition} 同形状，但两位专家都<strong>带工具</strong>：取证下限只在
     * 「还有带工具、尚未产出的专家」时才生效，这是生产四张图的形状。
     */
    private static AgentGraphDefinition toolBearingDefinition(Set<String> allowedTargets, String agentType) {
        return toolBearingDefinition(allowedTargets, agentType, 24);
    }

    /** 同上，但 {@code maxLlmCalls} 可调（小预算语义用例要 8：放不下一次最坏下限决策 + 作者那一轮）。 */
    private static AgentGraphDefinition toolBearingDefinition(Set<String> allowedTargets,
                                                              String agentType,
                                                              int maxLlmCalls) {
        return new AgentGraphDefinition(
                "routing_contract_graph",
                "STUDENT",
                agentType,
                new AgentGraphDefinition.Supervisor("contract_supervisor", SUPERVISOR_SYSTEM_PROMPT,
                        SUPERVISOR_INSTRUCTION, List.copyOf(allowedTargets)),
                List.of(
                        new AgentGraphDefinition.Expert("expert_a", "契约专家 A", "输出事实。",
                                "expert_a_output", List.of("CONTRACT_FACT_TOOL"), false),
                        new AgentGraphDefinition.Expert("expert_b", "契约专家 B", "输出事实。",
                                "expert_b_output", List.of("CONTRACT_FACT_TOOL"), false),
                        new AgentGraphDefinition.Expert(FINAL_AUTHOR, "契约最终作者", "输出交付物。",
                                "author_output", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, maxLlmCalls, 60000));
    }

    /** 小预算图：{@code maxLlmCalls} 放不下「一次最坏下限决策 + 作者那一轮的决策起点预留」。 */
    private static AgentGraphDefinition smallBudgetDefinition(int maxLlmCalls) {
        return toolBearingDefinition(FLOOR_CLOSED_SET, "COACH_TEACHING", maxLlmCalls);
    }

    private static TracedChatModel traced(ChatModel delegate) {
        return new TracedChatModel(delegate, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
    }

    private static AgentGraphDefinition definition(Set<String> allowedTargets, String agentType) {
        return new AgentGraphDefinition(
                "routing_contract_graph",
                "STUDENT",
                agentType,
                new AgentGraphDefinition.Supervisor("contract_supervisor", SUPERVISOR_SYSTEM_PROMPT,
                        SUPERVISOR_INSTRUCTION, List.copyOf(allowedTargets)),
                List.of(
                        new AgentGraphDefinition.Expert("expert_a", "契约专家", "输出事实。",
                                "expert_a_output", List.of(), false),
                        new AgentGraphDefinition.Expert(FINAL_AUTHOR, "契约最终作者", "输出交付物。",
                                "author_output", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60000));
    }

    private static AgentTrajectoryRecorder recorder() {
        return new AgentTrajectoryRecorder("routing_contract_graph", "STUDENT");
    }

    private static OverAllState state(boolean finalAuthorLocked) {
        Map<String, Object> initial = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState("跑一次闭集路由", "author_output"));
        initial.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, finalAuthorLocked);
        return new OverAllState(initial);
    }

    /** 初始状态 + 一份专家产出（证据就绪的判据读的就是这些 output key）。 */
    private static OverAllState stateWith(String outputKey, String value) {
        Map<String, Object> initial = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState("跑一次闭集路由", "author_output"));
        initial.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, false);
        initial.put(outputKey, value);
        return new OverAllState(initial);
    }

    private static StubChatModel replies(String... replies) {
        return new StubChatModel(replies);
    }

    private static String systemText(StubChatModel model, int callIndex) {
        return model.prompt(callIndex).getInstructions().get(0).getText();
    }

    private static String userText(StubChatModel model, int callIndex) {
        return model.prompt(callIndex).getInstructions().get(1).getText();
    }

    private static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    /** 离线脚本模型：按调用顺序回放固定回复，绝不访问网络。 */
    static final class StubChatModel implements ChatModel {

        private final Deque<String> replies;
        private final List<Prompt> prompts = new ArrayList<>();

        StubChatModel(String... replies) {
            this.replies = new ArrayDeque<>(List.of(replies));
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            if (replies.isEmpty()) {
                throw new IllegalStateException("路由脚本已耗尽，但仍要求第 " + prompts.size() + " 次模型调用");
            }
            return response(replies.poll());
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        int calls() {
            return prompts.size();
        }

        Prompt prompt(int callIndex) {
            return prompts.get(callIndex);
        }
    }
}
