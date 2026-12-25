package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.ModelOptionsUtils;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The single {@link ChatModel} entry point for the graph runtime（设计 §7.1 / §11.2 / §12.1）。
 *
 * <p><b>唯一模型入口</b>：它包住自动配置的原生 DashScope 模型，并把每一次请求的 model
 * 强制固定为 {@code qwen-plus}。pin 总是先<strong>拷贝</strong>再改：源已经是
 * {@link DashScopeChatOptions} 时走 {@link DashScopeChatOptions#fromOptions}，其他类型走
 * {@link ModelOptionsUtils#copyToTarget} 的 bean 拷贝路径（保留 tool-calling 字段与异名
 * portable options），因此绝不会就地改写调用方或 delegate 的实例。图链路的所有调用都经过这里；
 * 普通聊天（{@code /api/ai/chat}、{@code OpenAiChatService}）用自己的客户端，不经过本类。</p>
 *
 * <p><b>M3 补齐的三件事</b>：</p>
 * <ol>
 *   <li><b>deadline 预算</b>：每次调用的 timeout 精确等于
 *       {@code min(25s, 剩余预算 × 0.6)}，由 {@link AgentGraphRunContext} 在调用前保留、
 *       调用后只归还没用掉的部分；算出的额度低于
 *       {@link AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT}（1 秒）时直接
 *       {@link DeadlineExceededException} 且<strong>不联系 provider</strong>，
 *       绝不把整份预算交给一个专家。
 *       额度由 {@link AgentModelInvoker} 作用在 delegate 外层（{@code DashScopeChatOptions}
 *       没有 timeout 字段，已用 {@code javap} 核对）；</li>
 *   <li><b>usage 记账</b>：从 {@link ChatResponse} 的 provider usage 读 prompt/completion token，
 *       缺失时用框架 {@link TokenCounter} 估算并标 {@code usageSource=estimate}——
 *       两者绝不混在同一个口径里；</li>
 *   <li><b>轨迹事件</b>：把输入、输出、system prompt 先经
 *       {@link com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy#redactModelText}
 *       脱敏再交给 recorder（hash 因此永远基于脱敏文本），并带上 {@code turn}、
 *       {@code llmCallIndex}、{@code decision}、token 与 {@code outputKey}。</li>
 * </ol>
 *
 * <p>per-call attribution 仍由 {@link AgentModelCallScope} 显式传入，不从线程上下文猜测。</p>
 */
public class TracedChatModel implements ChatModel {

    /** 框架的近似 token 计数器（默认 4 字符/token）；provider usage 缺失时的唯一估算口径。 */
    private static final TokenCounter TOKEN_COUNTER = TokenCounter.approximateMsgCounter();

    private final ChatModel delegate;
    private final String modelName;
    private final AgentModelProvider provider;
    private final String baseUrl;
    private final AgentModelInvoker invoker;

    /**
     * 结构化日志边界（§11.5）；{@code null} 表示不发射（嵌入式/单测装配）。
     *
     * <p>生产装配由 {@code AgentGraphModelConfiguration} 注入；它在<strong>每次真实模型调用
     * 返回时</strong>立刻记一行 {@code ai_agent_llm}，而不是等运行结束——挂起的运行因此
     * 在日志里可见，每行的时间戳就是那次调用的时间。</p>
     */
    private final TrajectoryStructuredLogger structuredLogger;

    public TracedChatModel(ChatModel delegate, String modelName) {
        this(delegate, modelName, AgentModelProvider.DASHSCOPE_NATIVE, AgentModelInvoker.DEADLINE_AWARE, null);
    }

    /**
     * @param invoker provider 调用缝；测试可注入自己的实现来观察被授出的 timeout
     */
    public TracedChatModel(ChatModel delegate, String modelName, AgentModelInvoker invoker) {
        this(delegate, modelName, AgentModelProvider.DASHSCOPE_NATIVE, invoker, null);
    }

    /** 生产装配缝：在图链路唯一的模型入口上挂结构化日志（{@code null} 表示只记账、不发射）。 */
    public TracedChatModel(ChatModel delegate, String modelName,
                           TrajectoryStructuredLogger structuredLogger) {
        this(delegate, modelName, AgentModelProvider.DASHSCOPE_NATIVE, AgentModelInvoker.DEADLINE_AWARE,
                structuredLogger);
    }

    /**
     * @param invoker          provider 调用缝；测试可注入自己的实现来观察被授出的 timeout
     * @param structuredLogger 结构化日志边界；{@code null} 表示不发射
     */
    public TracedChatModel(ChatModel delegate, String modelName, AgentModelInvoker invoker,
                           TrajectoryStructuredLogger structuredLogger) {
        this(delegate, modelName, AgentModelProvider.DASHSCOPE_NATIVE, invoker, structuredLogger);
    }

    public TracedChatModel(ChatModel delegate, String modelName, AgentModelProvider provider,
                           TrajectoryStructuredLogger structuredLogger) {
        this(delegate, modelName, provider, null, AgentModelInvoker.DEADLINE_AWARE, structuredLogger);
    }

    public TracedChatModel(ChatModel delegate, String modelName, AgentModelProvider provider,
                           String baseUrl, TrajectoryStructuredLogger structuredLogger) {
        this(delegate, modelName, provider, baseUrl, AgentModelInvoker.DEADLINE_AWARE, structuredLogger);
    }

    public TracedChatModel(ChatModel delegate, String modelName, AgentModelProvider provider,
                           AgentModelInvoker invoker, TrajectoryStructuredLogger structuredLogger) {
        this(delegate, modelName, provider, null, invoker, structuredLogger);
    }

    public TracedChatModel(ChatModel delegate, String modelName, AgentModelProvider provider,
                           String baseUrl, AgentModelInvoker invoker,
                           TrajectoryStructuredLogger structuredLogger) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.modelName = Objects.requireNonNull(modelName, "modelName");
        this.provider = provider == null ? AgentModelProvider.DASHSCOPE_NATIVE : provider;
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim();
        this.invoker = invoker == null ? AgentModelInvoker.DEADLINE_AWARE : invoker;
        this.structuredLogger = structuredLogger;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        return call(prompt, null);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return stream(prompt, null);
    }

    /**
     * A {@link ChatModel} view that keeps the single pinned entry point but records every
     * call/stream as the {@code route}/{@code model} event named by {@code scope}. The
     * framework's ReactAgent only accepts a {@link ChatModel}, so handing each expert its
     * own scoped view is the explicit way to attribute its model calls.
     */
    public ChatModel scoped(AgentModelCallScope scope) {
        return new ScopedChatModel(this, Objects.requireNonNull(scope, "scope"));
    }

    /**
     * SPEC-04 FR-04-08：返回带节点级模型名覆写的作用域视图；严格复用同一 {@code delegate} 与
     * {@code provider}，绝不自动切换供应商。
     */
    public ChatModel scoped(AgentModelCallScope scope, String modelNameOverride) {
        return new ScopedChatModel(this, Objects.requireNonNull(scope, "scope").withModelNameOverride(modelNameOverride));
    }

    /**
     * 一次阻塞调用的完整记账路径：护栏检查 -> deadline 保留 -> 固定模型 -> provider ->
     * 归还余量 -> 轨迹事件。
     *
     * <p>护栏检查在<strong>最前面</strong>：触发时这次调用根本不发生（不 reserve、不联系 provider），
     * 并抛 {@link GuardrailTripException} 让图停住去 finalize / 让结果装配给出降级出口。</p>
     *
     * @param scope 轨迹归属；{@code null} 表示不做任何记账（内部/兼容调用）
     * @throws GuardrailTripException 轮次/调用/token 护栏已经越界（调用被拒绝，provider 不被触碰）
     * @throws DeadlineExceededException 算出的额度低于最小可用额度（1 秒）；异常带真实的
     *         {@code graphId}/{@code agent}（来自 scope）与当时的剩余预算
     */
    public ChatResponse call(Prompt prompt, AgentModelCallScope scope) {
        Objects.requireNonNull(prompt, "prompt");
        enforceGuardrail(scope);
        AgentGraphRunContext runContext = runContextOf(scope);
        AgentGraphRunContext.Reservation reservation = null;
        Duration remaining = Duration.ZERO;
        if (scope != null && runContext != null) {
            reservation = runContext.reserve(scope.graphId(), scope.agent());
            remaining = runContext.remaining().plus(reservation.granted());
        }
        declareGraphModel(scope);

        String effectiveModel = effectiveModelName(scope);
        Prompt pinned = pinModel(prompt, effectiveModel);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = invoker.invoke(scope == null ? "graph" : scope.graphId(),
                    scope == null ? "model-call" : scope.agent(),
                    delegate, pinned,
                    reservation == null ? AgentModelInvoker.UNBOUNDED : reservation.granted(),
                    runContext == null ? Duration.ZERO : remaining);
        }
        catch (RuntimeException | Error failure) {
            if (reservation != null) {
                // 2026-09-18 修正（线上 runs 117/121/122 的"神秘 30 秒"）：
                // 失败只吃掉**实测花掉的时间**，不再把整份额度永久扣掉。
                //
                // 此前这里是 release(reservation, reservation.granted()) ——"provider 卡住不会让预算
                // 凭空回来"。但失败在轨迹里**不留任何事件**，于是失败尝试花掉的时间在账本上完全不可见：
                // 实测每次 provider 尝试约 12 秒被超时掐断，而它扣掉的是当次授出的额度（首次可达 25 秒）。
                // 一次 12 秒的超时因此能吃掉 25 秒预算，图上还没走到作者就把 120 秒预算耗光，
                // 表现为"墙钟 47 秒、模型时间 17 秒、预算报 0ms"。
                //
                // 归还口径与成功路径完全一致：只记真正花掉的那部分（由 invoker 报告实测耗时）。
                // 这不会让"卡住的 provider"凭空变快——真正跑满额度的调用仍然吃掉整份额度。
                Duration spent = consumedOnFailure(failure, startedAt);
                runContext.release(reservation, spent);
            }
            throw failure;
        }
        Duration consumed = consumedOf(response, startedAt);
        if (reservation != null) {
            runContext.release(reservation, consumed);
        }
        recordModel(scope, effectiveModel, prompt, response, consumed, textOf(response));
        // token 护栏只能在记账之后判：token 来自刚写下的那条 route/model 事件。
        checkTokenGuardrailAfterCall(scope);
        return response;
    }

    /**
     * 本次调用的耗时口径：{@link AgentModelInvoker#remainingAfter} 给出实测值时用它，
     * 否则回退到本类的墙钟测量（{@code SyncLatencyBudgetTest} 的 stub 用后者注入确定值）。
     */
    private Duration consumedOf(ChatResponse response, long startedAt) {
        Duration wallClock = Duration.ofNanos(System.nanoTime() - startedAt);
        Duration measured = invoker.remainingAfter(delegate, wallClock, response);
        if (measured != null && !measured.isZero() && !measured.isNegative()) {
            return measured;
        }
        return wallClock.isNegative() ? Duration.ZERO : wallClock;
    }

    /**
     * 失败路径的耗时口径：与成功路径共用 {@link #consumedOf} 的实测来源，只是没有 response。
     *
     * <p>实测优先（{@code DeadlineAwareInvoker} 报告真实墙钟；测试 stub 注入确定值），
     * 拿不到实测值时退回本类的墙钟测量——两者都不会把"没花掉的时间"记账。</p>
     */
    private Duration consumedOnFailure(Throwable failure, long startedAt) {
        Duration wallClock = Duration.ofNanos(System.nanoTime() - startedAt);
        Duration measured = invoker.remainingAfter(delegate, wallClock, null);
        if (measured != null && !measured.isZero() && !measured.isNegative()) {
            return measured;
        }
        return wallClock.isNegative() ? Duration.ZERO : wallClock;
    }

    /**
     * 记录一次流式调用：额度在订阅前保留，flux 正常完成 / 出错 / <strong>被取消</strong> 时归还，
     * 事件在正常完成时写一条。
     *
     * <p>取消路径（{@code doOnCancel}）不能漏：留着不还就等于这次运行永久丢掉一份额度，
     * 而后面的专家/final author 会被一个根本没跑完的流饿死。</p>
     *
     * <p>护栏检查与 {@link #call(Prompt, AgentModelCallScope)} 共用同一个强制点与同一份计数，
     * 因此无论专家走流式还是非流式路径，每一次真实模型调用都被计入同一条上限。</p>
     */
    public Flux<ChatResponse> stream(Prompt prompt, AgentModelCallScope scope) {
        Objects.requireNonNull(prompt, "prompt");
        enforceGuardrail(scope);
        AgentGraphRunContext runContext = runContextOf(scope);
        AgentGraphRunContext.Reservation reservation = null;
        if (scope != null && runContext != null) {
            reservation = runContext.reserve(scope.graphId(), scope.agent());
        }
        declareGraphModel(scope);

        String effectiveModel = effectiveModelName(scope);
        Prompt pinned = pinModel(prompt, effectiveModel);
        StringBuilder aggregated = new StringBuilder();
        long startedAt = System.nanoTime();
        AgentGraphRunContext.Reservation held = reservation;
        AgentGraphRunContext context = runContext;
        return delegate.stream(pinned)
                .doOnNext(response -> {
                    if (scope != null && scope.recorder() != null) {
                        scope.recorder().markFirstFeedbackIfUnset();
                    }
                    aggregated.append(textOf(response));
                })
                .doOnComplete(() -> {
                    Duration consumed = Duration.ofNanos(System.nanoTime() - startedAt);
                    if (held != null && context != null) {
                        context.release(held, consumed);
                    }
                    recordModel(scope, effectiveModel, prompt, null, consumed, aggregated.toString());
                    // token 护栏与阻塞路径同点：记账之后判定。
                    checkTokenGuardrailAfterCall(scope);
                })
                .doOnError(error -> {
                    if (held != null && context != null) {
                        // 流失败：这一次调用把自己那份额度吃掉。
                        context.release(held, held.granted());
                    }
                })
                .doOnCancel(() -> {
                    if (held != null && context != null) {
                        // 主动取消：没有产出可交付，同样按“额度已消耗”处理。
                        context.release(held, held.granted());
                    }
                });
    }

    /** 声明本次运行的 pinned 模型名，供工具事件填充 §11.2 的 {@code model} 字段。 */
    private void declareGraphModel(AgentModelCallScope scope) {
        if (scope != null) {
            scope.recorder().useGraphModel(modelName);
        }
    }

    /**
     * 唯一护栏强制点：在<em>真正调用 provider 之前</em>记账并判定<strong>调用上限</strong>。
     *
     * <p>护栏来自 {@link AgentModelCallScope#guardrail()}，因此它是<strong>per-run</strong> 的：
     * 本类是共享 Bean（Task 15 会有 4 个 worker 并发跑图），把护栏放在字段上会让两个并发运行
     * 互相覆盖——一个运行触发上限后，另一个也会被判成降级。挂在 scope 上就不存在这个共享状态。</p>
     *
     * <p>触发时把护栏状态写进 recorder 的 {@code guardrail} 事件（恰一条），随后抛
     * {@link GuardrailTripException}——专家节点把它转成“去 finalize”的状态更新，
     * 结果装配也把它归成显式 {@code DEGRADED}。</p>
     */
    private void enforceGuardrail(AgentModelCallScope scope) {
        AgentGraphGuardrail guardrail = guardrailOf(scope);
        if (guardrail == null) {
            return;
        }
        guardrail.checkBeforeModelStep(scope.agent());
        throwIfTripped(guardrail, scope);
    }

    /**
     * 调用返回之后的 token 护栏：token 只在此刻可读（刚写完 {@code route}/{@code model} 事件）。
     *
     * <p>此处抛 {@link GuardrailTripException} 不会丢数据——回复已经记账、已经写进轨迹；
     * 图只是停住，结果归成显式 {@code DEGRADED}，不会带着超限上下文继续跑。</p>
     */
    private void checkTokenGuardrailAfterCall(AgentModelCallScope scope) {
        AgentGraphGuardrail guardrail = guardrailOf(scope);
        if (guardrail == null) {
            return;
        }
        guardrail.checkAfterModelStep(scope.agent());
        throwIfTripped(guardrail, scope);
    }

    private static AgentGraphGuardrail guardrailOf(AgentModelCallScope scope) {
        return scope == null ? null : scope.guardrail();
    }

    private static void throwIfTripped(AgentGraphGuardrail guardrail, AgentModelCallScope scope) {
        if (!guardrail.tripped().isEmpty()) {
            throw new GuardrailTripException(scope.graphId(), guardrail.tripped(),
                    scope.agent(), guardrail.reason());
        }
    }

    /**
     * Records the {@code finalize} event. The finalize node does not call the model - the
     * delivery was already produced by the final author's output key - but it goes
     * through the same event contract so the run's trajectory has a single recorder.
     */
    public AgentTrajectoryEvent recordFinalize(AgentModelCallScope scope, String deliveryText) {
        Objects.requireNonNull(scope, "scope");
        AgentTrajectoryRecorder recorder = scope.recorder();
        if (recorder.outputKey().isEmpty()) {
            recorder.useOutputKey(scope.agent());
        }
        return recorder.recordWithUsage(scope.event(), scope.agent(), modelName, "", deliveryText,
                null, 0L, "");
    }

    /**
     * 落一条 {@code route}/{@code model} 事件：先脱敏再 hash（recorder 内部完成），
     * token 有 provider usage 就标 {@code provider}，否则用框架 {@code TokenCounter} 估算并标
     * {@code estimate}。
     *
     * <p><b>结构化日志在产生点发射</b>（§11.5）：事件刚写下就交给
     * {@link TrajectoryStructuredLogger}，因此挂起的运行也看得见每一次真实调用，
     * 而且每行的时间戳就是这次调用的时间。{@code requestId} 用 recorder 上绑定的值
     * （入口线程捕获），不是"发射点的线程恰好带着 MDC"。</p>
     */
    private void recordModel(AgentModelCallScope scope, String effectiveModel, Prompt prompt, ChatResponse response,
                             Duration consumed, String output) {
        if (scope == null) {
            return;
        }
        String systemPrompt = systemText(prompt);
        String input = instructionText(prompt);
        AgentTrajectoryRecorder.UsageReport usage = usageOf(prompt, response, output);
        AgentTrajectoryRecorder recorder = scope.recorder();
        AgentTrajectoryEvent event = recorder.recordModel(scope.event(), scope.agent(), effectiveModel,
                systemPrompt, input, output, usage, consumed.toMillis(), null,
                recorder.outputKey());
        if (structuredLogger != null
                && (AgentTrajectoryEvent.ROUTE.equals(event.event())
                        || AgentTrajectoryEvent.MODEL.equals(event.event()))) {
            structuredLogger.logModelCall(recorder.runId(), recorder.requestId(), event);
        }
    }

    private String effectiveModelName(AgentModelCallScope scope) {
        if (scope != null && scope.modelNameOverride() != null && !scope.modelNameOverride().isBlank()) {
            return scope.modelNameOverride().trim();
        }
        return modelName;
    }

    /**
     * token 来源判定（§11.2）：provider 明确给出 usage 时整体标 {@code provider}
     * （缺失的一侧按 0 计，绝不用估算值补另一边）；provider 没有 usage 时才整条改成
     * {@code TokenCounter} 估算并标 {@code estimate}——两者绝不混在同一个口径里。
     *
     * <p><b>“provider 没有 usage”怎么判定</b>：Spring AI 的 {@code ChatResponseMetadata} 缺省就把
     * usage 初始化成 {@link EmptyUsage} 而不是 {@code null}，且 {@code EmptyUsage.getPromptTokens()}
     * 返回 0 而不是 {@code null}（已用 {@code javap -c} 核对）。所以只判 {@code null} 会把
     * “没有 usage”误标成 {@code provider}；这里改成“没有 Usage 对象，或两个计数都不为正”。</p>
     */
    static AgentTrajectoryRecorder.UsageReport usageOf(Prompt prompt, ChatResponse response, String output) {
        Usage usage = usage(response);
        Integer promptTokens = usage == null ? null : usage.getPromptTokens();
        Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
        int reportedPrompt = promptTokens == null ? 0 : promptTokens;
        int reportedCompletion = completionTokens == null ? 0 : completionTokens;
        if (reportedPrompt > 0 || reportedCompletion > 0) {
            return AgentTrajectoryRecorder.UsageReport.provider(
                    reportedPrompt, reportedCompletion, extractCachedTokens(usage));
        }
        int estimatedPrompt = prompt == null ? 0 : TOKEN_COUNTER.countTokens(prompt.getInstructions());
        int estimatedCompletion = output == null || output.isEmpty()
                ? 0
                : TOKEN_COUNTER.countTokens(List.of(
                        new org.springframework.ai.chat.messages.AssistantMessage(output)));
        return AgentTrajectoryRecorder.UsageReport.estimate(estimatedPrompt, estimatedCompletion);
    }

    /**
     * 从 provider 原生 usage 提取缓存命中 token（{@code cached_tokens} / {@code cachedTokens} /
     * {@code prompt_tokens_details.cached_tokens}）。不可用时返回 {@code null}，绝不伪造 {@code 0}。
     */
    static Integer extractCachedTokens(Usage usage) {
        if (usage == null) {
            return null;
        }
        Object nativeUsage = usage.getNativeUsage();
        if (nativeUsage == null) {
            return null;
        }
        if (nativeUsage instanceof java.util.Map<?, ?> map) {
            Integer direct = asNonNegativeInt(firstNonNull(map.get("cached_tokens"), map.get("cachedTokens")));
            if (direct != null) {
                return direct;
            }
            Object details = firstNonNull(map.get("prompt_tokens_details"),
                    map.get("promptTokensDetails"), map.get("input_tokens_details"));
            if (details instanceof java.util.Map<?, ?> detailsMap) {
                return asNonNegativeInt(firstNonNull(detailsMap.get("cached_tokens"), detailsMap.get("cachedTokens")));
            }
            return extractPojoCachedTokens(details);
        }
        return extractPojoCachedTokens(nativeUsage);
    }

    private static Integer extractPojoCachedTokens(Object target) {
        if (target == null) {
            return null;
        }
        Integer direct = invokeIntAccessor(target, "getCachedTokens", "cachedTokens", "getCached_tokens");
        if (direct != null) {
            return direct;
        }
        Object details = invokeObjectAccessor(target, "getPromptTokensDetails", "promptTokensDetails",
                "getInputTokensDetails", "inputTokensDetails");
        if (details instanceof java.util.Map<?, ?> detailsMap) {
            return asNonNegativeInt(firstNonNull(detailsMap.get("cached_tokens"), detailsMap.get("cachedTokens")));
        }
        if (details != null) {
            return invokeIntAccessor(details, "getCachedTokens", "cachedTokens", "getCached_tokens");
        }
        return null;
    }

    private static Integer invokeIntAccessor(Object target, String... methodNames) {
        Object value = invokeObjectAccessor(target, methodNames);
        return asNonNegativeInt(value);
    }

    private static Object invokeObjectAccessor(Object target, String... methodNames) {
        for (String name : methodNames) {
            try {
                java.lang.reflect.Method method = target.getClass().getMethod(name);
                method.setAccessible(true);
                Object result = method.invoke(target);
                if (result != null) {
                    return result;
                }
            } catch (ReflectiveOperationException ignored) {
                // Ignore absent accessors
            }
        }
        return null;
    }

    private static Object firstNonNull(Object... candidates) {
        for (Object candidate : candidates) {
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private static Integer asNonNegativeInt(Object value) {
        if (value instanceof Number number) {
            int v = number.intValue();
            return v >= 0 ? v : null;
        }
        return null;
    }

    /** provider usage；缺省的空 usage 对象按“没有 usage”处理。 */
    private static Usage usage(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return null;
        }
        Usage usage = response.getMetadata().getUsage();
        return usage instanceof EmptyUsage ? null : usage;
    }

    private static AgentGraphRunContext runContextOf(AgentModelCallScope scope) {
        if (scope == null) {
            return null;
        }
        AgentTrajectoryRecorder recorder = scope.recorder();
        return recorder == null ? null : recorder.runContext();
    }

    /** system message 文本；没有 system message 时为空串（此时事件不带 systemPromptHash）。 */
    static String systemText(Prompt prompt) {
        if (prompt == null || prompt.getInstructions() == null) {
            return "";
        }
        return prompt.getInstructions().stream()
                .filter(SystemMessage.class::isInstance)
                .map(Message::getText)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
    }

    static String instructionText(Prompt prompt) {
        if (prompt == null || prompt.getInstructions() == null) {
            return "";
        }
        return prompt.getInstructions().stream()
                .map(Message::getText)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
    }

    private static String textOf(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return pinOptions(delegate.getDefaultOptions());
    }

    public String getModelName() {
        return modelName;
    }

    public AgentModelProvider getProvider() {
        return provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public boolean isDashScopeCompatibleEndpoint() {
        return provider == AgentModelProvider.OPENAI_COMPATIBLE
                && baseUrl != null
                && baseUrl.toLowerCase(java.util.Locale.ROOT).contains("dashscope.aliyuncs.com");
    }

    public ChatModel getDelegate() {
        return delegate;
    }

    private Prompt pinModel(Prompt prompt, String targetModelName) {
        return new Prompt(prompt.getInstructions(), pinOptions(prompt.getOptions(), targetModelName));
    }

    /**
     * Copies the source options into a fresh protocol-specific options instance
     * ({@link DashScopeChatOptions} or {@link OpenAiChatOptions}), then forces the pinned
     * model. Always returns a fresh non-aliasing instance so caller options and delegate
     * defaults are never mutated.
     */
    private ChatOptions pinOptions(ChatOptions source) {
        return pinOptions(source, modelName);
    }

    private ChatOptions pinOptions(ChatOptions source, String targetModelName) {
        if (provider == AgentModelProvider.OPENAI_COMPATIBLE) {
            return pinOpenAiOptions(source, targetModelName);
        }
        return pinDashScopeOptions(source, targetModelName);
    }

    private DashScopeChatOptions pinDashScopeOptions(ChatOptions source, String targetModelName) {
        DashScopeChatOptions pinned;
        if (source == null) {
            pinned = new DashScopeChatOptions();
        }
        else if (source instanceof DashScopeChatOptions dashScope) {
            pinned = DashScopeChatOptions.fromOptions(dashScope);
            if (dashScope.getResponseFormat() != null) {
                pinned.setResponseFormat(dashScope.getResponseFormat());
            }
            if (dashScope.getEnableThinking() != null) {
                pinned.setEnableThinking(dashScope.getEnableThinking());
            }
            if (dashScope.getThinkingBudget() != null) {
                pinned.setThinkingBudget(dashScope.getThinkingBudget());
            }
            if (dashScope.getExtraBody() != null && !dashScope.getExtraBody().isEmpty()) {
                pinned.setExtraBody(new LinkedHashMap<>(dashScope.getExtraBody()));
            }
        }
        else if (source instanceof ToolCallingChatOptions toolCalling) {
            pinned = new DashScopeChatOptions();
            copyPortableOptions(source, pinned);
            copyToolCallingFields(toolCalling, pinned);
        }
        else {
            pinned = ModelOptionsUtils.copyToTarget(source, ChatOptions.class, DashScopeChatOptions.class);
            copyPortableOptions(source, pinned);
        }
        pinned.setModel(targetModelName);
        return pinned;
    }

    private OpenAiChatOptions pinOpenAiOptions(ChatOptions source, String targetModelName) {
        OpenAiChatOptions pinned;
        if (source == null) {
            pinned = new OpenAiChatOptions();
        }
        else if (source instanceof OpenAiChatOptions openAi) {
            pinned = OpenAiChatOptions.fromOptions(openAi);
            copyToolCallingFields(openAi, pinned);
            if (openAi.getResponseFormat() != null) {
                pinned.setResponseFormat(openAi.getResponseFormat());
            }
            if (openAi.getExtraBody() != null && !openAi.getExtraBody().isEmpty()) {
                pinned.setExtraBody(new LinkedHashMap<>(openAi.getExtraBody()));
            }
        }
        else if (source instanceof ToolCallingChatOptions toolCalling) {
            pinned = new OpenAiChatOptions();
            copyPortableOptions(source, pinned);
            copyToolCallingFields(toolCalling, pinned);
        }
        else {
            pinned = ModelOptionsUtils.copyToTarget(source, ChatOptions.class, OpenAiChatOptions.class);
            copyPortableOptions(source, pinned);
        }
        pinned.setModel(targetModelName);
        return pinned;
    }

    private static void copyPortableOptions(ChatOptions source, DashScopeChatOptions target) {
        if (source.getTemperature() != null) {
            target.setTemperature(source.getTemperature());
        }
        if (source.getTopP() != null) {
            target.setTopP(source.getTopP());
        }
        if (source.getTopK() != null) {
            target.setTopK(source.getTopK());
        }
        if (source.getMaxTokens() != null) {
            target.setMaxTokens(source.getMaxTokens());
        }
        if (source.getStopSequences() != null) {
            target.setStop(new ArrayList<>(source.getStopSequences()));
        }
    }

    private static void copyPortableOptions(ChatOptions source, OpenAiChatOptions target) {
        if (source.getTemperature() != null) {
            target.setTemperature(source.getTemperature());
        }
        if (source.getTopP() != null) {
            target.setTopP(source.getTopP());
        }
        if (source.getMaxTokens() != null) {
            target.setMaxTokens(source.getMaxTokens());
        }
        if (source.getStopSequences() != null) {
            target.setStopSequences(new ArrayList<>(source.getStopSequences()));
        }
        if (source.getFrequencyPenalty() != null) {
            target.setFrequencyPenalty(source.getFrequencyPenalty());
        }
        if (source.getPresencePenalty() != null) {
            target.setPresencePenalty(source.getPresencePenalty());
        }
    }

    private static void copyToolCallingFields(ToolCallingChatOptions source, ToolCallingChatOptions target) {
        if (source.getToolCallbacks() != null) {
            target.setToolCallbacks(new ArrayList<>(source.getToolCallbacks()));
        }
        if (source.getToolNames() != null) {
            target.setToolNames(new LinkedHashSet<>(source.getToolNames()));
        }
        if (source.getToolContext() != null) {
            target.setToolContext(new LinkedHashMap<>(source.getToolContext()));
        }
        if (source.getInternalToolExecutionEnabled() != null) {
            target.setInternalToolExecutionEnabled(source.getInternalToolExecutionEnabled());
        }
    }

    /** The scoped view handed to framework agents; it never re-implements the pin. */
    private static final class ScopedChatModel implements ChatModel {

        private final TracedChatModel owner;
        private final AgentModelCallScope scope;

        private ScopedChatModel(TracedChatModel owner, AgentModelCallScope scope) {
            this.owner = owner;
            this.scope = scope;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return owner.call(prompt, scope);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return owner.stream(prompt, scope);
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return owner.getDefaultOptions();
        }
    }
}
