package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.SecurityUser;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * 进程内有界异步执行器（设计 §9.2）：<strong>4 个工作线程 + 8 个排队任务</strong>，
 * 队列满立即拒绝。
 *
 * <p><b>提交次序是这份实现的全部要点</b>（三步，绝不重排）：</p>
 * <ol>
 *   <li><strong>先占容量</strong>：{@link Semaphore} 的总许可数是
 *       {@code workers + queueCapacity}（缺省 4 + 8 = 12），先
 *       {@code tryAcquire()}——拿不到就是"队列满"，立刻抛
 *       {@link AgentQueueFullException}，<em>此刻还没有任何运行记录</em>；</li>
 *   <li><strong>再建行</strong>：{@code AgentGraphExecutionService#prepareAsync} 在提交线程上完成
 *       开关/身份/图 ID/科目/窗口校验，并创建一条独立的 {@code RUNNING} 运行记录
 *       （每次提交都新建，不做请求内容幂等合并）。建行需要 {@link Admission} 租约，而租约只能由
 *       本类创建，因此"先占容量、后建行"在类型上就不可绕过；</li>
 *   <li><strong>最后交接</strong>：把任务交给线程池。交接抛错时立即
 *       {@code AgentGraphExecutionService#abandon} 那一条刚建好的行（写成 {@code FAILED}）
 *       并释放容量，再抛 {@link AgentSubmissionException}（带上 {@code runId}）。</li>
 * </ol>
 *
 * <p>由此得到两条不变量：</p>
 * <ul>
 *   <li><strong>没有孤儿 {@code RUNNING}</strong>：容量不足时根本不会创建行；建行之后的任何
 *       失败（交接失败、应用关闭、任务在 worker 取到之前被丢掉）都会立刻把那一行写成 {@code FAILED}。
 *       万一进程被强杀，剩余的行由 {@code expires_at} + {@code AiAgentRunService.recoverStale}
 *       在详情/列表读路径上收成 {@code FAILED}；</li>
 *   <li><strong>拿到许可就一定能被池受理</strong>：许可数与"线程正在跑 + 队列里排着"的上限相同。
 *       但两者归还在<em>两个不同时刻</em>发生——任务的 {@code finally} 先释放许可，worker 之后才
 *       从队列里取走下一个任务——因此并发交接时 {@code AbortPolicy} <em>可能真的拒绝一次</em>
 *       （队列仍满、许可已空出）。{@link #handOff} 在这个微秒级窗口内有界重试，把瞬时拒绝吃掉；
 *       只有执行器正在关闭（或窗口异常长）时才会真的退化成 {@link AgentSubmissionException}。</li>
 * </ul>
 *
 * <p><b>只有一份执行实现</b>：worker 只调用
 * {@code AgentGraphExecutionService#execute(AgentGraphExecutionService.Prepared)}；图、服务端事实、
 * 工具门禁、护栏、兼容格式化、轨迹与运行记录都不在本类里复制，异步档位的 120 秒预算也由执行服务
 * 在异步准备阶段计算。本类只负责准入、建行次序、线程与关闭。</p>
 *
 * <p>线程池形状（裁定固定，尺寸来自 {@code ai.agent.graph.executor}，缺省即 4 + 8）：</p>
 *
 * <pre>
 * ThreadPoolExecutor
 *   corePoolSize = maxPoolSize = workers（缺省 4）
 *   keepAlive    = 0 SECONDS
 *   queue        = ArrayBlockingQueue&lt;&gt;(queueCapacity)（缺省 8，有界）
 *   rejection    = AbortPolicy
 * </pre>
 */
@Component
public class AgentGraphAsyncExecutor {

    private static final Logger log = LoggerFactory.getLogger(AgentGraphAsyncExecutor.class);

    /** 工作线程数缺省（设计 §9.2；生产值来自 {@code ai.agent.graph.executor.workers}）。 */
    public static final int DEFAULT_WORKER_COUNT = 4;

    /** 排队任务数缺省（设计 §9.2；生产值来自 {@code ai.agent.graph.executor.queue-capacity}）。 */
    public static final int DEFAULT_QUEUE_CAPACITY = 8;

    /** 关闭时等待在跑任务收敛的上限；超过它就不再等（行由 stale 恢复兜底）。 */
    private static final long SHUTDOWN_WAIT_MILLIS = 5_000L;

    /**
     * 交接重试窗口。
     *
     * <p>许可与队列空位的归还不是同一时刻（见类 javadoc），因此交接可能撞上一次真实的
     * {@code AbortPolicy}。许可已经拿到时，池里必定刚刚有一个任务交还了许可，它的 worker 会在
     * 微秒级内取走下一个排队任务；这个窗口就是用来跨过那几微秒的。窗口过后仍然拒绝，才按提交失败
     * 处理（那只可能发生在关闭或极端调度停顿下）。</p>
     */
    private static final long HANDOFF_RETRY_WINDOW_MILLIS = 2_000L;

    /** 重试之间让出 CPU 的时间；窗口是微秒级，因此不需要忙等。 */
    private static final long HANDOFF_RETRY_PAUSE_NANOS = 100_000L;

    private final AgentGraphExecutionService executionService;
    private final ThreadPoolExecutor workers;
    private final AgentAsyncSubmitDeduplicator deduplicator;
    private final AgentRunEventHub eventHub;
    private final AgentAsyncQueueCoordinator coordinator;
    private final ScalingProperties scalingProperties;
    private final String nodeId;
    private final ScheduledExecutorService heartbeatScheduler;

    /** 总容量 = 工作线程数 + 排队任务数；准入令牌是该界的唯一实现。 */
    private final Semaphore capacity;

    private final int workerCount;
    private final int queueCapacity;

    /** 已交接但还没有结算完的任务（用于关闭时收掉"从未执行"的行）。 */
    private final Set<AsyncTask> inFlight = ConcurrentHashMap.newKeySet();

    private final AtomicBoolean closing = new AtomicBoolean();

    @Autowired
    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                   AiAgentProperties properties,
                                   @org.springframework.lang.Nullable AgentAsyncSubmitDeduplicator deduplicator,
                                   @org.springframework.lang.Nullable AgentRunEventHub eventHub,
                                   ObjectProvider<AgentAsyncQueueCoordinator> coordinatorProvider,
                                   ObjectProvider<ScalingProperties> scalingPropertiesProvider) {
        this(executionService, sizingOf(properties), null, deduplicator, eventHub,
                coordinatorProvider == null ? null : coordinatorProvider.getIfAvailable(),
                scalingPropertiesProvider == null ? null : scalingPropertiesProvider.getIfAvailable());
    }

    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                   AiAgentProperties properties,
                                   @org.springframework.lang.Nullable AgentAsyncSubmitDeduplicator deduplicator,
                                   @org.springframework.lang.Nullable AgentRunEventHub eventHub) {
        this(executionService, sizingOf(properties), null, deduplicator, eventHub, null, null);
    }

    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                   AiAgentProperties properties,
                                   @org.springframework.lang.Nullable AgentAsyncSubmitDeduplicator deduplicator) {
        this(executionService, sizingOf(properties), null, deduplicator, null, null, null);
    }

    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                   AiAgentProperties properties) {
        this(executionService, sizingOf(properties), null, null, null, null, null);
    }

    /**
     * 装配缝：注入一个已经建好的、同样有界的线程池。
     *
     * <p>它让"许可已归还、但 worker 还没取走下一个排队任务"的那个交接窗口可以被<strong>确定性地</strong>
     * 撑开（子类在 {@code afterExecute} 上停住即可），从而真的走到
     * {@link #handOff} 的重试路径，而不是只在注释里描述它。</p>
     *
     * <p><b>为什么是 public（Task 16 fix round 1）</b>：撑开这个窗口的用例还必须是
     * {@code AgentGraphExecutionService.Prepared} 的合法持有者，而 {@code Prepared} 的规范构造器
     * 带一个外部无法命名的签发标记（见该记录）。把这条装配缝公开，用例就能与
     * {@code AgentGraphExecutionService} 同包，从而用真实句柄覆盖交接与结算；这比在生产类上留一个
     * 只为测试存在的"签发句柄"方法更干净（那个方法已被删除）。它只影响线程池注入，
     * 不改变任何准入、建行或交接语义。</p>
     */
    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService, int workerCount,
                                   int queueCapacity, ThreadPoolExecutor workers) {
        this(executionService, new ExecutorSizing(workerCount, queueCapacity),
                Objects.requireNonNull(workers, "workers"), null, null, null, null);
    }

    public AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                   AiAgentProperties properties,
                                   @org.springframework.lang.Nullable AgentAsyncSubmitDeduplicator deduplicator,
                                   @org.springframework.lang.Nullable AgentRunEventHub eventHub,
                                   @org.springframework.lang.Nullable AgentAsyncQueueCoordinator coordinator,
                                   @org.springframework.lang.Nullable ScalingProperties scalingProperties) {
        this(executionService, sizingOf(properties), null, deduplicator, eventHub, coordinator, scalingProperties);
    }

    private AgentGraphAsyncExecutor(AgentGraphExecutionService executionService,
                                    ExecutorSizing sizing, ThreadPoolExecutor pool,
                                    AgentAsyncSubmitDeduplicator deduplicator,
                                    AgentRunEventHub eventHub,
                                    AgentAsyncQueueCoordinator coordinator,
                                    ScalingProperties scalingProperties) {
        this.executionService = Objects.requireNonNull(executionService, "executionService");
        this.deduplicator = deduplicator;
        this.eventHub = eventHub;
        this.coordinator = coordinator != null ? coordinator : new LocalAgentAsyncQueueCoordinator();
        this.scalingProperties = scalingProperties != null ? scalingProperties : new ScalingProperties();
        this.nodeId = this.scalingProperties.effectiveNodeId();
        this.workerCount = sizing.workers();
        this.queueCapacity = sizing.queueCapacity();
        this.capacity = new Semaphore(sizing.totalCapacity());
        this.workers = pool != null ? pool : new ThreadPoolExecutor(
                workerCount,
                workerCount,
                0L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                namedThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());
        long heartbeatSec = this.scalingProperties.effectiveHeartbeatIntervalSeconds();
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "agent-lease-heartbeat");
            t.setDaemon(true);
            return t;
        });
        this.heartbeatScheduler.scheduleAtFixedRate(
                this::renewInFlightLeases, heartbeatSec, heartbeatSec, TimeUnit.SECONDS);
    }

    /**
     * 一次提交的<strong>准入租约</strong>：容量令牌的所有权凭证。
     *
     * <p>构造器私有，因此只有执行器（外层类）能创建实例。执行服务的异步准备阶段要求租约，
     * 于是"先占容量、再建行"不是纪律而是类型约束：没有租约就没有运行记录。</p>
     */
    public static final class Admission {

        private final AtomicBoolean held = new AtomicBoolean(true);

        private Admission() {
        }

        /** 租约是否仍然有效（即这次提交的容量还没有被结算）。 */
        public boolean isHeld() {
            return held.get();
        }

        /** 结算租约：只有第一次调用返回 {@code true}。 */
        private boolean release() {
            return held.compareAndSet(true, false);
        }
    }

    // ------------------------------------------------------------------
    // 提交
    // ------------------------------------------------------------------

    /**
     * 受理一次异步提交：<strong>容量 → 建行 → 交接</strong>（顺序即合同）。
     *
     * @param user    登录主体
     * @param request 服务端规范化后的请求（学生入口固定图与内部目标）
     * @return 已受理的句柄（{@code runId} + {@code RUNNING} + {@code graphId}，设计 §8.4）
     * @throws AgentQueueFullException 容量已满（<strong>发生在建行之前</strong>，不留下任何记录）
     * @throws AgentSubmissionException 建行之后交接失败（该行已被立刻写成 {@code FAILED}，
     *                                 异常里的 {@link AgentSubmissionException#runId()} 指向它）
     * @throws com.jiakao.ydt.common.exception.BusinessException 入口校验失败（同样在建行之前）
     */
    public AgentAsyncSubmission submit(SecurityUser user, AgentGraphRequest request) {
        Objects.requireNonNull(request, "request");
        if (closing.get()) {
            throw new AgentSubmissionException();
        }
        // SPEC-02A FR-2A-10：短窗去重（同用户同角色同指纹且仍在 RUNNING 时直接返回已有 runId，不重复建行）
        if (deduplicator != null) {
            var existing = deduplicator.findRunningDuplicate(
                    user, request, runId -> executionService.isRunning(user, runId));
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        // 第 1 步：先占容量（先本地信号量，再全局协调槽位）。拿不到就是队列满，此时还没有任何运行记录。
        if (!capacity.tryAcquire()) {
            throw new AgentQueueFullException();
        }
        String slotToken = nodeId + ":" + UUID.randomUUID();
        Duration leaseTtl = Duration.ofSeconds(scalingProperties.effectiveLeaseTtlSeconds());
        int globalMax = scalingProperties.getAgentGlobalMaxConcurrency() > 0
                ? scalingProperties.getAgentGlobalMaxConcurrency()
                : totalCapacity();
        boolean globalAcquired;
        try {
            globalAcquired = coordinator.tryAcquireGlobalSlot(slotToken, globalMax, leaseTtl);
        } catch (RuntimeException ex) {
            globalAcquired = true;
        }
        if (!globalAcquired) {
            capacity.release();
            throw new AgentQueueFullException();
        }
        // 准入租约：容量令牌的所有权凭证。它把"先占容量、后建行"变成类型约束
        // （建行入口只接受本类创建的租约），也让结算只可能发生一次。
        Admission admission = new Admission();
        // 第 2 步：建行（校验失败在这里抛出，容量在下面释放）。
        // catch Throwable 而不是 RuntimeException：Error（OOM/StackOverflow）同样必须归还容量，
        // 否则一次致命错误会把 12 个名额永久吃掉一个。
        AgentGraphExecutionService.Prepared prepared;
        try {
            prepared = executionService.prepareAsync(user, request, admission);
        }
        catch (Throwable notAccepted) {
            releaseGlobalSlotQuietly(slotToken);
            capacity.release();
            throw notAccepted;
        }
        claimLeaseQuietly(prepared.runId(), leaseTtl);
        if (eventHub != null) {
            eventHub.publishAccepted(
                    prepared.runId(),
                    user == null ? null : user.getRoleCode(),
                    prepared.graphId());
        }
        // 第 3 步：交接（采样入队单调时间戳）。
        long enqueuedNanos = System.nanoTime();
        AsyncTask task = new AsyncTask(prepared, admission, slotToken, enqueuedNanos);
        inFlight.add(task);
        try {
            handOff(task);
        }
        catch (RuntimeException rejected) {
            failNeverExecuted(task);
            throw new AgentSubmissionException(prepared.runId(), rejected);
        }
        catch (Error fatal) {
            // Error 不是"提交失败"，但它同样必须把行收成 FAILED 并归还容量，然后原样上抛。
            failNeverExecuted(task);
            throw fatal;
        }
        AgentAsyncSubmission submission = prepared.submission();
        if (deduplicator != null) {
            deduplicator.recordRunning(user, prepared.request(), submission.runId(), submission.graphId());
        }
        return submission;
    }

    /**
     * 交接缝：把任务提交给固定形状的 4 + 8 线程池，并对<strong>瞬时拒绝</strong>做有界重试。
     *
     * <p>为什么需要重试：任务的 {@code finally} 先归还许可，worker 之后才从队列里取走下一个任务，
     * 因此"许可已空出、队列仍满"的窗口真实存在；此时 {@code AbortPolicy} 会拒绝一次本来有容量的
     * 提交（调用方会看到 {@link AgentSubmissionException} 与一条多余的 {@code FAILED} 行，而不是
     * 容量边界 {@link AgentQueueFullException}）。许可已经拿到就说明池里刚有任务交还许可，
     * 它的 worker 会在微秒级内腾出队列空位，所以这个窗口用有界重试跨过去。</p>
     *
     * <p><b>受保护</b>是为了让"建行之后交接失败"这条出口可以被测试<strong>真实触发</strong>
     * （子类覆盖它注入失败），而不必在生产类上留一个公开的测试开关。</p>
     *
     * @throws RejectedExecutionException 重试窗口内始终被拒（关闭中，或调度停顿异常长）
     */
    protected void handOff(Runnable task) {
        long deadlineNanos = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(HANDOFF_RETRY_WINDOW_MILLIS);
        while (true) {
            try {
                workers.execute(task);
                return;
            }
            catch (RejectedExecutionException rejected) {
                if (closing.get() || System.nanoTime() - deadlineNanos >= 0L) {
                    throw rejected;
                }
                LockSupport.parkNanos(HANDOFF_RETRY_PAUSE_NANOS);
            }
        }
    }

    // ------------------------------------------------------------------
    // 只读观测（容量合同的诊断面）
    // ------------------------------------------------------------------

    /** 工作线程数（缺省 4）。 */
    public int workerCount() {
        return workerCount;
    }

    /** 有界队列容量（缺省 8）。 */
    public int queueCapacity() {
        return queueCapacity;
    }

    /** 总准入容量 = 工作线程数 + 队列容量（缺省 12）。 */
    public int totalCapacity() {
        return workerCount + queueCapacity;
    }

    /** 剩余准入容量；{@code 0} 表示下一次提交会被 {@link AgentQueueFullException} 拒绝。 */
    public int availableCapacity() {
        return capacity.availablePermits();
    }

    /** 队列里等待执行的任务数（饱和证明直接读这个界）。 */
    public int queuedTaskCount() {
        return workers.getQueue().size();
    }

    /** 活跃 worker 线程数只读快照（SPEC-03 §2.4）。 */
    public int activeWorkerCount() {
        return workers.getActiveCount();
    }

    /** 线程池历史最大线程数只读快照（SPEC-03 §2.4）。 */
    public int largestPoolSize() {
        return workers.getLargestPoolSize();
    }

    // ------------------------------------------------------------------
    // 关闭
    // ------------------------------------------------------------------

    /**
     * 应用关闭：<strong>拒绝新任务</strong>；已经建行但从未执行的任务立刻写成 {@code FAILED}；
     * 正在执行的任务被中断，由执行服务自己的失败映射收敛到终态。
     *
     * <p>为什么用 {@code shutdownNow()} 而不是等待 8 个排队任务跑完：它们每一个都可能要跑满 120 秒，
     * 关闭窗口不该被它们拖住；设计要求"已创建但未执行的任务标 FAILED"，因此这里主动丢弃队列，
     * 而不是让它们变成新的长时间 {@code RUNNING}。</p>
     *
     * <p>两处收口：{@code shutdownNow()} 返回的（被丢弃的）任务，以及<strong>被 worker 取走却
     * 还没开始执行</strong>的登记项（线程池在中断竞态下可能出现这种"取到即退出"的任务）。
     * 第二次收口只处理 {@code started == false} 的登记项，因此绝不会把正在执行的行提前收掉。</p>
     */
    @PreDestroy
    public void shutdown() {
        if (!closing.compareAndSet(false, true)) {
            awaitWorkers();
            return;
        }
        heartbeatScheduler.shutdownNow();
        List<Runnable> dropped = workers.shutdownNow();
        for (Runnable task : dropped) {
            if (task instanceof AsyncTask asyncTask) {
                failNeverExecuted(asyncTask);
            }
        }
        awaitWorkers();
        for (AsyncTask task : List.copyOf(inFlight)) {
            if (!task.started.get()) {
                failNeverExecuted(task);
            }
        }
    }

    private void awaitWorkers() {
        try {
            if (!workers.awaitTermination(SHUTDOWN_WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
                workers.shutdownNow();
            }
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // 任务与结算
    // ------------------------------------------------------------------

    /**
     * 一次已建行的异步运行。
     *
     * <p>结算只有<strong>一次</strong>（租约的 CAS）：正常执行完在 {@code finally} 里归还容量；
     * "从未执行"出口由提交失败或关闭路径归还。两条路径绝不会重复归还。</p>
     */
    private final class AsyncTask implements Runnable {

        private final AgentGraphExecutionService.Prepared prepared;
        private final Admission admission;
        private final String slotToken;
        private final long enqueuedNanos;
        private final Map<String, String> capturedMdc = MDC.getCopyOfContextMap();
        private final AtomicBoolean started = new AtomicBoolean();

        private AsyncTask(
                AgentGraphExecutionService.Prepared prepared,
                Admission admission,
                String slotToken,
                long enqueuedNanos) {
            this.prepared = prepared;
            this.admission = admission;
            this.slotToken = slotToken;
            this.enqueuedNanos = enqueuedNanos;
        }

        @Override
        public void run() {
            started.set(true);
            Map<String, String> previousMdc = MDC.getCopyOfContextMap();
            TraceMdcSupport.applyMdc(capturedMdc);
            try {
                if (closing.get()) {
                    // 关闭之后才被 worker 取到：按"从未执行"收场，绝不在关闭过程中开跑。
                    failNeverExecuted(this);
                    return;
                }
                if (!stillRunning()) {
                    // 行已经被 stale 恢复收成 FAILED（例如排队时间超过了 expires_at）：
                    // 直接收场，而不是白烧一整份预算再在终态写入上被拒。
                    log.warn("ai_agent_async_run_skipped runId={} graphId={} reason=not_running",
                            prepared.runId(), prepared.graphId());
                    return;
                }
                long workerStartNanos = System.nanoTime();
                long queueWaitMs = Math.max(0L, (workerStartNanos - enqueuedNanos) / 1_000_000L);
                executionService.execute(prepared.withQueueTiming(enqueuedNanos, queueWaitMs));
            }
            catch (RuntimeException failure) {
                // 执行服务已经在自己的失败映射里写过终态；这里只记一行，绝不让异常逃出 worker
                // （否则线程池会静默吞掉它，运维看不到任何线索）。
                //
                // 2026-09-18：把**真实原因**也带上。此前只记 errorType，于是线上 coach
                // TEACHING_PLAN 在 38ms 内失败时，日志里只有 "errorType=BusinessException"，
                // 用户看到的是被脱敏的 "Agent 数据读取失败"，两边都没有可用线索。落库的文案仍然
                // 是脱敏闭集，这里只写服务端内部日志。
                //
                // 同时区分两种收场：**行已经是终态**说明执行服务已经写好了终态（例如"范围内无数据"
                // 的短路出口先 complete、随后正常的终态写入被"不存在或已结束"守卫拒绝）——那是成功，
                // 不该报 WARN 误导运维；只有"行仍是 RUNNING 却写不进去"才是真问题。
                if (isTerminalNow()) {
                    log.info("ai_agent_async_run_settled_early runId={} graphId={} detail={}",
                            prepared.runId(), prepared.graphId(), failure.getMessage());
                }
                else {
                    log.warn("ai_agent_async_run_failed runId={} graphId={} errorType={} detail={}",
                            prepared.runId(), prepared.graphId(), failure.getClass().getSimpleName(),
                            failure.getMessage());
                }
            }
            finally {
                try {
                    settle();
                } finally {
                    TraceMdcSupport.applyMdc(previousMdc);
                }
            }
        }

        /**
         * 行现在是否已经是终态（用于区分"执行服务已经写好终态"与"写不进去"）。
         *
         * <p>读失败按"不是终态"处理（fail-safe）：那意味着确实出了需要人看的问题，仍然报 WARN。</p>
         */
        private boolean isTerminalNow() {
            try {
                return !stillRunning();
            }
            catch (RuntimeException unreadable) {
                return false;
            }
        }

        /**
         * 开跑前的只读预检：这一行还是不是 {@code RUNNING}。
         *
         * <p>读失败按"仍然 RUNNING"处理（fail-open）：一次瞬时读失败不该让一条本来能跑完的运行
         * 被跳过——真正的终态写入仍然会照常 attempt，失败的收场由 stale 恢复兜底。</p>
         */
        private boolean stillRunning() {
            try {
                return executionService.isStillRunning(prepared);
            }
            catch (RuntimeException failure) {
                log.warn("ai_agent_async_precheck_failed runId={} graphId={} errorType={}",
                        prepared.runId(), prepared.graphId(), failure.getClass().getSimpleName());
                return true;
            }
        }

        /** 正常路径的结算：移出在途登记并归还容量（只结算一次）。 */
        private void settle() {
            if (admission.release()) {
                inFlight.remove(this);
                releaseGlobalSlotQuietly(slotToken);
                capacity.release();
            }
        }
    }

    /**
     * "已建行但从未执行"的结算：先把那一行写成 {@code FAILED}，再移出登记并归还容量。
     *
     * <p>写终态失败（例如该行已经被 stale 恢复收走）只记日志：此时行已经是终态，
     * 没有孤儿 {@code RUNNING} 的风险，容量与登记仍然照常结算。</p>
     */
    private void failNeverExecuted(AsyncTask task) {
        if (!task.admission.release()) {
            return;
        }
        inFlight.remove(task);
        try {
            executionService.abandon(task.prepared);
        }
        catch (RuntimeException failure) {
            log.warn("ai_agent_async_abandon_skipped runId={} graphId={} errorType={}",
                    task.prepared.runId(), task.prepared.graphId(), failure.getClass().getSimpleName());
        }
        finally {
            releaseGlobalSlotQuietly(task.slotToken);
            capacity.release();
        }
    }

    void renewInFlightLeases() {
        if (closing.get() || inFlight.isEmpty()) {
            return;
        }
        Duration leaseTtl = Duration.ofSeconds(scalingProperties.effectiveLeaseTtlSeconds());
        for (AsyncTask task : List.copyOf(inFlight)) {
            if (closing.get()) {
                return;
            }
            try {
                coordinator.renewLease(task.prepared.runId(), nodeId, leaseTtl);
                coordinator.renewGlobalSlot(task.slotToken, leaseTtl);
            } catch (RuntimeException ex) {
                log.debug("ai_agent_lease_renew_ignored runId={} errorType={}",
                        task.prepared.runId(), ex.getClass().getSimpleName());
            }
        }
    }

    private void claimLeaseQuietly(long runId, Duration leaseTtl) {
        try {
            coordinator.claimLease(runId, nodeId, leaseTtl);
        } catch (RuntimeException ex) {
            log.debug("ai_agent_lease_claim_ignored runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
        }
    }

    private void releaseGlobalSlotQuietly(String slotToken) {
        try {
            coordinator.releaseGlobalSlot(slotToken);
        } catch (RuntimeException ex) {
            log.debug("ai_agent_global_slot_release_ignored errorType={}", ex.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------
    // 装配与尺寸
    // ------------------------------------------------------------------

    /** 线程池尺寸（核心 = 最大 = workers，队列 = queueCapacity）。 */
    private record ExecutorSizing(int workers, int queueCapacity) {

        private ExecutorSizing {
            if (workers < 1) {
                throw new IllegalArgumentException(
                        "ai.agent.graph.executor.workers 必须 >= 1，实际为 " + workers);
            }
            if (queueCapacity < 1) {
                throw new IllegalArgumentException(
                        "ai.agent.graph.executor.queue-capacity 必须 >= 1，实际为 " + queueCapacity);
            }
        }

        private int totalCapacity() {
            return workers + queueCapacity;
        }
    }

    /**
     * 读取 {@code ai.agent.graph.executor}（缺省 4 + 8，缺省值与 {@link AiAgentProperties.Graph}
     * 自己的缺省保持一致：本类不再另写一份数字）。
     */
    private static ExecutorSizing sizingOf(AiAgentProperties properties) {
        AiAgentProperties source = properties == null ? new AiAgentProperties() : properties;
        AiAgentProperties.Graph graph = source.getGraph() == null
                ? new AiAgentProperties.Graph() : source.getGraph();
        AiAgentProperties.Graph.Executor configured = graph.getExecutor();
        if (configured == null) {
            return new ExecutorSizing(DEFAULT_WORKER_COUNT, DEFAULT_QUEUE_CAPACITY);
        }
        return new ExecutorSizing(configured.getWorkers(), configured.getQueueCapacity());
    }

    /**
     * 具名守护线程：异步 worker 绝不阻止 JVM 退出（关闭流程由 {@link #shutdown()} 负责收场），
     * 线程名让线程转储与日志能认出这些任务属于图异步入口。
     */
    private static ThreadFactory namedThreadFactory() {
        AtomicInteger sequence = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "agent-graph-async-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
