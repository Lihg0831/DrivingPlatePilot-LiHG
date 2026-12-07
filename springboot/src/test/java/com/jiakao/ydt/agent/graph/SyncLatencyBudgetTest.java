package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker;
import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 同步路径的 deadline 预算合同（设计 §12.1，计划 Task 8 Step 1 / §16.1
 * {@code SyncLatencyBudgetTest}）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>每次模型调用的 timeout 精确等于 {@code min(25s, 剩余预算 × 0.6)}；</li>
 *   <li>timeout 随剩余预算收缩；</li>
 *   <li>算出的额度低于 1 秒（{@link AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT}）时
 *       {@link DeadlineExceededException} 在联系 provider 之前抛出，provider 完全不被触碰——
 *       40 秒同步预算里已消耗 39 秒时 {@code min(25s, 1s × 0.6) = 600ms < 1s}，
 *       因此 brief Step 1 的场景就是“抛异常且 provider 看到的 timeout 为 0（{@code < 1s}）”——
 *       单个专家不可能吃掉整个请求预算，final author 始终留下至少一个完整生成额度；</li>
 *   <li>阈值是 {@code 1s ÷ 0.6 ≈ 1666.67ms}（向上取整 1667ms）：1666ms 拒绝、1667ms 允许；</li>
 *   <li>没有剩余 deadline 的运行上下文（例如纯单元调用）不做 deadline 收缩，行为与 M1 一致。</li>
 * </ol>
 *
 * <p>timeout 是<strong>调用前授给 provider 的墙钟额度</strong>，由 {@link AgentModelInvoker}
 * 缝在 delegate 外层执行：RC2 的 {@code DashScopeChatOptions} 没有 timeout 字段
 * （已用 {@code javap} 核对），所以它不能像 {@code model} 那样靠 options 传递。</p>
 */
class SyncLatencyBudgetTest {

    private static final String GRAPH_ID = "student_driving_graph";
    private static final String ROLE = "STUDENT";
    private static final String SUPERVISOR = "student_supervisor";
    private static final String EXPERT = "student_profile_expert";
    private static final String FINAL_AUTHOR = "study_plan_author";

    /** 设计 §12.1 的同步缺省预算。 */
    private static final Duration SYNC_BUDGET = Duration.ofSeconds(40);

    /** 单次 timeout 的上限（设计 §12.1：{@code min(25s, 剩余预算 × 0.6)}）。 */
    private static final Duration MAX_TIMEOUT = Duration.ofSeconds(25);

    /** 预算会按真实耗时（毫秒级）扣减，因此“剩余预算”断言允许 10ms 的观测误差。 */
    private static final Duration REMAINING_TOLERANCE = Duration.ofMillis(10);

    /** {@code min(25s, remaining × 0.6)} 是纯函数，这里逐点锁定公式本身。 */
    @Test
    void timeoutFormulaIsTheDocumentedMinimumOfTwentyFiveSecondsAndSixtyPercent() {
        assertThat(AgentGraphRunContext.timeoutFor(SYNC_BUDGET)).isEqualTo(Duration.ofSeconds(24));
        assertThat(AgentGraphRunContext.timeoutFor(Duration.ofSeconds(10))).isEqualTo(Duration.ofSeconds(6));
        assertThat(AgentGraphRunContext.timeoutFor(Duration.ofSeconds(1))).isEqualTo(Duration.ofMillis(600));
        assertThat(AgentGraphRunContext.timeoutFor(Duration.ofSeconds(100))).isEqualTo(MAX_TIMEOUT);
        assertThat(AgentGraphRunContext.timeoutFor(Duration.ofMillis(925))).isEqualTo(Duration.ofMillis(555));
    }

    @Test
    void fullRemainingBudgetGrantsTheProviderTheCappedTimeout() {
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        model.call(new Prompt("route now"), scope(recorder, SUPERVISOR));

        assertThat(invoker.interactions()).hasSize(1);
        // min(25s, 40s × 0.6) = min(25s, 24s) = 24s
        assertThat(invoker.interactions().get(0).timeout()).isEqualTo(Duration.ofSeconds(24));
        assertThat(invoker.interactions().get(0).remaining()).isEqualTo(SYNC_BUDGET);
        assertThat(invoker.interactions().get(0).graphId())
                .as("invoker 拿到真实图 ID")
                .isEqualTo(GRAPH_ID);
        assertThat(invoker.interactions().get(0).agent())
                .as("invoker 拿到真实节点名")
                .isEqualTo(SUPERVISOR);
        // 调用立刻返回，未消耗的额度必须原样归还。
        assertThat(runContext.remaining()).isCloseTo(SYNC_BUDGET, REMAINING_TOLERANCE);
    }

    @Test
    void callTimeoutShrinksAsTheRemainingBudgetShrinks() {
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        model.call(new Prompt("first route"), scope(recorder, SUPERVISOR));
        Duration firstTimeout = invoker.interactions().get(0).timeout();

        runContext.advance(Duration.ofSeconds(30));

        model.call(new Prompt("second route"), scope(recorder, SUPERVISOR));
        Duration secondTimeout = invoker.interactions().get(1).timeout();

        assertThat(runContext.remaining()).isCloseTo(Duration.ofSeconds(10), REMAINING_TOLERANCE);
        // 剩余约 10s，按 min(25s, remaining × 0.6) 授出的 timeout 约 6s。
        assertThat(secondTimeout)
                .isCloseTo(Duration.ofSeconds(6), REMAINING_TOLERANCE)
                .isLessThan(firstTimeout);
    }

    @Test
    void eachCallUsesRemainingBudgetAndNeverConsumesWholeSyncDeadline() {
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        // brief Step 1 的字面场景：40 秒预算里已经消耗 39 秒，只剩 1 秒。
        runContext.advance(Duration.ofSeconds(39));

        assertThatThrownBy(() -> model.call(new Prompt("last chance"), scope(recorder, FINAL_AUTHOR)))
                .isInstanceOf(DeadlineExceededException.class);

        assertThat(invoker.interactions())
                .as("min(25s, 1s × 0.6) = 600ms 低于 1 秒最小可用额度：provider 完全不该被触碰")
                .isEmpty();
        assertThat(runContext.remaining())
                .as("被拒的调用不扣预算：剩余预算原样留给 final author")
                .isEqualTo(Duration.ofSeconds(1));
    }

    /**
     * 最小可用额度的边界：{@code remaining × 0.6} 恰好跨过 1 秒。
     *
     * <p>阈值是 {@code MINIMUM_VIABLE_TIMEOUT ÷ 0.6 ≈ 1666.67ms}：
     * 剩余 1666ms 时额度是 {@code 1666ms × 0.6 = 999ms}（拒绝），
     * 剩余 1667ms 时额度是 {@code 1667ms × 0.6 = 1000.2ms}（允许，且授出值精确等于公式值）。</p>
     */
    @Test
    void callsBelowTheMinimumViableTimeoutAreRefusedWithoutTouchingTheProvider() {
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        advanceTo(runContext, Duration.ofMillis(1666));

        assertThatThrownBy(() -> model.call(new Prompt("too tight"), scope(recorder, FINAL_AUTHOR)))
                .isInstanceOf(DeadlineExceededException.class)
                .satisfies(failure -> assertThat(((DeadlineExceededException) failure)
                        .minimumViableTimeout())
                        .as("异常里带出被击穿的最小可用额度")
                        .isEqualTo(AgentGraphRunContext.MINIMUM_VIABLE_TIMEOUT));
        assertThat(invoker.interactions()).isEmpty();
        assertThat(runContext.remaining()).isEqualTo(Duration.ofMillis(1666));

        // 跨过阈值：剩余 1667ms → 额度 1000.2ms ≥ 1s，调用被允许。
        advanceTo(runContext, Duration.ofMillis(1667));

        model.call(new Prompt("just enough"), scope(recorder, FINAL_AUTHOR));

        assertThat(invoker.interactions()).hasSize(1);
        assertThat(invoker.interactions().get(0).timeout())
                .as("授出值仍然精确等于 min(25s, remaining × 0.6)")
                .isEqualTo(AgentGraphRunContext.timeoutFor(Duration.ofMillis(1667)))
                .isGreaterThanOrEqualTo(AgentGraphRunContext.MINIMUM_VIABLE_TIMEOUT);
    }

    /** 把运行上下文推进到指定的剩余预算；测试用它构造边界场景。 */
    private static void advanceTo(AgentGraphRunContext runContext, Duration target) {
        runContext.advance(runContext.remaining().minus(target));
    }

    @Test
    void everyGrantedTimeoutIsStrictlySmallerThanTheRemainingBudget() {
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        String[] experts = {EXPERT, SUPERVISOR, EXPERT, SUPERVISOR, FINAL_AUTHOR};
        for (String expert : experts) {
            runContext.advance(Duration.ofSeconds(4));
            model.call(new Prompt("turn for " + expert), scope(recorder, expert));
        }

        assertThat(invoker.interactions()).hasSize(experts.length);
        assertThat(invoker.interactions())
                .as("单个专家永远吃不掉整个请求预算")
                .allSatisfy(interaction -> assertThat(interaction.timeout())
                        .isLessThan(interaction.remaining()));
        assertThat(invoker.interactions())
                .allSatisfy(interaction -> assertThat(interaction.timeout())
                        .isLessThanOrEqualTo(MAX_TIMEOUT));
    }

    @Test
    void withoutARunContextNoDeadlineShrinkingHappens() {
        BudgetRecordingInvoker invoker = new BudgetRecordingInvoker();
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);

        model.call(new Prompt("plain call"), scope(recorder, EXPERT));

        assertThat(invoker.interactions()).hasSize(1);
        assertThat(invoker.interactions().get(0).timeout())
                .as("没有运行上下文时不做 deadline 收缩（M1/M2 行为保持不变）")
                .isEqualTo(AgentModelInvoker.UNBOUNDED);
    }

    /**
     * <strong>2026-09-18 线上根因（runs 117/121/122 的"神秘 30 秒"）</strong>：失败的调用必须归还
     * <em>没用到</em>的那部分额度，而不是把整份额度永久吃掉。
     *
     * <p>实测形状：每次 provider 尝试在约 12 秒被超时掐断并重试，而轨迹里<strong>没有任何事件</strong>
     * （失败不写 route/model 事件），因此"墙钟 47 秒、模型时间 17 秒、预算却报 0ms"里的 30 秒差额
     * 就来自这些失败尝试——它们各自把授出的整份额度（首次可达 25 秒）扣掉且不归还。
     * 于是一次 12 秒的超时能吃掉 25 秒预算，图上还没跑到作者就把 120 秒预算耗光了。</p>
     *
     * <p>正确口径与成功路径一致：只有<strong>真正花掉的时间</strong>记账。失败调用的实测耗时由
     * {@link AgentModelInvoker#remainingAfter} 给出（生产实现由
     * {@code DeadlineAwareInvoker} 注入真实墙钟）。</p>
     */
    @Test
    void aFailedCallRefundsTheGrantItDidNotSpend() {
        AgentGraphRunContext runContext = AgentGraphRunContext.of(Duration.ofSeconds(40));
        FailingInvoker invoker = new FailingInvoker(Duration.ofSeconds(20));
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        // 第一次：授出 min(25s, 40s × 0.6) = 24 秒，失败但只花掉 20 秒。
        assertThatThrownBy(() -> model.call(new Prompt("boom"), scope(recorder, EXPERT)))
                .isInstanceOf(ProviderBoom.class);

        assertThat(runContext.remaining())
                .as("失败只应吃掉实测的 20 秒：40 - 20 = 20 秒仍可用")
                .isEqualTo(Duration.ofSeconds(20));
        assertThat(runContext.reserved())
                .as("失败的调用不能继续占着额度")
                .isZero();
    }

    /** 失败发生在极短时间内时，几乎整份额度都应回来。 */
    @Test
    void aFastFailureRefundsAlmostTheWholeGrant() {
        AgentGraphRunContext runContext = AgentGraphRunContext.of(Duration.ofSeconds(40));
        FailingInvoker invoker = new FailingInvoker(Duration.ofMillis(50));
        TracedChatModel model = traced(invoker);
        AgentTrajectoryRecorder recorder = recorder(runContext);

        assertThatThrownBy(() -> model.call(new Prompt("boom"), scope(recorder, EXPERT)))
                .isInstanceOf(ProviderBoom.class);

        assertThat(runContext.remaining())
                .as("只花掉 50ms：其余 39.95 秒必须回来")
                .isEqualTo(Duration.ofMillis(39_950));
    }

    private static final class ProviderBoom extends RuntimeException {
        ProviderBoom() {
            super("provider failed");
        }
    }

    /** 每次调用都失败，并报告"实测耗时"，用来锁定失败路径的归还口径。 */
    private static final class FailingInvoker implements AgentModelInvoker {

        private final Duration consumed;

        private FailingInvoker(Duration consumed) {
            this.consumed = consumed;
        }

        @Override
        public ChatResponse invoke(String graphId, String agent, ChatModel delegate, Prompt prompt,
                                   Duration timeout, Duration remaining) {
            throw new ProviderBoom();
        }

        @Override
        public Duration remainingAfter(ChatModel delegate, Duration observed, ChatResponse response) {
            return consumed;
        }
    }

    private static TracedChatModel traced(BudgetRecordingInvoker invoker) {
        return traced((AgentModelInvoker) invoker);
    }

    /** 任意 invoker（含失败注入器）共用的装配入口。 */
    private static TracedChatModel traced(AgentModelInvoker invoker) {
        return new TracedChatModel(new UnusedDelegate(), "qwen-plus", invoker);
    }

    /**
     * <strong>接线证明（2026-09-18）</strong>：{@code guardrails.finalAuthorReserveMillis} 从
     * <em>生产 YAML</em> 一路流到运行预算——不是一个只被 getter 读过的配置键。
     *
     * <p>同时锁定分工：final author 的可用额度 = 剩余 + 预留，专家只有剩余。</p>
     */
    @Test
    void theProductionYamlReserveReachesTheRunBudgetAndOnlyTheAuthorCanSpendIt() throws Exception {
        TracedChatModel model = traced(new BudgetRecordingInvoker());

        for (AgentGraphDefinition definition
                : new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml")).load()) {
            AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                    definition.graphId(), definition.roleCode());

            new AgentGraphBuilder(definition, model, recorder)
                    .withDeadline(SYNC_BUDGET)
                    .build();

            AgentGraphRunContext context = recorder.runContext();
            String author = definition.experts().stream()
                    .filter(AgentGraphDefinition.Expert::finalAuthor)
                    .findFirst()
                    .orElseThrow()
                    .name();
            Duration reserve = Duration.ofMillis(
                    definition.guardrails().effectiveFinalAuthorReserveMillis(SYNC_BUDGET.toMillis()));

            assertThat(reserve)
                    .as("%s 在 40s 同步预算下应按 30%% 比例预留 12s（不再固定 30s 饿死专家）", definition.graphId())
                    .isEqualTo(Duration.ofSeconds(12));
            assertThat(Duration.ofMillis(
                    definition.guardrails().effectiveFinalAuthorReserveMillis(Duration.ofSeconds(120).toMillis())))
                    .as("%s 在 120s 异步预算下应夹紧至上限 30s", definition.graphId())
                    .isEqualTo(Duration.ofSeconds(30));
            assertThat(context.finalAuthorReserve())
                    .as("%s 的预留必须真的进入运行预算", definition.graphId())
                    .isEqualTo(reserve);
            assertThat(context.remaining())
                    .as("%s 的专家可用预算必须已扣除预留（40s-12s=28s）", definition.graphId())
                    .isEqualTo(SYNC_BUDGET.minus(reserve));
            assertThat(context.timeoutFor(context.remaining()))
                    .as("%s 的专家额度从 28s 可用预算计算（28s × 0.6 = 16.8s）", definition.graphId())
                    .isEqualTo(Duration.ofMillis(16_800));
            // 预留是"专属"的判据：把共享预算用光之后，作者仍然拿得到自己那一整份，
            // 而专家在被预扣过的额度上已经算不出可用额度——这正是 run 89/90/97/98 缺的那条保证。
            assertThat(AgentGraphRunContext.withFinalAuthorReserve(
                    SYNC_BUDGET, author, reserve).reserve(definition.graphId(), author).granted())
                    .as("%s 的作者在共享预算耗尽时仍拿得到足额预留", definition.graphId())
                    .isGreaterThanOrEqualTo(reserve);
        }
    }

    private static AgentTrajectoryRecorder recorder(AgentGraphRunContext runContext) {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useRunContext(runContext);
        return recorder;
    }

    private static AgentModelCallScope scope(AgentTrajectoryRecorder recorder, String agent) {
        return new AgentModelCallScope(GRAPH_ID, ROLE, agent, AgentTrajectoryEvent.MODEL, recorder);
    }

    /** 记录每次调用被授出的 timeout、授出时的剩余预算与调用身份；delegate 真的会被调用。 */
    private static final class BudgetRecordingInvoker implements AgentModelInvoker {

        private final List<Interaction> interactions = new ArrayList<>();

        @Override
        public ChatResponse invoke(String graphId, String agent, ChatModel delegate, Prompt prompt,
                                   Duration timeout, Duration remaining) {
            interactions.add(new Interaction(graphId, agent, timeout, remaining));
            return delegate.call(prompt);
        }

        @Override
        public Duration remainingAfter(ChatModel delegate, Duration observed, ChatResponse response) {
            // 不可测（0）时调用方会回退到墙钟；这里给整毫秒，让预算断言完全确定。
            return Duration.ofMillis(1);
        }

        List<Interaction> interactions() {
            return List.copyOf(interactions);
        }
    }

    private record Interaction(String graphId, String agent, Duration timeout, Duration remaining) {
    }

    private static final class UnusedDelegate implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(List.of());
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-max").build();
        }
    }
}
