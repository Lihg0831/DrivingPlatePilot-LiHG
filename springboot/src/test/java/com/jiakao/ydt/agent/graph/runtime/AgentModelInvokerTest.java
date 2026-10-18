package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 生产 invoker（{@link AgentModelInvoker#DEADLINE_AWARE}）的真实超时路径合同。
 *
 * <p>`SyncLatencyBudgetTest` 注入的是记账 stub，覆盖不到真正执行 delegate 的那条路；这里用
 * <strong>慢 delegate</strong>跑真实路径，证明：</p>
 * <ol>
 *   <li>超时 → {@link DeadlineExceededException}，并带<strong>真实身份</strong>
 *       （{@code graphId}/{@code agent} 来自 scope，不是 "graph"/"model-call"）与最小可用额度；</li>
 *   <li>普通 provider 异常原样冒泡（不被改写成超时）；</li>
 *   <li>额度为 {@link AgentModelInvoker#UNBOUNDED} 时直接透传，不做线程切换；</li>
 *   <li>调用线程被中断时保留中断标志并失败，而不是静默继续。</li>
 * </ol>
 */
class AgentModelInvokerTest {

    private static final String GRAPH_ID = "student_driving_graph";
    private static final String AGENT = "student_profile_expert";

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void slowProviderTimesOutWithTheRealScopeIdentity() {
        // 40 秒预算里已消耗 38.4 秒：授出 0.96s？不——0.6 × 1600ms = 960ms 会被门槛拒绝，
        // 因此这里用「已消耗 38.3 秒 → 剩余 1.7 秒 → 授出 1020ms」，正好高于 1 秒门槛，
        // 但远小于慢 provider 的 5 秒，从而真正走到超时路径。
        AgentGraphRunContext runContext = AgentGraphRunContext.afterConsuming(
                AgentGraphRunContext.SYNC_DEADLINE, Duration.ofMillis(38_300));
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, "STUDENT");
        recorder.useRunContext(runContext);
        TracedChatModel model = new TracedChatModel(new SleepingChatModel(Duration.ofSeconds(5)), "qwen-plus");

        assertThatThrownBy(() -> model.call(new Prompt("will time out"),
                new AgentModelCallScope(GRAPH_ID, "STUDENT", AGENT, AgentTrajectoryEvent.MODEL, recorder)))
                .isInstanceOf(DeadlineExceededException.class)
                .satisfies(failure -> {
                    DeadlineExceededException deadline = (DeadlineExceededException) failure;
                    assertThat(deadline.graphId())
                            .as("真实图 ID，不是占位符 \"graph\"")
                            .isEqualTo(GRAPH_ID);
                    assertThat(deadline.agent())
                            .as("真实节点名，不是占位符 \"model-call\"")
                            .isEqualTo(AGENT);
                    assertThat(deadline.timedOut())
                            .as("2026-09-18：这是'provider 没在窗口内返回'，不是'预算不足未发起'")
                            .isTrue();
                    assertThat(deadline.granted())
                            .as("授出的等待窗口恰好是 min(25s, 1.7s × 0.6) ≈ 1020ms")
                            .isBetween(Duration.ofMillis(1_000), Duration.ofMillis(1_100));
                    assertThat(deadline.remaining())
                            .as("剩余预算是决策时刻的真实值（≈1.7 秒）")
                            .isBetween(Duration.ofSeconds(1), Duration.ofSeconds(2));
                });
        assertThat(runContext.remaining())
                .as("超时的调用把自己那份额度全部吃掉")
                .isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void invokerReportsTheIdentityItWasGiven() {
        AgentModelInvoker invoker = AgentModelInvoker.DEADLINE_AWARE;

        assertThatThrownBy(() -> invoker.invoke(GRAPH_ID, AGENT,
                new SleepingChatModel(Duration.ofSeconds(5)), new Prompt("direct"),
                Duration.ofMillis(50), Duration.ofSeconds(2)))
                .isInstanceOf(DeadlineExceededException.class)
                .satisfies(failure -> {
                    DeadlineExceededException deadline = (DeadlineExceededException) failure;
                    assertThat(deadline.graphId()).isEqualTo(GRAPH_ID);
                    assertThat(deadline.agent()).isEqualTo(AGENT);
                    assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(deadline.timedOut())
                            .as("直接调用本缝超时 → 同样是'窗口用尽'这一类失败")
                            .isTrue();
                    assertThat(deadline.granted())
                            .as("授出窗口就是调用方传来的 50ms")
                            .isEqualTo(Duration.ofMillis(50));
                });
    }

    @Test
    void ordinaryProviderFailuresBubbleUnchanged() {
        IllegalStateException providerFailure = new IllegalStateException("dashscope 503");
        AgentGraphRunContext runContext = AgentGraphRunContext.sync();
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, "STUDENT");
        recorder.useRunContext(runContext);
        TracedChatModel model = new TracedChatModel(new ThrowingChatModel(providerFailure), "qwen-plus");

        assertThatThrownBy(() -> model.call(new Prompt("boom"),
                new AgentModelCallScope(GRAPH_ID, "STUDENT", AGENT, AgentTrajectoryEvent.MODEL, recorder)))
                .as("provider 自己的失败必须原样冒泡，不能被改写成 DeadlineExceededException")
                .isSameAs(providerFailure);
    }

    @Test
    void unboundedBudgetCallsTheProviderOnTheCallingThread() {
        AtomicReference<String> threadName = new AtomicReference<>();
        AgentModelInvoker invoker = AgentModelInvoker.DEADLINE_AWARE;
        ChatModel delegate = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                threadName.set(Thread.currentThread().getName());
                return new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.just(call(prompt));
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("qwen-max").build();
            }
        };

        ChatResponse response = invoker.invoke(GRAPH_ID, AGENT, delegate, new Prompt("no deadline"),
                AgentModelInvoker.UNBOUNDED, Duration.ZERO);

        assertThat(response.getResult().getOutput().getText()).isEqualTo("ok");
        assertThat(threadName.get())
                .as("没有额度时不切线程，直接透传")
                .isEqualTo(Thread.currentThread().getName());
    }

    @Test
    void interruptingTheCallingThreadFailsWithTheInterruptFlagPreserved() throws Exception {
        AgentModelInvoker invoker = AgentModelInvoker.DEADLINE_AWARE;
        CountDownLatch finished = new CountDownLatch(1);
        CountDownLatch delegateStarted = new CountDownLatch(1);
        AtomicBoolean interruptedFlag = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        ChatModel delegate = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                delegateStarted.countDown();
                try {
                    Thread.sleep(10_000);
                }
                catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("delegate interrupted", ex);
                }
                return new ChatResponse(List.of(new Generation(new AssistantMessage("late"))));
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.just(call(prompt));
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("qwen-max").build();
            }
        };

        Thread caller = new Thread(() -> {
            try {
                invoker.invoke(GRAPH_ID, AGENT, delegate, new Prompt("interrupted"),
                        Duration.ofSeconds(30), Duration.ofSeconds(30));
            }
            catch (Throwable thrown) {
                failure.set(thrown);
                interruptedFlag.set(Thread.currentThread().isInterrupted());
            }
            finally {
                finished.countDown();
            }
        }, "interrupted-caller");
        caller.setDaemon(true);
        caller.start();

        assertThat(delegateStarted.await(10, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        assertThat(finished.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(failure.get())
                .as("调用线程被中断时必须失败，而不是静默返回一个假回复")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("中断");
        assertThat(interruptedFlag.get())
                .as("中断标志必须被保留（不吞掉中断）")
                .isTrue();
    }

    private static final class SleepingChatModel implements ChatModel {

        private final Duration sleep;

        SleepingChatModel(Duration sleep) {
            this.sleep = sleep;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            try {
                Thread.sleep(sleep.toMillis());
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage("late"))));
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

    private static final class ThrowingChatModel implements ChatModel {

        private final RuntimeException failure;

        ThrowingChatModel(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            throw failure;
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.error(failure);
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-max").build();
        }
    }
}
