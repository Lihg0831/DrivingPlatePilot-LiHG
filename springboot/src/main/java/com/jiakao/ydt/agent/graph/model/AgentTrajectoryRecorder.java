package com.jiakao.ydt.agent.graph.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一次图运行的轨迹收集器（设计 §11.2 的权威记录点）。
 *
 * <p><b>类型权威</b>：事件在产生点（route / model / tool / finalize）即时编号，结果装配直接读取
 * 这里的有序列表。状态通道 {@code trajectory_events} 同时按 Append 语义累积同一批事件，供图内读取；
 * 但框架生成 {@code NodeOutput} 时会对状态做 Jackson 克隆，而 record 是 final 类型、不在
 * {@code DefaultTyping.NON_FINAL} 的类型信息覆盖范围内，克隆回来的元素会退化成 Map，
 * 因此结果装配与后续落库都不依赖状态通道。</p>
 *
 * <p><b>脱敏先于 hash（结构性保证）</b>：所有文本路径——输入、输出、system prompt、工具结果——
 * 都只经过 {@link #recordModel}/{@link #record} 这一个入口，而入口第一件事就是
 * {@link RoleAgentSensitiveDataPolicy#redactModelText}；{@link #sha256} 只接受已经脱敏的文本，
 * 且对本类的调用方不可见（{@code private}）。因此“先 hash 原文再脱敏”在本类里<em>写不出来</em>：
 * 没有第二个接受原文的方法，也没有可以拿到原文的返回值。</p>
 *
 * <p><b>记账维度</b>：{@code seq} 是全局事件序号（无缺口）；{@code llmCallIndex} 是模型调用序号
 * （只在 route/model 上递增，tool/finalize 复用当前值），因此同一事件流里两者都可以被重放校验
 * （§11.3 的 {@code TrajectoryReplayTest} 与 Task 9 的重试计数依赖它）。</p>
 *
 * <p><b>原子 delta</b>：Task 4 的遗留项是 {@code eventsFrom(cursor)} 与随后的写入不原子；
 * 现在所有写入都在同一个监视器里完成，{@link #eventsFrom} 也读同一把锁，因此并行相邻的
 * 记账不会把同一事件算进两个区间（{@code TrajectoryRecorderTest} 用 6×40 并发事件锁定该行为）。</p>
 */
public final class AgentTrajectoryRecorder {

    /** 分段 Span 事件最大条数上限（含截断标记）。 */
    public static final int MAX_SPAN_EVENTS = 200;

    /** 落库 {@code trajectory_json} 字符数上限（与 {@code AiHistoryJsonCodec.MAX_AGENT_TRAJECTORY_CHARS} 对齐）。 */
    public static final int MAX_PERSISTED_TRAJECTORY_CHARS = 1_048_576;

    private static final ObjectMapper BUDGET_MAPPER = new ObjectMapper();

    private final String graphId;
    private final String roleCode;
    private final AtomicInteger sequence = new AtomicInteger();
    private final AtomicInteger spanSequence = new AtomicInteger();
    private final AtomicInteger spanIdCounter = new AtomicInteger();
    private final List<AgentTrajectoryEvent> events = new ArrayList<>();
    private final List<AgentTrajectoryEvent> spanEvents = new ArrayList<>();
    private final List<AgentTrajectoryEvent> combinedEvents = new ArrayList<>();
    private final ThreadLocal<Deque<String>> activeSpanStack = new ThreadLocal<>();

    private volatile long timelineOriginNanos = System.nanoTime();
    private volatile long workerStartNanos = this.timelineOriginNanos;
    private volatile Long queueWaitMs;
    private final AtomicLong firstFeedbackNanos = new AtomicLong(-1L);
    private volatile String activeEnclosingSpanId = "";
    private volatile String activeSpanType = "";
    private boolean spanTruncated;

    /** 模型调用序号：只在一次真实模型调用上递增。 */
    private int llmCallIndex;

    /** 当前 Supervisor 轮次；由图的 supervisor 节点通过 {@link #beginTurn} 推进。 */
    private int turn;

    /** 当前节点的 output key；由节点动作通过 {@link #useOutputKey} 设置。 */
    private String outputKey = "";

    /** 本次运行的 pinned 图模型名；工具事件用它填充 {@code model}（ToolCallback 只拿得到工具名）。 */
    private String graphModel = "";

    /**
     * 本次运行的行 ID（{@code biz_ai_agent_run.id}），由运行记录创建之后立刻绑定。
     *
     * <p>0 表示"没有运行行"（嵌入式/单测调用）。{@code biz_ai_agent_run.id} 从 1 开始，
     * 因此 0 永远不会与真实运行混淆。</p>
     */
    private long runId;

    /**
     * 本次运行的请求 ID（{@code MDC} 的 {@code ai.requestId}），在<strong>入口线程</strong>上捕获。
     *
     * <p>它存在的唯一理由是：结构化日志要在产生点发射，而将来的异步入口可能把模型调用搬到别的
     * 线程上——那时 MDC 已经没有请求上下文了。空串表示"没有捕获到"（嵌入式/单测调用），
     * 日志层会回落到当前 MDC，再回落到 {@code -}。</p>
     */
    private String requestId = "";

    /** 本次运行的 deadline 预算；{@code null} 表示不做 deadline 收缩。 */
    private AgentGraphRunContext runContext;

    public AgentTrajectoryRecorder(String graphId, String roleCode) {
        this.graphId = Objects.requireNonNull(graphId, "graphId");
        this.roleCode = Objects.requireNonNull(roleCode, "roleCode");
    }

    public String graphId() {
        return graphId;
    }

    public String roleCode() {
        return roleCode;
    }

    /**
     * 绑定本次运行的 deadline 预算（§12.1）。
     *
     * <p><b>语义</b>：后一次绑定<em>替换</em>前一次（不是“只能绑一次”）；未绑定的 recorder
     * 不做 deadline 收缩，M1/M2 的纯单元调用行为保持不变。运行期由 {@code AgentGraphBuilder}
     * 在 {@code build()} 里绑定一次。</p>
     */
    public synchronized void useRunContext(AgentGraphRunContext context) {
        this.runContext = Objects.requireNonNull(context, "context");
    }

    /** 本次运行的 deadline 预算；未绑定时为 {@code null}。 */
    public synchronized AgentGraphRunContext runContext() {
        return runContext;
    }

    /**
     * 记录本次运行的 pinned 图模型名，供工具事件填充 {@code model}（§11.2）。
     *
     * <p>框架的 {@code ToolCallback.call} 只拿得到工具入参，拿不到模型名，因此由唯一的模型入口
     * {@code TracedChatModel} 在每次调用时声明。</p>
     */
    public synchronized void useGraphModel(String model) {
        if (model != null && !model.isBlank()) {
            this.graphModel = model;
        }
    }

    /** 本次运行的 pinned 图模型名；未声明时为空串。 */
    public synchronized String graphModel() {
        return graphModel;
    }

    /**
     * 绑定本次运行的运行记录 ID（§11.2 的 {@code runId}）。
     *
     * <p><b>为什么在产生点写</b>：事件一旦离开运行行（JSONL sink、批量导出行）就只剩事件数组，
     * 行上下文只能由事件本身携带。绑定发生在图开始运行之前（运行记录先创建，再跑图），
     * 因此不会有"前一半事件没有 runId"的中间态；未绑定的 recorder 写 0（见字段注释）。</p>
     */
    public synchronized void useRunId(long newRunId) {
        this.runId = Math.max(newRunId, 0L);
    }

    /** 本次运行的运行记录 ID；未绑定时为 0。 */
    public synchronized long runId() {
        return runId;
    }

    /**
     * 绑定本次运行的请求 ID（在<strong>入口线程</strong>上从 MDC 捕获一次）。
     *
     * <p>绑定之后，结构化日志在产生点直接读 {@link #requestId()}，因此即便模型调用被搬到
     * 别的线程（异步入口），日志里的 {@code requestId} 仍然是发起这次运行的那个请求。</p>
     */
    public synchronized void useRequestId(String newRequestId) {
        this.requestId = newRequestId == null ? "" : newRequestId.trim();
    }

    /** 绑定单调时钟原点与队列等待耗时（异步运行在入队时采样，同步运行为 null）。 */
    public void useTimelineOrigin(long originNanos, Long queueWaitMs) {
        this.timelineOriginNanos = originNanos;
        this.queueWaitMs = queueWaitMs;
    }

    /** 标记 worker 线程实际开始执行的时间点（用于计算首次可见反馈耗时）。 */
    public void markWorkerStarted(long workerStartNanos) {
        this.workerStartNanos = workerStartNanos;
    }

    /** 仅流式路径调用：记录首个可见输出块到达的单调时间戳。 */
    public void markFirstFeedbackIfUnset() {
        firstFeedbackNanos.compareAndSet(-1L, System.nanoTime());
    }

    public Long queueWaitMs() {
        return queueWaitMs;
    }

    public long timelineOriginNanos() {
        return timelineOriginNanos;
    }

    /** 当前正在执行的阶段 Span ID（供嵌套 TOOL Span 绑定 parentSpanId）。 */
    public synchronized String currentSpanId() {
        Deque<String> stack = activeSpanStack.get();
        String top = stack == null ? null : stack.peek();
        if (top != null && !top.isEmpty()) {
            return top;
        }
        return activeEnclosingSpanId == null ? "" : activeEnclosingSpanId;
    }

    /** 记录异步排队阶段的成对 Span（[0, queueWaitMs]，单调时钟）。 */
    public synchronized void recordQueueSpan(long waitMs) {
        long safeWait = Math.max(0L, waitMs);
        String spanId = "sp-" + spanIdCounter.incrementAndGet();
        String summary = "异步排队等待 " + safeWait + "ms";
        appendSpanEvent(AgentTrajectoryEvent.SPAN_QUEUE, spanId, "", "async_queue",
                0L, 0L, AgentTrajectoryEvent.SPAN_STARTED, "", summary);
        appendSpanEvent(AgentTrajectoryEvent.SPAN_QUEUE, spanId, "", "async_queue",
                0L, safeWait, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", summary);
    }

    /** 记录一个阶段 Span 开始（append-only，单调时钟）。 */
    public synchronized SpanHandle beginSpan(String spanType, String agent, String parentSpanId, String summary) {
        Objects.requireNonNull(spanType, "spanType");
        String safeAgent = agent == null || agent.isBlank() ? graphId : agent;
        String safeParent = parentSpanId == null ? "" : parentSpanId;
        String spanId = "sp-" + spanIdCounter.incrementAndGet();
        long nowNanos = System.nanoTime();
        long offsetMs = monotonicOffsetMs(nowNanos);

        Deque<String> stack = activeSpanStack.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            activeSpanStack.set(stack);
        }
        stack.push(spanId);
        if (AgentTrajectoryEvent.SPAN_EXPERT.equals(spanType)
                || AgentTrajectoryEvent.SPAN_FINAL_AUTHOR.equals(spanType)
                || AgentTrajectoryEvent.SPAN_VERIFY.equals(spanType)) {
            this.activeEnclosingSpanId = spanId;
            this.activeSpanType = spanType;
        }

        appendSpanEvent(spanType, spanId, safeParent, safeAgent, offsetMs, 0L,
                AgentTrajectoryEvent.SPAN_STARTED, "", summary);
        return new SpanHandle(spanId, spanType, safeAgent, safeParent, nowNanos, offsetMs);
    }

    /** 记录一个阶段 Span 结束（paired terminal event，durationMs 使用单调时钟测量）。 */
    public synchronized void endSpan(SpanHandle handle, String status, String errorCategory, String summary) {
        if (handle == null) {
            return;
        }
        Deque<String> stack = activeSpanStack.get();
        if (stack != null && !stack.isEmpty()) {
            if (handle.spanId().equals(stack.peek())) {
                stack.pop();
            } else {
                stack.remove(handle.spanId());
            }
            if (stack.isEmpty()) {
                activeSpanStack.remove();
            }
        }
        if (handle.spanId().equals(this.activeEnclosingSpanId)) {
            Deque<String> remaining = activeSpanStack.get();
            this.activeEnclosingSpanId = (remaining == null || remaining.peek() == null) ? "" : remaining.peek();
            this.activeSpanType = "";
        }

        long durationMs = Math.max(0L, (System.nanoTime() - handle.startNanos()) / 1_000_000L);
        String resolvedStatus = (status == null || status.isBlank())
                ? AgentTrajectoryEvent.SPAN_SUCCEEDED : status;
        String resolvedError = errorCategory == null ? "" : errorCategory;
        appendSpanEvent(handle.spanType(), handle.spanId(), handle.parentSpanId(), handle.agent(),
                handle.startOffsetMs(), durationMs, resolvedStatus, resolvedError, summary);
    }

    private long monotonicOffsetMs(long nowNanos) {
        return Math.max(0L, (nowNanos - timelineOriginNanos) / 1_000_000L);
    }

    private void appendSpanEvent(String spanType, String spanId, String parentSpanId, String agent,
                                 long startedAtMs, long durationMs, String status,
                                 String errorCategory, String summary) {
        String safeSummary = summarize(RoleAgentSensitiveDataPolicy.redactModelText(
                summary == null ? "" : summary));
        String safeCategory = RoleAgentSensitiveDataPolicy.redactModelText(
                errorCategory == null ? "" : errorCategory);
        if (safeCategory.length() > 64) {
            safeCategory = safeCategory.substring(0, 64);
        }
        if (spanTruncated) {
            return;
        }
        if (spanEvents.size() >= MAX_SPAN_EVENTS - 1) {
            AgentTrajectoryEvent marker = new AgentTrajectoryEvent(
                    spanSequence.getAndIncrement(),
                    AgentTrajectoryEvent.SPAN,
                    runId,
                    graphId,
                    roleCode,
                    agent,
                    graphModel,
                    turn,
                    llmCallIndex,
                    "",
                    "TRAJECTORY_TRUNCATED",
                    0,
                    "",
                    0,
                    "",
                    0,
                    0,
                    0,
                    AgentTrajectoryEvent.noUsageSource(),
                    outputKey,
                    0L,
                    "trajectory truncated",
                    List.of(),
                    false,
                    spanType,
                    "sp-truncated",
                    parentSpanId,
                    startedAtMs,
                    AgentTrajectoryEvent.SPAN_SKIPPED,
                    "",
                    null);
            spanEvents.add(marker);
            combinedEvents.add(marker);
            spanTruncated = true;
            return;
        }
        AgentTrajectoryEvent spanEvent = new AgentTrajectoryEvent(
                spanSequence.getAndIncrement(),
                AgentTrajectoryEvent.SPAN,
                runId,
                graphId,
                roleCode,
                agent,
                graphModel,
                turn,
                llmCallIndex,
                "",
                "",
                0,
                "",
                0,
                "",
                0,
                0,
                0,
                AgentTrajectoryEvent.noUsageSource(),
                outputKey,
                Math.max(0L, durationMs),
                safeSummary,
                List.of(),
                AgentTrajectoryEvent.SPAN_FAILED.equals(status),
                spanType,
                spanId,
                parentSpanId,
                startedAtMs,
                status,
                safeCategory,
                null);
        spanEvents.add(spanEvent);
        combinedEvents.add(spanEvent);
    }

    public synchronized List<AgentTrajectoryEvent> spanEvents() {
        return List.copyOf(spanEvents);
    }

    /**
     * 持久化用的合并事件流（按发生/插入顺序交错，不跨两个序号空间重排），
     * 并强制满足 {@link #MAX_PERSISTED_TRAJECTORY_CHARS} 字符预算上限：
     * 超限时优先裁剪多余 {@code span} 事件（保留一条 {@code TRAJECTORY_TRUNCATED} 标记），
     * 若仍超限则从最早的非终态图事件开始裁剪，保证 {@code AiHistoryJsonCodec.writeTrajectory} 不抛异常。
     */
    public synchronized List<AgentTrajectoryEvent> persistedEvents() {
        return enforcePersistedCharBudget(List.copyOf(combinedEvents), MAX_PERSISTED_TRAJECTORY_CHARS);
    }

    public static List<AgentTrajectoryEvent> enforcePersistedCharBudget(
            List<AgentTrajectoryEvent> snapshot, int maxChars) {
        if (snapshot.isEmpty() || serializedChars(snapshot) <= maxChars) {
            return snapshot;
        }
        // Step 1: Trim SPAN events from tail, leaving at most a single truncation marker if space allows.
        List<AgentTrajectoryEvent> graphOnly = new ArrayList<>();
        List<AgentTrajectoryEvent> spans = new ArrayList<>();
        for (AgentTrajectoryEvent e : snapshot) {
            if (AgentTrajectoryEvent.SPAN.equals(e.event())) {
                spans.add(e);
            } else {
                graphOnly.add(e);
            }
        }
        if (!spans.isEmpty()) {
            // Try binary/linear shrink of span prefix + truncation marker
            int keep = Math.max(0, spans.size() - 2);
            while (keep > 0) {
                List<AgentTrajectoryEvent> candidate = rebuildWithCappedSpans(snapshot, keep);
                if (serializedChars(candidate) <= maxChars) {
                    return candidate;
                }
                keep = keep / 2;
            }
            // Try graphOnly + single truncation marker
            AgentTrajectoryEvent marker = truncationMarkerFrom(spans.get(spans.size() - 1));
            List<AgentTrajectoryEvent> withMarker = new ArrayList<>(graphOnly.size() + 1);
            withMarker.addAll(graphOnly);
            withMarker.add(marker);
            if (serializedChars(withMarker) <= maxChars) {
                return List.copyOf(withMarker);
            }
        }
        // Step 2: Even graphOnly exceeds budget -> trim oldest non-finalize events while preserving finalize/guardrail tail.
        List<AgentTrajectoryEvent> boundedGraph = new ArrayList<>(graphOnly);
        while (boundedGraph.size() > 1 && serializedChars(boundedGraph) > maxChars) {
            int dropIdx = -1;
            for (int i = 0; i < boundedGraph.size(); i++) {
                String ev = boundedGraph.get(i).event();
                if (!AgentTrajectoryEvent.FINALIZE.equals(ev) && !AgentTrajectoryEvent.GUARDRAIL.equals(ev)) {
                    dropIdx = i;
                    break;
                }
            }
            boundedGraph.remove(dropIdx >= 0 ? dropIdx : 0);
        }
        return List.copyOf(boundedGraph);
    }

    private static List<AgentTrajectoryEvent> rebuildWithCappedSpans(List<AgentTrajectoryEvent> snapshot, int keepSpans) {
        List<AgentTrajectoryEvent> out = new ArrayList<>(snapshot.size());
        int kept = 0;
        boolean markerAdded = false;
        for (AgentTrajectoryEvent e : snapshot) {
            if (!AgentTrajectoryEvent.SPAN.equals(e.event())) {
                out.add(e);
            } else if (kept < keepSpans) {
                out.add(e);
                kept++;
            } else if (!markerAdded) {
                out.add(truncationMarkerFrom(e));
                markerAdded = true;
            }
        }
        return List.copyOf(out);
    }

    private static AgentTrajectoryEvent truncationMarkerFrom(AgentTrajectoryEvent sample) {
        return new AgentTrajectoryEvent(
                sample.seq(), AgentTrajectoryEvent.SPAN, sample.runId(), sample.graphId(), sample.role(),
                sample.agent(), sample.model(), sample.turn(), sample.llmCallIndex(), "",
                "TRAJECTORY_TRUNCATED", 0, "", 0, "", 0, 0, 0,
                AgentTrajectoryEvent.noUsageSource(), sample.outputKey(), 0L,
                "trajectory truncated", List.of(), false,
                sample.spanType(), "sp-truncated", sample.parentSpanId(),
                sample.startedAtMs(), AgentTrajectoryEvent.SPAN_SKIPPED, "", null);
    }

    private static int serializedChars(List<AgentTrajectoryEvent> eventsList) {
        try {
            return BUDGET_MAPPER.writeValueAsString(eventsList).length();
        } catch (JsonProcessingException ex) {
            return Integer.MAX_VALUE;
        }
    }

    /** 从当前运行轨迹聚合运行指标快照（绝不伪造 0）。 */
    public synchronized AgentRunMetrics metricsSnapshot(boolean degraded, String rawDegradedReason) {
        int llmCount = 0;
        int toolCount = 0;
        long inputSum = 0L;
        long outputSum = 0L;
        long cachedSum = 0L;
        boolean sawCached = false;
        boolean sawProvider = false;
        boolean sawEstimate = false;

        synchronized (events) {
            for (AgentTrajectoryEvent event : events) {
                if (AgentTrajectoryEvent.ROUTE.equals(event.event())
                        || AgentTrajectoryEvent.MODEL.equals(event.event())) {
                    llmCount++;
                    inputSum += event.promptTokens();
                    outputSum += event.completionTokens();
                    if (AgentTrajectoryEvent.USAGE_PROVIDER.equals(event.usageSource())) {
                        sawProvider = true;
                        if (event.cachedTokens() != null) {
                            cachedSum += event.cachedTokens();
                            sawCached = true;
                        }
                    } else if (AgentTrajectoryEvent.USAGE_ESTIMATE.equals(event.usageSource())) {
                        sawEstimate = true;
                    }
                } else if (AgentTrajectoryEvent.TOOL.equals(event.event())) {
                    toolCount++;
                }
            }
        }

        String usageSource;
        if (sawProvider && sawEstimate) {
            usageSource = "MIXED";
        } else if (sawProvider) {
            usageSource = "PROVIDER";
        } else if (sawEstimate) {
            usageSource = "ESTIMATE";
        } else {
            usageSource = null;
        }

        long ff = firstFeedbackNanos.get();
        Long firstFeedbackMs = ff < 0L ? null : Math.max(0L, (ff - workerStartNanos) / 1_000_000L);
        String reasonCode = degraded || (rawDegradedReason != null && !rawDegradedReason.isBlank())
                ? DegradedReasonCodeMapper.normalizeCode(rawDegradedReason)
                : null;

        return new AgentRunMetrics(
                null,
                queueWaitMs,
                firstFeedbackMs,
                Math.max(llmCount, llmCallIndex),
                toolCount,
                inputSum,
                outputSum,
                sawCached ? cachedSum : null,
                usageSource,
                reasonCode);
    }

    /** 本次运行的请求 ID；未绑定时为空串（日志层回落到当前 MDC）。 */
    public synchronized String requestId() {
        return requestId;
    }

    /** 已记录的事件数；事件产生点用它取 delta 起点。 */
    public synchronized int size() {
        return events.size();
    }

    /** 已发生的真实模型调用次数（{@code llmCallIndex} 的下一个值）。 */
    public synchronized int llmCallCount() {
        return llmCallIndex;
    }

    /** 当前 Supervisor 轮次。 */
    public synchronized int turn() {
        return turn;
    }

    /** 当前节点的 output key。 */
    public synchronized String outputKey() {
        return outputKey;
    }

    /**
     * 推进轮次。由 supervisor 节点在进入路由之前调用，因此该轮的 route/model/tool 事件
     * 都带同一个 {@code turn}。
     *
     * @return 新的轮次
     */
    public synchronized int beginTurn(int newTurn) {
        this.turn = Math.max(newTurn, 0);
        return this.turn;
    }

    /** 设置当前节点的 output key（专家节点在建 ReactAgent 调用之前调用）。 */
    public synchronized void useOutputKey(String key) {
        this.outputKey = key == null ? "" : key;
    }

    /**
     * 把最近一条 {@code route} 事件重新标注成带决策的版本（同一个 {@code seq}）：
     * 模型调用发生在解析之前，决策在解析之后才知道。
     *
     * <p>只接受 {@code route} 事件：如果最近一条不是路由事件（说明调用方把解析和记录拆到了
     * 别的执行点上），这里直接失败，绝不静默改掉别的节点的事件。
     * <strong>先校验、后写状态</strong>：失败路径不会留下任何被改动的 recorder 状态。</p>
     *
     * <p>决策文本只留在事件的 {@code decision}/{@code summary} 字段里；recorder 不额外保存
     * 一个“当前决策”字段——那是事件本身就有的信息，多一份副本只会成为第二个真相来源。</p>
     *
     * @throws IllegalStateException 还没有任何事件，或最近一条不是 {@code route} 事件
     */
    public synchronized AgentTrajectoryEvent relabelLastWithDecision(String decisionText) {
        if (events.isEmpty()) {
            throw new IllegalStateException("没有可重新标注的轨迹事件");
        }
        AgentTrajectoryEvent previous = events.get(events.size() - 1);
        if (!AgentTrajectoryEvent.ROUTE.equals(previous.event())) {
            throw new IllegalStateException("只能重新标注 route 事件，最近一条是 " + previous.event());
        }
        String safeDecision = RoleAgentSensitiveDataPolicy.redactModelText(decisionText);
        AgentTrajectoryEvent relabelled = new AgentTrajectoryEvent(
                previous.seq(), previous.event(), previous.runId(), previous.graphId(), previous.role(),
                previous.agent(), previous.model(), previous.turn(), previous.llmCallIndex(),
                previous.systemPromptHash(), safeDecision, previous.inputChars(), previous.inputHash(),
                previous.outputChars(), previous.outputHash(), previous.promptTokens(),
                previous.completionTokens(), previous.totalTokens(), previous.usageSource(),
                previous.outputKey(), previous.durationMs(),
                summarize(safeDecision + " | " + previous.summary()),
                previous.toolCalls(), previous.degraded(),
                previous.spanType(), previous.spanId(), previous.parentSpanId(),
                previous.startedAtMs(), previous.status(), previous.errorCategory(),
                previous.cachedTokens());
        events.set(events.size() - 1, relabelled);
        for (int idx = combinedEvents.size() - 1; idx >= 0; idx--) {
            AgentTrajectoryEvent candidate = combinedEvents.get(idx);
            if (!AgentTrajectoryEvent.SPAN.equals(candidate.event()) && candidate.seq() == previous.seq()) {
                combinedEvents.set(idx, relabelled);
                break;
            }
        }
        return relabelled;
    }

    public synchronized List<AgentTrajectoryEvent> events() {
        return eventsFrom(0);
    }

    /** 最近一条指定类型的事件；没有时返回 {@code null}。 */
    public synchronized AgentTrajectoryEvent last(String event) {
        for (int index = events.size() - 1; index >= 0; index--) {
            AgentTrajectoryEvent candidate = events.get(index);
            if (candidate.event().equals(event)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * @param fromIndex 之前的 {@link #size()}
     * @return 该下标之后新增的事件（不可变）
     */
    public synchronized List<AgentTrajectoryEvent> eventsFrom(int fromIndex) {
        if (fromIndex < 0 || fromIndex > events.size()) {
            throw new IllegalArgumentException("fromIndex 越界: " + fromIndex);
        }
        return List.copyOf(events.subList(fromIndex, events.size()));
    }

    /**
     * 记录一条真实的模型调用事件（route/model）：递增 {@code llmCallIndex}，
     * 并把脱敏后的 system prompt、输入、输出与 provider/估算 token 一起落进事件。
     *
     * @param event          事件类型：{@link AgentTrajectoryEvent#ROUTE} 或
     *                       {@link AgentTrajectoryEvent#MODEL}
     * @param agent          产生事件的节点名
     * @param model          唯一图模型名
     * @param systemPrompt   本次调用的 system message 原文（记录前脱敏并 hash）
     * @param inputText      模型输入原文（记录前脱敏并 hash）
     * @param outputText     模型输出原文（记录前脱敏并 hash）
     * @param usage          token 与来源
     * @param durationMs     耗时毫秒
     * @param decision       路由决策文本；无决策时 {@code null}
     * @param eventOutputKey 本次调用对应的专家 output key
     */
    public synchronized AgentTrajectoryEvent recordModel(String event, String agent, String model,
                                                         String systemPrompt, String inputText,
                                                         String outputText, UsageReport usage,
                                                         long durationMs, String decision,
                                                         String eventOutputKey) {
        int callIndex = llmCallIndex++;
        return append(event, agent, model, systemPrompt, inputText, outputText,
                usage, durationMs, decision, eventOutputKey, callIndex);
    }

    /**
     * 记录一条自定义类型、带 token 语义的事件（Task 9 的 {@code guardrail} 事件走这里）。
     */
    public synchronized AgentTrajectoryEvent recordWithUsage(String event, String agent, String model,
                                                             String inputText, String outputText,
                                                             UsageReport usage, long durationMs,
                                                             String decision) {
        return append(event, agent, model, "", inputText, outputText, usage, durationMs, decision,
                outputKey, llmCallIndex, List.of(), false);
    }

    /**
     * 记录一条<strong>属于显式降级出口</strong>的事件（Task 10 的交付物事实约束/兼容格式化失败
     * {@code finalize} 事件走这里）。
     *
     * <p>与 {@link #recordWithUsage} 的唯一差别是事件的 {@code degraded=true}：图的 finalize 在
     * 作者产出时就写过一条，事实门禁与格式化都在它之后才判定失败，因此终态必须另有一条
     * 带降级标记、且 {@code decision} 写明出口标签的事件——否则轨迹会声称运行成功。</p>
     *
     * <p>它不递增 {@code llmCallIndex}（这两个出口都不再发起模型调用；§10.1.6 的重试计在
     * {@code TracedChatModel} 那次真实调用上），但仍走同一个脱敏后的 {@code append} 入口。</p>
     */
    public synchronized AgentTrajectoryEvent recordDegraded(String event, String agent, String model,
                                                            String inputText, String outputText,
                                                            String decision) {
        return append(event, agent, model, "", inputText, outputText, null, 0L, decision,
                outputKey, llmCallIndex, List.of(), true);
    }

    /**
     * 记录一条 {@code tool} 事件（§11.2）：工具事件<strong>不调用模型</strong>，因此
     * {@code usageSource} 为空串、{@code systemPromptHash} 为空串，token 记为 0；
     * {@code model} 用本次运行的 pinned 图模型（工具是该模型在该图中选出来的），
     * 结构化 {@code toolCalls} 只带工具名、脱敏参数的 SHA-256、是否成功与结果字符数——
     * <strong>绝不保存工具参数原文</strong>。
     *
     * @param toolName        工具名
     * @param argsJson        模型提出的工具参数 JSON 原文；只用于算 hash 与判空，不落盘
     * @param ok              原工具是否成功返回
     * @param redactedResult  脱敏后的结果文本（字符数进事件，原文只截断成摘要）
     */
    public synchronized AgentTrajectoryEvent recordTool(String toolName, String argsJson, boolean ok,
                                                        String redactedResult) {
        String safeArgs = RoleAgentSensitiveDataPolicy.redactModelText(argsJson);
        AgentTrajectoryEvent.ToolCall toolCall = new AgentTrajectoryEvent.ToolCall(
                toolName, sha256(safeArgs), ok, redactedResult == null ? 0 : redactedResult.length());
        // 参数以脱敏文本进 append，因此事件的 inputChars/inputHash 与 toolCalls[].argsHash 同源同口径。
        return append(AgentTrajectoryEvent.TOOL, toolName, graphModel, "", safeArgs,
                redactedResult, null, 0L, "", toolCall.name(), llmCallIndex, List.of(toolCall), false);
    }

    /** 本次运行的 prompt token 合计（只统计标了 {@code provider} 的事件）。 */
    public synchronized long providerPromptTokens() {
        return sumProviderTokens(true);
    }

    /** 本次运行的 completion token 合计（只统计标了 {@code provider} 的事件）。 */
    public synchronized long providerCompletionTokens() {
        return sumProviderTokens(false);
    }

    /**
     * 本次运行由 {@code TokenCounter} 估算的 token 合计（provider usage 缺失的事件）。
     * 与 provider 合计<strong>分开</strong>统计，绝不混进同一个口径。
     *
     * <p><b>当前调用方</b>：Task 8 只把 provider 合计接进 {@code AgentOrchestration}
     * （见 {@code AgentGraphRegistry}）。本方法是<b>为 Task 9 的 {@code maxTotalTokens} 护栏准备的</b>：
     * stub/无 provider usage 的运行时，provider 合计恒为 0，护栏必须同时读这里才可能触发。</p>
     */
    public synchronized long estimatedTokens() {
        synchronized (events) {
            long total = 0L;
            for (AgentTrajectoryEvent event : events) {
                if (AgentTrajectoryEvent.USAGE_ESTIMATE.equals(event.usageSource())) {
                    total += event.totalTokens();
                }
            }
            return total;
        }
    }

    private long sumProviderTokens(boolean promptTokens) {
        synchronized (events) {
            long total = 0L;
            for (AgentTrajectoryEvent event : events) {
                if (!AgentTrajectoryEvent.USAGE_PROVIDER.equals(event.usageSource())) {
                    continue;
                }
                total += promptTokens ? event.promptTokens() : event.completionTokens();
            }
            return total;
        }
    }

    /**
     * 事件入口：先脱敏，再 hash、计数、截断，最后入列。
     *
     * <p>这里是全类唯一的“文本 → 事件”路径，因此 redact-before-hash 是结构性保证而不是纪律。
     * 各 {@code record*} 方法传入的文本即使已经脱敏过也会在这里再脱敏一次：脱敏是幂等的
     * （替换标记 {@code [已隐藏]} 不匹配任何敏感模式），重复调用只是防御性冗余，不会改变结果。</p>
     */
    /**
     * 记录单专家工具调用轮次超限事件（SPEC-02A FR-2A-06 / §9）。
     * 不含敏感信息、不记录工具入参原文。
     */
    public synchronized AgentTrajectoryEvent recordExpertRoundLimit(String expertName, int rounds, int maxRounds) {
        String decision = "EXPERT_ROUND_LIMIT rounds=" + rounds + "/" + maxRounds;
        String detail = "专家 " + expertName + " 工具调用轮次达到上限（" + maxRounds + "），已收敛返回。";
        return append("EXPERT_ROUND_LIMIT", expertName, "", "", "", detail, null, 0L, decision,
                outputKey, 0, List.of(), true);
    }

    private AgentTrajectoryEvent append(String event, String agent, String model,
                                        String systemPrompt, String inputText, String outputText,
                                        UsageReport usage, long durationMs, String decision,
                                        String eventOutputKey, int callIndex) {
        return append(event, agent, model, systemPrompt, inputText, outputText, usage, durationMs,
                decision, eventOutputKey, callIndex, List.of(), false);
    }

    /** 同 {@link #append}，额外带上结构化工具摘要（只有 {@code tool} 事件会用到）与降级标记。 */
    private AgentTrajectoryEvent append(String event, String agent, String model,
                                        String systemPrompt, String inputText, String outputText,
                                        UsageReport usage, long durationMs, String decision,
                                        String eventOutputKey, int callIndex,
                                        List<AgentTrajectoryEvent.ToolCall> toolCalls,
                                        boolean degraded) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(agent, "agent");
        String safeSystem = RoleAgentSensitiveDataPolicy.redactModelText(systemPrompt);
        String safeInput = RoleAgentSensitiveDataPolicy.redactModelText(inputText);
        String safeOutput = RoleAgentSensitiveDataPolicy.redactModelText(outputText);
        String safeDecision = RoleAgentSensitiveDataPolicy.redactModelText(decision);

        UsageReport report = usage == null
                ? new UsageReport(0, 0, AgentTrajectoryEvent.noUsageSource(), null)
                : usage;
        String summary = safeDecision.isEmpty() ? summarize(safeOutput)
                : summarize(safeDecision + " | " + safeOutput);

        String inferredSpanType = inferEventSpanType(event);
        String currentSpan = currentSpanId();
        long startedAtMs = Math.max(0L, monotonicOffsetMs(System.nanoTime()) - Math.max(durationMs, 0L));
        String eventStatus = degraded ? AgentTrajectoryEvent.SPAN_FAILED : AgentTrajectoryEvent.SPAN_SUCCEEDED;
        if (AgentTrajectoryEvent.TOOL.equals(event) && toolCalls != null && !toolCalls.isEmpty()
                && !toolCalls.get(0).ok()) {
            eventStatus = AgentTrajectoryEvent.SPAN_FAILED;
        }

        AgentTrajectoryEvent recorded = new AgentTrajectoryEvent(
                sequence.getAndIncrement(),
                event,
                runId,
                graphId,
                roleCode,
                agent,
                model,
                turn,
                callIndex,
                safeSystem.isEmpty() ? "" : sha256(safeSystem),
                safeDecision,
                safeInput.length(),
                sha256(safeInput),
                safeOutput.length(),
                sha256(safeOutput),
                Math.max(report.promptTokens(), 0),
                Math.max(report.completionTokens(), 0),
                Math.max(report.promptTokens(), 0) + Math.max(report.completionTokens(), 0),
                report.source(),
                eventOutputKey == null ? "" : eventOutputKey,
                Math.max(durationMs, 0L),
                summary,
                toolCalls == null ? List.of() : List.copyOf(toolCalls),
                degraded,
                inferredSpanType,
                currentSpan,
                "",
                startedAtMs,
                eventStatus,
                "",
                report.cachedTokens());
        events.add(recorded);
        combinedEvents.add(recorded);
        return recorded;
    }

    private String inferEventSpanType(String event) {
        return switch (event) {
            case AgentTrajectoryEvent.ROUTE -> AgentTrajectoryEvent.SPAN_ROUTE;
            case AgentTrajectoryEvent.MODEL -> AgentTrajectoryEvent.SPAN_FINAL_AUTHOR.equals(activeSpanType)
                    ? AgentTrajectoryEvent.SPAN_FINAL_AUTHOR : AgentTrajectoryEvent.SPAN_EXPERT;
            case AgentTrajectoryEvent.TOOL -> AgentTrajectoryEvent.SPAN_TOOL;
            case AgentTrajectoryEvent.FINALIZE -> AgentTrajectoryEvent.SPAN_FINAL_AUTHOR;
            default -> "";
        };
    }

    /** 摘要：脱敏后截断到 {@link AgentTrajectoryEvent#SUMMARY_MAX_CHARS} 字符。 */
    static String summarize(String redactedText) {
        if (redactedText == null || redactedText.isEmpty()) {
            return "";
        }
        return redactedText.length() <= AgentTrajectoryEvent.SUMMARY_MAX_CHARS
                ? redactedText
                : redactedText.substring(0, AgentTrajectoryEvent.SUMMARY_MAX_CHARS);
    }

    /**
     * 脱敏文本的 SHA-256，小写十六进制 64 字符。
     *
     * <p>包级可见性只服务于测试对照：{@code TrajectoryRecorderTest} 用它证明事件里的 hash
     * 等于“对脱敏文本再算一次”，而不等于对原文的 hash。</p>
     */
    static String sha256(String redactedText) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(redactedText.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte value : hashed) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 必须提供 SHA-256", ex);
        }
    }

    /** 测试对照入口：对给定文本直接算 SHA-256（脱敏由 {@link #append} 在事件入口完成）。 */
    public static String hashOf(String text) {
        return sha256(text);
    }

    public record SpanHandle(
            String spanId,
            String spanType,
            String agent,
            String parentSpanId,
            long startNanos,
            long startOffsetMs) {
    }

    /**
     * 一次模型调用的 token 与来源。
     *
     * @param promptTokens     prompt token 数
     * @param completionTokens completion token 数
     * @param source           只能是 {@link AgentTrajectoryEvent#USAGE_PROVIDER} 或
     *                         {@link AgentTrajectoryEvent#USAGE_ESTIMATE}
     * @param cachedTokens     缓存命中 token 数；provider 未提供时为 {@code null}（绝不写 0）
     */
    public record UsageReport(int promptTokens, int completionTokens, String source, Integer cachedTokens) {

        public UsageReport(int promptTokens, int completionTokens, String source) {
            this(promptTokens, completionTokens, source, null);
        }

        public UsageReport {
            source = source == null ? AgentTrajectoryEvent.noUsageSource() : source;
            if (!source.isEmpty()
                    && !AgentTrajectoryEvent.USAGE_PROVIDER.equals(source)
                    && !AgentTrajectoryEvent.USAGE_ESTIMATE.equals(source)) {
                throw new IllegalArgumentException("usageSource 只能是 provider/estimate: " + source);
            }
            if (cachedTokens != null && cachedTokens < 0) {
                throw new IllegalArgumentException("cachedTokens 不能为负: " + cachedTokens);
            }
        }

        /** provider 明确给出 usage。 */
        public static UsageReport provider(int promptTokens, int completionTokens) {
            return new UsageReport(promptTokens, completionTokens, AgentTrajectoryEvent.USAGE_PROVIDER, null);
        }

        /** provider 明确给出 usage（含可选 cachedTokens）。 */
        public static UsageReport provider(int promptTokens, int completionTokens, Integer cachedTokens) {
            return new UsageReport(promptTokens, completionTokens, AgentTrajectoryEvent.USAGE_PROVIDER, cachedTokens);
        }

        /** provider 没有 usage，由框架 {@code TokenCounter} 估算。 */
        public static UsageReport estimate(int promptTokens, int completionTokens) {
            return new UsageReport(promptTokens, completionTokens, AgentTrajectoryEvent.USAGE_ESTIMATE, null);
        }
    }
}
