package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.Command;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.GraphRoutingException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.runtime.TracedSupervisorEdgeAction;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 9 的 final author 锁合同（设计 §6.4 / §12.2）。
 *
 * <p><b>锁是原子且权威的</b>：final author 写出唯一 output key 的那一刻，
 * {@code final_author_locked=true} 与 {@code final_author_key=<该键>} 在<em>同一个状态更新</em>里
 * 一起落盘；Supervisor 的合法目标集随即移除该 author；{@code finalize} 只读
 * {@code final_author_key}，<strong>绝不</strong>从 {@code messages} 里猜最后一条。</p>
 *
 * <p><b>被证明的行为</b>：</p>
 * <ol>
 *   <li>锁定后再路由到该 author 被<em>当次拒绝</em>（不重试、不改选），且原有交付物原值不变；</li>
 *   <li>拒绝发生在任何模型调用之前（第 1 次就终结，不是“试 3 次再说”）；</li>
 *   <li>锁定后的闭集渲染里不再出现该 author；</li>
 *   <li>完整图上：作者产出 → 上锁 → 下一次路由只能 FINISH，交付物仍是作者写下的原文；</li>
 *   <li>换一个“最后一条 messages”也会被忽略：交付物只认 {@code final_author_key}。</li>
 * </ol>
 */
class FinalAuthorLockoutTest {

    private static final String AUTHOR = "t9_author";
    private static final String AUTHOR_ROUTE = "{\"agent\":\"" + AUTHOR + "\"}";
    private static final String FINISH_ROUTE = "{\"agent\":\"FINISH\"}";

    @Test
    void finalOutputCannotBeReplacedAfterAuthorLock() {
        OverAllState state = authorOutput("original");

        assertThatThrownBy(() -> routeAgainToAuthor(state))
                .as("锁定后再次请求该 final author 必须当次拒绝")
                .isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("final author is locked")
                .hasMessageContaining(AUTHOR);

        assertThat(state.value(DegradeTestHarness.DELIVERY_KEY, ""))
                .as("被拒绝的第二次尝试不得改写已有交付物")
                .isEqualTo("original");
    }

    /**
     * 锁定请求是“立刻拒绝、不重试”：路由器不为已上锁的 author 追问第二次，
     * 更不会改选另一个专家把已有交付物顶掉。
     */
    @Test
    void theLockedAuthorIsRejectedBeforeAnyModelCall() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route(AUTHOR_ROUTE, AUTHOR_ROUTE, AUTHOR_ROUTE);
        TracedSupervisorEdgeAction action = edgeAction(model);

        assertThatThrownBy(() -> action.apply(authorOutput("original"), null))
                .isInstanceOf(GraphRoutingException.class)
                .hasMessageContaining("final author is locked");

        assertThat(model.calls())
                .as("锁定请求当次终结：不重试（生产路由器对非法值本来可以追问 3 次）")
                .isEqualTo(1);
    }

    @Test
    void theRenderedClosedSetNoLongerContainsTheLockedAuthor() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"FINISH\"}");
        TracedSupervisorEdgeAction action = edgeAction(model);

        Command command = action.apply(authorOutput("original"), null).join();

        assertThat(command.gotoNode()).isEqualTo("FINISH");
        String system = model.prompts().get(0).getInstructions().get(0).getText();
        assertThat(system)
                .as("合法闭集渲染里不再出现已上锁的 final author")
                .contains("Allowed targets:", "FINISH")
                .doesNotContain(AUTHOR);
    }

    /**
     * 完整图上的锁：作者交付 → 上锁 → 下一次路由只能 FINISH，且交付物是作者的原文。
     *
     * <p>脚本模型的第二次路由决策<em>故意</em>再次请求该作者，用来证明“模型再要也不给”：
     * 生产路由器把它当次拒绝（{@link FinalAuthorLockoutTest#finalOutputCannotBeReplacedAfterAuthorLock}
     * 直接断言这一条），因此图上只剩 FINISH 这一条合法出路，交付物不被改写。</p>
     */
    @Test
    void theLockSurvivesASecondRoutingAttemptOnTheRealGraphAndTheOriginalOutputRemains() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"" + AUTHOR + "\"}", "{\"agent\":\"FINISH\"}")
                .expert("original");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证 final author 锁");

        assertThat(result.delivery())
                .as("上锁后的第二次路由不得改写交付物")
                .isEqualTo("original");
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.FINALIZE);
        assertThat(result.orchestration().finalAuthor()).isEqualTo(AUTHOR);
        assertThat(result.status())
                .as("锁后正常收敛，不是降级")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    /**
     * 锁之后的<strong>正常</strong>出路：Supervisor 看到闭集里已经没有该作者，于是返回 FINISH，
     * 图正常收敛，交付物是作者原文。
     */
    @Test
    void aLockedGraphConvergesToFinishInsteadOfOverwritingTheDelivery() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"" + AUTHOR + "\"}", "{\"agent\":\"FINISH\"}")
                .expert("original");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证锁后收敛");

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.delivery()).isEqualTo("original");
        assertThat(result.orchestration().guardrailTripped()).isEmpty();
    }

    /**
     * 交付物的唯一来源是 {@code final_author_key}，不是 {@code messages} 的最后一条。
     *
     * <p>做法：手工造一份“作者已产出并上锁、但 {@code messages} 最后一条是完全不同的诱饵文本”
     * 的状态，跑一遍真实图（路由直接 FINISH，因此没有任何专家会覆盖交付物），再读 recorder 里
     * finalize 事件记录的交付物 hash。它必须等于 {@code final_author_key} 的值，而不是诱饵。</p>
     */
    @Test
    void finalizeReadsOnlyTheFinalAuthorKeyAndNeverTheLastMessage() throws Exception {
        String authorText = "作者原文：只从 final_author_key 读";
        String decoy = "最后一条 message 的诱饵文本";
        AgentGraphDefinition definition = DegradeTestHarness.definition(8, 8, 60000L);
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route(FINISH_ROUTE);
        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                definition.graphId(), definition.roleCode());
        CompiledGraph graph = new AgentGraphBuilder(definition, traced, recorder).build();

        Map<String, Object> state = new LinkedHashMap<>(AgentGraphStateFactory.initialState(
                "验证交付物来源", DegradeTestHarness.DELIVERY_KEY));
        state.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, true);
        state.put(AgentGraphStateKeys.FINAL_AUTHOR_KEY, DegradeTestHarness.DELIVERY_KEY);
        state.put(DegradeTestHarness.DELIVERY_KEY, authorText);
        state.put(AgentGraphStateKeys.MESSAGES, List.of(new AssistantMessage(decoy)));

        OverAllState finalState = graph.invoke(state).orElseThrow();

        AgentTrajectoryEvent finalize = recorder.last(AgentTrajectoryEvent.FINALIZE);
        assertThat(finalize).as("finalize 必须已经运行").isNotNull();
        assertThat(model.expertCalls())
                .as("诱饵状态下的正常收敛不该惊动任何专家：交付物只来自 final_author_key")
                .isZero();
        assertThat(finalize.outputHash())
                .as("finalize 记录的交付物 hash 必须等于 final_author_key 的值")
                .isEqualTo(AgentTrajectoryRecorder.hashOf(authorText))
                .isNotEqualTo(AgentTrajectoryRecorder.hashOf(decoy));
        assertThat(finalize.outputKey()).isEqualTo(DegradeTestHarness.DELIVERY_KEY);
        assertThat(String.valueOf(finalState.value(DegradeTestHarness.DELIVERY_KEY, "")))
                .as("finalize 把交付物固定回 final_author_key 指向的 output key")
                .isEqualTo(authorText);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static Command routeAgainToAuthor(OverAllState state) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"" + AUTHOR + "\"}", "{\"agent\":\"" + AUTHOR + "\"}",
                        "{\"agent\":\"" + AUTHOR + "\"}");
        return edgeAction(model).apply(state, null).join();
    }

    private static TracedSupervisorEdgeAction edgeAction(DegradeTestHarness.ScriptedChatModel model) {
        AgentGraphDefinition definition = DegradeTestHarness.definition(8, 8, 60000L);
        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                definition.graphId(), definition.roleCode());
        return new TracedSupervisorEdgeAction(definition, traced, recorder);
    }

    /** 一份“作者已产出并上锁”的状态：{@code final_author_locked} 与 output key 同时就位。 */
    private static OverAllState authorOutput(String delivery) {
        Map<String, Object> initial = new LinkedHashMap<>(
                AgentGraphStateFactory.initialState("验证 final author 锁", DegradeTestHarness.DELIVERY_KEY));
        initial.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, true);
        initial.put(AgentGraphStateKeys.FINAL_AUTHOR_KEY, DegradeTestHarness.DELIVERY_KEY);
        initial.put(DegradeTestHarness.DELIVERY_KEY, delivery);
        initial.put(AgentGraphStateKeys.MESSAGES, List.of());
        return new OverAllState(initial);
    }
}
