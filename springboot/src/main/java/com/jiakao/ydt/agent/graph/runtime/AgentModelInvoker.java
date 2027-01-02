package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.observability.TraceMdcSupport;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * provider 调用的执行缝：把 {@code TracedChatModel} 算出的 timeout 真正作用到一次 delegate 调用上。
 *
 * <p><b>为什么 timeout 不能靠 options 传</b>：RC2 的 {@code DashScopeChatOptions} 没有 timeout 字段
 * （已用 {@code javap -p -classpath <jar>} 核对，见任务报告），所以
 * {@code min(25s, 剩余预算 × 0.6)} 只能由调用方在 delegate <em>外层</em>执行。
 * 这条缝同时是 deadline 单测的观察点：{@code SyncLatencyBudgetTest} 记录每次调用被授出的额度，
 * 因此“timeout 随剩余预算收缩”“低于最小可用额度时根本不发起调用”都是被测到的行为，
 * 而不是对私有实现的猜测。</p>
 *
 * <p><b>契约</b>：</p>
 * <ul>
 *   <li>{@link #invoke} 必须在 {@code timeout} 内返回或抛错；超时抛
 *       {@link DeadlineExceededException}，并携带<strong>真实的</strong> {@code graphId}/{@code agent}、
 *       决策时刻的 {@code remaining} 与最小可用额度 {@link AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT}
 *       ——超时的调用实际消耗掉自己那份额度，因此不归还；</li>
 *   <li>provider 自身的失败（{@code AgentProviderFailureException}、框架的
 *       {@code "Exception: "} 哨兵）必须<strong>原样冒泡</strong>，不得被本缝改写成超时；</li>
 *   <li>{@link #remainingAfter} 返回这次调用实际消耗的时间，由
 *       {@code AgentGraphRunContext.release} 归还余量。</li>
 * </ul>
 */
public interface AgentModelInvoker {

    /** 没有 deadline 约束（例如纯单元调用）时授出的额度。 */
    Duration UNBOUNDED = Duration.ZERO;

    /**
     * 生产实现：在独立线程上执行阻塞的 {@code delegate.call}，用授出的额度封顶；
     * 超时取消任务并抛 {@link DeadlineExceededException}。
     */
    AgentModelInvoker DEADLINE_AWARE = new DeadlineAwareInvoker();

    /**
     * 默认实现不做 deadline 收缩，只把调用透传给 delegate——适合纯记账/单测场景。
     * 生产装配使用 {@link #DEADLINE_AWARE}。
     *
     * @param graphId   当前图 ID（只用于失败归因，不参与调用）
     * @param agent     当前节点名（只用于失败归因，不参与调用）
     * @param delegate  provider 模型
     * @param prompt    已固定唯一模型名的请求
     * @param timeout   本次调用允许消耗的墙钟额度；{@link #UNBOUNDED} 表示不做 deadline 收缩
     * @param remaining 授出该额度时的剩余运行预算，会原样写进超时异常的诊断字段
     */
    default ChatResponse invoke(String graphId, String agent, ChatModel delegate, Prompt prompt,
                                Duration timeout, Duration remaining) {
        return delegate.call(prompt);
    }

    /**
     * @param delegate provider 模型
     * @param observed 本缝观测到的墙钟耗时
     * @param response provider 回复
     * @return 本次调用<strong>实际消耗</strong>的时间，由调用方从剩余预算里扣掉；
     *         返回 {@link Duration#ZERO}（或 null）表示耗时不可测，此时调用方回退到自己的墙钟测量
     */
    default Duration remainingAfter(ChatModel delegate, Duration observed, ChatResponse response) {
        return observed == null || observed.isNegative() ? Duration.ZERO : observed;
    }

    /**
     * 只读线程池状态快照（SPEC-03 §2.4, FR-03-03 资源基线采样用）。
     */
    record PoolStats(int activeCount, int poolSize, int maxPoolSize, int queueSize, int largestPoolSize) {
    }

    /**
     * 带墙钟上限的实现。无状态，可安全共享。
     *
     * <p><b>这不是传输层硬超时</b>：{@code Future.get} 超时只说明<em>本缝</em>不再等待，随后
     * {@code cancel(true)} 尽力中断工作线程；底层 HTTP 请求/连接<strong>不保证</strong>被立刻硬中断或回滚。
     * 这一点与 §12.1 的定位一致：预算不足时宁可直接失败，也不让一个专家吃掉整个请求。</p>
     *
     * <p><b>线程池为什么有界</b>：忽略中断的 provider 会让被取消的任务继续占用工作线程，
     * 无界的缓存线程池在极端情况下会把线程数顶到系统上限。这里用固定上限 + 有界队列 +
     * {@link ThreadPoolExecutor.CallerRunsPolicy}，从而把并发封顶在 {@value #MAX_THREADS}
     * 个工作线程，并且不会丢任务。</p>
     *
     * <p><b>{@code CallerRunsPolicy} 的真实语义（Task 9 澄清）</b>：只有当工作线程与队列
     * <em>同时</em>饱和时策略才会生效，此时 provider 调用直接在<strong>调用线程</strong>上跑
     * （也就是图的执行线程）。这种情况下：
     * <ul>
     *   <li>本缝<strong>不再施加</strong>授出的墙钟额度——没有第二个线程可以超时后取消它，
     *       {@code Future.get(timeout)} 那条路根本不会走；</li>
     *   <li>因此这一层给出的保证是“不丢调用 + 并发有上限”，而不是“每次调用都被硬性截断”。
     *       真正兜住整份预算的是调用方 {@code AgentGraphRunContext}：额度耗尽后
     *       {@link TracedChatModel} 会在联系 provider 之前以 {@link DeadlineExceededException} 拒绝
     *       后续调用，{@code AgentGraphRegistry} 再把这条出口映射成显式的 {@code DEGRADED} 结果。</li>
     * </ul>
     * 也就是说：饱和路径上“超时”退化成“预算耗尽”，而不会静默变成无限等待。</p>
     *
     * <p><b>为什么要在 {@code beforeExecute} 里清中断标志</b>：生产路径的 {@code cancel(true)}
     * 会让工作线程带着中断标志回到池里复用；一个被复用的线程如果还带着标志，
     * 下一次调用里的 {@code Thread.sleep}/{@code Object.wait} 会立刻抛
     * {@code InterruptedException}，把一次正常调用变成假失败（这也是既有的测试级 flake 来源）。
     * 中断属于<em>被取消的那次任务</em>，不属于线程，因此复用前必须清掉。</p>
     */
    final class DeadlineAwareInvoker implements AgentModelInvoker {

        /** 并发 provider 调用的线程上限。 */
        static final int MAX_THREADS = 32;

        /** 等待执行的调用队列上限；满了就走 CallerRunsPolicy 而不是丢任务。 */
        static final int QUEUE_CAPACITY = 256;

        /** 只为“给阻塞调用加墙钟上限”而存在的有界守护线程池。 */
        private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(
                MAX_THREADS, MAX_THREADS, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "agent-graph-model-call");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()) {

            @Override
            protected void beforeExecute(Thread thread, Runnable task) {
                // 复用线程前清掉上一次 cancel(true) 留下的中断标志：
                // 它属于被取消的那次任务，不属于这个线程。
                Thread.interrupted();
                super.beforeExecute(thread, task);
            }
        };

        /** 只读线程池状态快照（零额外线程开销）。 */
        public static PoolStats poolStats() {
            return new PoolStats(
                    POOL.getActiveCount(),
                    POOL.getPoolSize(),
                    POOL.getMaximumPoolSize(),
                    POOL.getQueue().size(),
                    POOL.getLargestPoolSize());
        }

        @Override
        public ChatResponse invoke(String graphId, String agent, ChatModel delegate, Prompt prompt,
                                   Duration timeout, Duration remaining) {
            Objects.requireNonNull(delegate, "delegate");
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                return delegate.call(prompt);
            }
            Callable<ChatResponse> task = () -> delegate.call(prompt);
            Future<ChatResponse> pending = POOL.submit(TraceMdcSupport.wrapCallable(task));
            try {
                return pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            }
            catch (TimeoutException ex) {
                pending.cancel(true);
                // 2026-09-18：抛"等待窗口用尽"这一种失败（与"预算不足、未发起"分开），
                // 并把真正用掉的窗口写进文案——旧文案用的是授出之前的 remaining，读起来像
                // "剩余 69 秒却拿不到额度"，把一次 25 秒超时误报成预算拒付。
                throw DeadlineExceededException.callTimedOut(graphId, agent, timeout, remaining);
            }
            catch (ExecutionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("模型调用失败", cause);
            }
            catch (InterruptedException ex) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("模型调用被中断", ex);
            }
        }
    }
}
