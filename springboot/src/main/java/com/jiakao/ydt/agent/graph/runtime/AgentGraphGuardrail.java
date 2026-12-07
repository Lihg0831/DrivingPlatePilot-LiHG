package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.ai.tool.ToolCallback;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一条图运行的护栏执行器（设计 §12.1 / §12.2，Task 9 的治理核心）。
 *
 * <p><b>三条护栏 + 一个预算出口</b>，全部来自 YAML {@code guardrails}：</p>
 * <ol>
 *   <li>{@code maxRounds}：{@code turn >= maxRounds}；</li>
 *   <li>{@code maxLlmCalls}：{@code llmCallCount >= maxLlmCalls}——计数包含 Supervisor
 *       单次进入内的<strong>非法路由重试</strong>（§6.5 要求每一次模型调用都被计数）；</li>
 *   <li>{@code maxTotalTokens}：{@code totalTokens >= maxTotalTokens}，总数读
 *       {@link AgentTrajectoryRecorder} 的 <em>provider + estimate</em> 合计。
 *       绝不能只读 provider 合计：默认离线/无 usage 的运行时它恒为 0，
 *       护栏会静默退化成一句空话；</li>
 *   <li>{@code maxDeadline}：{@link DeadlineExceededException}——单次调用算不出
 *       {@link AgentGraphRunContext#MINIMUM_VIABLE_TIMEOUT} 时由 {@link TracedChatModel} 抛出，
 *       本类只负责把这条出口记成同一形状的降级结果。</li>
 * </ol>
 *
 * <p><b>检查位置</b>：每一次 route / model / tool 步骤<strong>之前</strong>
 * （{@link #checkBeforeRouteStep}、{@link #checkBeforeModelStep}、{@link #checkBeforeToolStep}）。
 * 触发时本类立刻把护栏状态记进轨迹（一条 {@code guardrail} 事件），随后图按“去 finalize”停住——
 * 不再有任何 provider 调用。</p>
 *
 * <p><b>原子性</b>：护栏的“检查 + 触发 + 计数”在同一个监视器里完成，因此并行相邻的节点
 * 不可能同时越过同一条上限，也不可能把同一个触发算两遍。计数器是 {@link Integer}
 * （{@link AgentGraphStateKeys#TOTAL_TOKENS} 的类型契约：框架的 Jackson 状态克隆无法回读装箱
 * {@code Long}）。</p>
 *
 * <p><b>脱敏</b>：写进轨迹的触发原因先经
 * {@link RoleAgentSensitiveDataPolicy#redactModelText} 再截断；降级文案由本类拼装，
 * 只含护栏名、上限值与结构化原因，<strong>不含</strong> prompt 原文、模型输出、JWT、SQL 或凭据。</p>
 *
 * <p><b>Minor 8（类体积）</b>：本类目前同时承担“计数与上限判定”“触发记账”“降级文案拼装”
 * 与“工具回调包装”。下一步自然的拆分点是把<strong>降级文案</strong>
 * （{@link #delivery}/{@link #postDeliveryNotice}/{@link #noDeliveryNotice}）搬到
 * {@code AgentGraphDegradeText} 或与 registry 的降级映射合并；本轮不做结构性重排，
 * 以免把行为修正与搬迁混进同一个 diff（Task 11 落结果装配时可顺手完成）。</p>
 */
public final class AgentGraphGuardrail {

    /** {@code guardrails.maxRounds} 的键名（与 YAML 逐字一致）。 */
    public static final String MAX_ROUNDS = "maxRounds";

    /** {@code guardrails.maxLlmCalls} 的键名。 */
    public static final String MAX_LLM_CALLS = "maxLlmCalls";

    /** {@code guardrails.maxTotalTokens} 的键名。 */
    public static final String MAX_TOTAL_TOKENS = "maxTotalTokens";

    /** 预算耗尽（{@link DeadlineExceededException}）的护栏名。 */
    public static final String MAX_DEADLINE = "maxDeadline";

    /** 单专家 ReAct 工具轮次上限事件与护栏标识（SPEC-02A FR-2A-06）。 */
    public static final String EXPERT_ROUND_LIMIT = "EXPERT_ROUND_LIMIT";

    /** 三条 YAML 护栏键的顺序（维护性守卫：测试逐字锁定它）。 */
    public static final List<String> KEYS = List.of(MAX_ROUNDS, MAX_LLM_CALLS, MAX_TOTAL_TOKENS);

    /** 未识别分类的用户可读说法（所有字典未命中的 kind 共用）。 */
    private static final String UNKNOWN_FAILURE = "未识别的运行失败";

    /**
     * 所有可能出现在 {@code guardrailTripped} / 降级 {@code kind} 里的<strong>具名分类</strong>
     * → 用户能读的中文说法。
     *
     * <p>取值与前端 {@code vue/src/utils/labelMaps.js} 的 {@code GUARDRAIL_LABELS}
     * <strong>逐字一致</strong>：同一个标识符不能在「图编排摘要」里叫「模型调用上限」、
     * 在降级交付物里又叫别的。</p>
     *
     * <p>它只是把<em>已知</em>分类说得更准；未命中的分类由 {@link #displayName(String)} 兜到
     * {@link #UNKNOWN_FAILURE}，因此新增分类不需要先改这里就不会漏英文。</p>
     */
    private static final Map<String, String> DISPLAY_NAMES = Map.ofEntries(
            Map.entry(MAX_ROUNDS, "轮次上限"),
            Map.entry(MAX_LLM_CALLS, "模型调用上限"),
            Map.entry(MAX_TOTAL_TOKENS, "Token 上限"),
            Map.entry(MAX_DEADLINE, "本次运行时长上限"),
            // 分类名与 classify 的原因文案刻意不同词（「模型服务异常」/「模型服务调用失败（节点 X）」），
            // 否则降级通知会写成「本次运行提前结束（模型服务调用失败）：模型服务调用失败…」。
            Map.entry("provider", "模型服务异常"),
            Map.entry("routing", "调度未收敛"));

    /**
     * 护栏名 / 降级分类 → 用户可读的中文说法。
     *
     * <p><b>用户 2026-09-20：内部配置键不得出现在用户可见文案里。</b>
     * {@code maxRounds}/{@code maxLlmCalls}/{@code maxTotalTokens}/{@code maxDeadline} 是 YAML 的
     * {@code guardrails} 键名，也是<em>状态与契约值</em>（{@link #KEYS} 与
     * {@code orchestration.guardrailTripped()} 都逐字依赖它们），因此<strong>不改值</strong>：
     * 只在把它们拼进中文原因/通知时换成可读说法，前端展示层用同一批字典映射字段值。</p>
     *
     * <p><b>用户 2026-09-20（R33）：未识别的分类"按构造"落中文。</b>
     * 契约是一句与集合无关的话：<b>字典命中 → 具名中文；其余一律 → {@link #UNKNOWN_FAILURE}</b>，
     * <strong>永不</strong>直出原值。枚举式兜底有两个洞——{@code AgentGraphRegistry.classify}
     * 将来新增分支时任何"已知出口"清单都追不上；按形状匹配又漏掉了 classify 的兜底分支确实可能
     * 返回的裸 JDK 名（{@code failureType} 取 {@code getSimpleName()}，{@code Exception} /
     * {@code Error} / {@code Throwable} 会原样返回）。这条契约把两个洞一起堵上。</p>
     *
     * <p>注意与 {@code graphId}/{@code finalAuthor} 的区别：那两个是 §4.3 划给展示层的
     * <em>标识符值</em>，未命中时保留英文兜底（前端 {@code formatGraphId}/{@code formatFinalAuthor}）；
     * 分类值是内部实现细节，不享受这条兜底。</p>
     */
    public static String displayName(String guardrail) {
        if (guardrail == null || guardrail.isBlank()) {
            return "";
        }
        String mapped = DISPLAY_NAMES.get(guardrail);
        return mapped != null ? mapped : UNKNOWN_FAILURE;
    }

    /** 降级交付物的最大字符数（脱敏后）。 */
    private static final int DELIVERY_MAX_CHARS = 512;

    private final String graphId;
    private final AgentTrajectoryRecorder recorder;
    private final int maxRounds;
    private final int maxLlmCalls;
    private final long maxTotalTokens;
    private final int maxExpertToolRounds;
    private final java.util.concurrent.ConcurrentHashMap<String, AtomicInteger> expertToolRounds =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Supervisor 轮次；与 {@link AgentGraphStateKeys#TURN} 同源同值。 */
    private final AtomicInteger turn = new AtomicInteger();

    /** 运行内模型调用计数；与 {@link AgentGraphStateKeys#LLM_CALL_COUNT} 同源同值。 */
    private final AtomicInteger llmCallCount = new AtomicInteger();

    /** 已触发的护栏名；未触发时为空串。 */
    private String tripped = "";

    /** 触发原因（脱敏）；未触发时为空串。 */
    private String reason = "";

    /** 触发时刻的剩余运行预算；没有运行上下文时为 {@code null}。 */
    private Duration remainingAtTrip;

    /** final author 已经产出的交付物原文；尚未产出时为空串（§13.1 的组合规则需要它）。 */
    private String delivered = "";

    /** final author 是否始终没有产出交付物（区分 incomplete 与 completed）。 */
    private boolean deliveryMissing;

    private AgentGraphGuardrail(String graphId, AgentTrajectoryRecorder recorder,
                               int maxRounds, int maxLlmCalls, long maxTotalTokens,
                               int maxExpertToolRounds) {
        if (maxRounds <= 0) {
            throw new IllegalArgumentException("maxRounds 必须为正数，实际为 " + maxRounds);
        }
        if (maxLlmCalls <= 0) {
            throw new IllegalArgumentException("maxLlmCalls 必须为正数，实际为 " + maxLlmCalls);
        }
        if (maxTotalTokens <= 0) {
            throw new IllegalArgumentException("maxTotalTokens 必须为正数，实际为 " + maxTotalTokens);
        }
        this.graphId = Objects.requireNonNull(graphId, "graphId");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.maxRounds = maxRounds;
        this.maxLlmCalls = maxLlmCalls;
        this.maxTotalTokens = maxTotalTokens;
        this.maxExpertToolRounds = maxExpertToolRounds > 0
                ? maxExpertToolRounds
                : AgentGraphDefinition.Guardrails.DEFAULT_MAX_EXPERT_TOOL_ROUNDS;
    }

    public AgentGraphGuardrail(String graphId, AgentGraphDefinition.Guardrails guardrails,
                               AgentTrajectoryRecorder recorder) {
        this(graphId, recorder,
                Objects.requireNonNull(guardrails, "guardrails").maxRounds(),
                guardrails.maxLlmCalls(),
                guardrails.maxTotalTokens(),
                guardrails.effectiveMaxExpertToolRounds());
    }

    /**
     * 生产入口：护栏数值只从 YAML {@code guardrails} 读取，没有第二份缺省值。
     *
     * @throws IllegalArgumentException 任一上限不是正数（坏配置在建图期就失败）
     */
    public static AgentGraphGuardrail of(AgentGraphDefinition definition, AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(definition, "definition");
        AgentGraphDefinition.Guardrails guardrails = Objects.requireNonNull(
                definition.guardrails(), "definition.guardrails");
        return new AgentGraphGuardrail(definition.graphId(), recorder,
                guardrails.maxRounds(), guardrails.maxLlmCalls(), guardrails.maxTotalTokens(),
                guardrails.effectiveMaxExpertToolRounds());
    }

    public int maxRounds() {
        return maxRounds;
    }

    public int maxLlmCalls() {
        return maxLlmCalls;
    }

    public long maxTotalTokens() {
        return maxTotalTokens;
    }

    /** 已经越过的 Supervisor 轮次数（含触发护栏的那一轮）。 */
    public int turn() {
        return turn.get();
    }

    /** 已经发起的模型调用次数（含非法路由重试）。 */
    public int llmCallCount() {
        return llmCallCount.get();
    }

    /**
     * 运行至今的 token 总数：recorder 上 provider 合计与 estimate 合计<strong>相加</strong>。
     *
     * <p>口径与 {@code AgentOrchestration.totalTokens()} 完全一致，因此护栏判定的数与
     * 结果里报出的数是同一个数。</p>
     */
    public long totalTokens() {
        return recorder.providerPromptTokens() + recorder.providerCompletionTokens()
                + recorder.estimatedTokens();
    }

    /**
     * 写进图状态的 token 计数：<strong>必须是 {@link Integer}</strong>。
     *
     * <p>{@code AgentGraphStateFactory} 的类型契约：框架用 Jackson 克隆状态时会把装箱
     * {@code Long} 写成 {@code ["java.lang.Long", n]} 的类型包装数组，读回来就退化成
     * {@code ArrayList}；{@code Integer} 不受影响。超出 {@code int} 范围时钳到上限，
     * 宁可少报一个不可能达到的数字，也不破坏状态类型契约。</p>
     */
    private static int stateTokenCount(long total) {
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    /** {@link AgentGraphStateKeys#TOTAL_TOKENS} 的状态表示（{@code Integer}，见上）。 */
    public synchronized int stateTotalTokens() {
        return stateTokenCount(totalTokens());
    }

    /**
     * 图状态通道里的两个运行计数（New Minor 1）：{@code llm_call_count} 与 {@code total_tokens}。
     *
     * <p>由 Supervisor 节点、每个专家节点与 finalize 把它们并进自己的状态更新——那些才是
     * <em>真正会被框架合并</em>的返回值。{@link TracedChatModel} 里两个检查点的返回值会被丢弃
     * （它没有可返回的状态通道），所以写入者必须落在节点上，否则这两个键会从状态通道里消失。</p>
     *
     * <p>值是<strong>读</strong>自护栏（唯一真相来源）的投影，不是第二份计数。</p>
     */
    public synchronized Map<String, Object> stateCounters() {
        Map<String, Object> counters = new LinkedHashMap<>();
        counters.put(AgentGraphStateKeys.LLM_CALL_COUNT, llmCallCount.get());
        counters.put(AgentGraphStateKeys.TOTAL_TOKENS, stateTokenCount(totalTokens()));
        return counters;
    }

    /** 已触发的护栏名；未触发时为空串。 */
    public synchronized String tripped() {
        return tripped;
    }

    /** 触发原因（脱敏）；未触发时为空串。 */
    public synchronized String reason() {
        return reason;
    }

    /** 触发时刻的剩余运行预算；没有运行上下文时为 {@code null}。 */
    public synchronized Duration remainingAtTrip() {
        return remainingAtTrip;
    }

    /**
     * §6.2 的 <strong>{@code guardrail_state}</strong> 值：“剩余预算 + 触发原因”。
     *
     * <p>这是 {@code GraphExpertFactory} 渲染专家 {@code {previous_feedback}} 的<em>唯一</em>来源；
     * 本类是全链路唯一的写入者，因此那一行反馈真的会渲染出内容。</p>
     */
    public synchronized String state() {
        if (tripped.isEmpty()) {
            return "";
        }
        StringBuilder state = new StringBuilder();
        Duration remaining = remainingAtTrip != null ? remainingAtTrip
                : (recorder.runContext() == null ? null : recorder.runContext().remaining());
        if (remaining != null) {
            state.append("剩余预算 ").append(Math.max(remaining.toMillis(), 0L)).append("ms；");
        }
        return state.append(reason).toString();
    }

    /**
     * 显式标注的降级交付物：写明是哪一条限制结束了本次运行。
     *
     * <p>这是“非空 + 带原因”的最小文本，绝不冒充正常路径结论，也不使用任何正常路径模板。
     * 它用于<strong>作者还没产出交付物</strong>的出口；作者已经产出时改用
     * {@link #postDeliveryNotice(String)} 作为前缀，原文保留在通知之下。</p>
     *
     * <p>两种形态都逐字带上 §12.2 引用的那句话 {@code 以下为降级输出}，读者不必从上下文
     * 推断这是不是降级。</p>
     */
    public synchronized String delivery() {
        if (tripped.isEmpty()) {
            return "";
        }
        // 用户 2026-09-20：内部配置键不得出现在用户可见文案里 —— 护栏名进中文句子时用可读说法
        //（tripped 本身仍是契约值，前端展示层用同一批字典映射它）。
        return bound(AgentGraphResult.DEGRADE_LABEL + "本次运行因「" + displayName(tripped)
                + "」提前结束：" + reason
                + "；以下为降级输出，未产出完整交付物。");
    }

    /**
     * 作者<strong>已经产出交付物之后</strong>才触发护栏时，加在原文之上的带标注降级通知。
     *
     * <p>设计 §12.2 同时要求两件事：交付物非空、且<em>写明是哪一条限制结束了运行</em>。
     * 因此这里只加一行通知（标注 + 护栏名 + §12.2 的那句原文），<strong>绝不替换</strong>
     * 作者写下的文本，也绝不返回一个没有任何标注的裸模板。调用方把它拼在原文之前，并以换行分隔。</p>
     *
     * <p><b>用户 2026-09-20：内部配置键不得出现在用户可见文案里。</b>入参仍是护栏名
     * （调用方传的是 {@code guardrail.tripped()} 这个契约值），渲染时才换成
     * {@link #displayName(String)} 的中文说法。</p>
     *
     * @param guardrail 触发的护栏名
     */
    public static String postDeliveryNotice(String guardrail) {
        Objects.requireNonNull(guardrail, "guardrail");
        return "本次运行因「" + displayName(guardrail)
                + "」提前结束；以下为降级输出（保留已产出的交付物原文）。";
    }

    /**
     * 没有护栏可归因、但 final author 确实没有产出内容时的最小兜底文本。
     *
     * <p>它对应的运行状态是 {@link com.jiakao.ydt.agent.graph.model.AgentGraphResult#STATUS_INCOMPLETE}：
     * 图正常跑完却什么都没交付，不是“完成”，也不是“被护栏降级”。</p>
     *
     * <p><b>用户 2026-09-20：内部标识符不得出现在用户可见文案里。</b>旧文案是
     * {@code final author <节点名> 在运行预算内没有产出内容}——既带英文短语，又把
     * {@code teaching_plan_author} 这类注册表节点名直出给用户。节点名属于
     * Spec §4.3 划给<em>展示层</em>的标识符（前端 {@code FINAL_AUTHOR_LABELS} 负责翻译），
     * 而它们是自由文本不经过字典，因此这里<strong>不再打印节点名</strong>：
     * 具体是哪个终稿节点由 {@code orchestration.finalAuthor()} 与「图编排摘要」的
     * 「终稿节点」一行给出（前端会渲染成中文）。</p>
     */
    public static String noDeliveryNotice() {
        return AgentGraphResult.DEGRADE_LABEL + "本次运行未产出交付物：终稿节点在运行预算内没有产出内容；"
                + "以下为降级输出。";
    }

    /**
     * 记录“final author 没有产出交付物”，让结果装配能把 {@code incomplete} 与 {@code completed}
     * 区分开。
     *
     * <p>没有它的话，{@code AgentGraphBuilder} 把空白交付物替换成显式降级文本之后，
     * 装配层就再也看不出“作者其实什么都没写”，于是把一次没有交付物的运行报成 {@code completed}。</p>
     */
    public synchronized void noteDeliveryMissing() {
        deliveryMissing = true;
    }

    /** final author 是否在本次运行里始终没有产出交付物。 */
    public synchronized boolean deliveryMissing() {
        return deliveryMissing;
    }

    /**
     * 把一次触发记进轨迹并返回状态更新。
     *
     * @param agentName 触发点所属节点名（Supervisor 或某个专家）
     * @return 含 {@code guardrail_tripped}/{@code guardrail_state}/{@code total_tokens}
     *         与一条 {@code guardrail} 轨迹事件的状态更新
     */
    private synchronized Map<String, Object> trip(String guardrail, String reasonText, String agentName) {
        if (tripped.isEmpty()) {
            tripped = guardrail;
            reason = redact(reasonText);
            remainingAtTrip = recorder.runContext() == null ? null : recorder.runContext().remaining();
            recorder.recordWithUsage(AgentTrajectoryEvent.GUARDRAIL, agentName,
                    recorder.graphModel(), "", "", null, 0L, reason);
        }
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, tripped);
        update.put(AgentGraphStateKeys.GUARDRAIL_STATE, state());
        update.put(AgentGraphStateKeys.TOTAL_TOKENS, stateTokenCount(totalTokens()));
        update.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, List.of(recorder.last(AgentTrajectoryEvent.GUARDRAIL)));
        return update;
    }

    /** 已经触发过护栏之后，任何检查点都返回同一份状态（幂等）。 */
    private Map<String, Object> alreadyTripped() {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, tripped);
        update.put(AgentGraphStateKeys.GUARDRAIL_STATE, state());
        return update;
    }

    /**
     * 触发并抛异常。
     *
     * @throws GuardrailTripException 图必须停住去 finalize，而不是继续调用 provider
     */
    private GuardrailTripException tripAndThrow(String guardrail, String reasonText, String agentName) {
        trip(guardrail, reasonText, agentName);
        return new GuardrailTripException(graphId, guardrail, agentName, reason());
    }

    // ------------------------------------------------------------------
    // check points
    // ------------------------------------------------------------------

    /**
     * <strong>轮次护栏</strong>：{@code turn >= maxRounds}。
     *
     * <p>由 Supervisor 节点在推进轮次<em>之前</em>调用，因此“已经跑满 maxRounds 轮”时
     * 第 {@code maxRounds + 1} 轮根本不会开始，也不会产生任何模型调用。</p>
     *
     * @return 触发时的状态更新（未触发时为空 Map，含 {@code turn} 的推进）
     */
    public synchronized Map<String, Object> checkBeforeRouteStep(String agentName) {
        if (isTripped()) {
            return alreadyTripped();
        }
        if (turn.get() >= maxRounds) {
            return trip(MAX_ROUNDS,
                    // 用户 2026-09-20：内部配置键不得出现在用户可见文案里。旧文案
                    // 「已用满 N 轮（轮次上限 maxRounds=N）」还把同一件事说了两遍。
                    "已用满 " + maxRounds + " 轮，达到轮次上限", agentName);
        }
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.TURN, turn.incrementAndGet());
        return update;
    }

    /**
     * <strong>模型调用护栏</strong>：{@code llmCallCount >= maxLlmCalls}，并在通过时推进计数。
     *
     * <p><b>唯一的模型调用计数点</b>：由 {@link TracedChatModel#call} 在<em>每一次真实调用</em>
     * 之前调用，因此 Supervisor 单次进入内的非法路由重试、以及专家 ReAct 循环内的每一轮模型调用
     * 都被逐个计数——不是“每个节点入口只记一笔”。</p>
     *
     * <p><b>计数口径</b>（M3 修正）：这里数的是<em>通过本检查点、准备发起</em>的每一次模型调用，
     * 计数在联系 provider <em>之前</em>推进。已经达到 {@code maxLlmCalls} 而<strong>被本检查点
     * 拒绝</strong>的那一次不计数（它在推进之前就 trip 了）；但在此之后失败的调用仍然计数：
     * 被 {@code AgentGraphRunContext.reserve(...)} 以"低于最小可用额度"拒绝的那一次、以及
     * provider 抛错的那一次，都已经记进 {@code llmCallCount} 却没有 {@code route}/{@code model}
     * 事件。因此<strong>不能</strong>把 {@code llmCallCount} 当成轨迹里 route/model 事件的条数，
     * 也不能当成"provider 真的被联系过几次"——它是"尝试过几次模型调用"。</p>
     *
     * <p>token 护栏不在这里判（它只能在调用<em>返回之后</em>读）：由
     * {@link #checkAfterModelStep} 负责，见那里的说明。</p>
     *
     * @return 触发时的状态更新（未触发时为空 Map，含推进后的 {@code llm_call_count}
     *         与当前 {@code total_tokens}）
     */
    public synchronized Map<String, Object> checkBeforeModelStep(String agentName) {
        if (isTripped()) {
            return alreadyTripped();
        }
        if (llmCallCount.get() >= maxLlmCalls) {
            return trip(MAX_LLM_CALLS,
                    // 用户 2026-09-20：内部配置键不得出现在用户可见文案里。
                    "模型调用已达上限（上限 " + maxLlmCalls + " 次）", agentName);
        }
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.LLM_CALL_COUNT, llmCallCount.incrementAndGet());
        update.put(AgentGraphStateKeys.TOTAL_TOKENS, stateTokenCount(totalTokens()));
        return update;
    }

    /**
     * <strong>token 护栏</strong>：{@code totalTokens >= maxTotalTokens}。
     *
     * <p>由 {@link TracedChatModel} 在<em>每次调用返回之后</em>检查——这是唯一能读到新 token 的
     * 时刻（token 来自刚写下的 {@code route}/{@code model} 事件）。触发时这次的回复已经拿到、
     * 已经记账，但图会停住、结果归成显式 {@code DEGRADED}，不会再用这份超限的上下文继续跑。</p>
     *
     * <p>返回的状态更新与 {@link #checkBeforeModelStep} 一样含 {@code total_tokens}：
     * 状态通道里的 token 计数因此始终反映“最近一次调用之后”的真实总量，
     * 而护栏判定读的是 recorder（同一口径），从不依赖这个键。</p>
     *
     * @return 触发时的状态更新（未触发时含当前 {@code total_tokens}）
     */
    public synchronized Map<String, Object> checkAfterModelStep(String agentName) {
        if (isTripped()) {
            return alreadyTripped();
        }
        if (tokensExceeded()) {
            return trip(MAX_TOTAL_TOKENS,
                    // 用户 2026-09-20：内部配置键不得出现在用户可见文案里。
                    "token 总量已达上限（上限 " + maxTotalTokens
                            + "，当前 " + totalTokens() + "）", agentName);
        }
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.TOTAL_TOKENS, stateTokenCount(totalTokens()));
        return update;
    }

    /**
     * §13.1 的“降级出口 = 已生成的 delivery + 最小兜底文本”：记录 final author 已经写出的交付物。
     *
     * <p>图在 finalize 之前崩掉时，结果装配必须能把作者<strong>已经产出</strong>的文本保留下来，
     * 而不是把整份交付物丢掉。这里只保存文本，不改写、不解释。</p>
     */
    public synchronized void noteDelivered(String delivery) {
        if (delivery != null && !delivery.isBlank()) {
            this.delivered = delivery;
        }
    }

    /** final author 已经产出的交付物原文；尚未产出时为空串。 */
    public synchronized String delivered() {
        return delivered;
    }

    /** 是否已经产出了交付物（降级出口据此决定“保留原文”还是“只给最小兜底文本”）。 */
    public synchronized boolean deliveryProduced() {
        return !delivered.isEmpty();
    }

    /**
     * <strong>工具护栏</strong>：工具步骤之前复用同一批检查（工具本身不产生 token，
     * 但“轮次/调用/token 已越界”时不允许再执行任何工具）。
     *
     * @return 触发时的状态更新（未触发时为空 Map）
     */
    public synchronized Map<String, Object> checkBeforeToolStep(String agentName) {
        if (isTripped()) {
            return alreadyTripped();
        }
        if (tokensExceeded()) {
            return trip(MAX_TOTAL_TOKENS,
                    // 用户 2026-09-20：内部配置键不得出现在用户可见文案里。
                    "token 总量已达上限（上限 " + maxTotalTokens
                            + "，当前 " + totalTokens() + "）", agentName);
        }
        return Map.of();
    }

    /** {@code totalTokens >= maxTotalTokens}。 */
    private boolean tokensExceeded() {
        return totalTokens() >= maxTotalTokens;
    }

    /**
     * 触发 {@link DeadlineExceededException} 时由上层登记同形状的降级出口。
     *
     * @param agentName 触发点所属节点名
     * @param remaining 触发时的剩余预算；{@code null} 时按 0 处理
     */
    public synchronized Map<String, Object> tripOnDeadline(String agentName, Duration remaining) {
        remainingAtTrip = remaining;
        return trip(MAX_DEADLINE, "运行预算不足，无法再发起一次模型调用（剩余 "
                + Math.max(remaining == null ? 0L : remaining.toMillis(), 0L) + "ms，最小可用额度 "
                + AgentGraphRunContext.MINIMUM_VIABLE_TIMEOUT.toMillis() + "ms）", agentName);
    }

    /** 已经触发过护栏：后续任何检查点都不再放行，也不会记第二条事件。 */
    private boolean isTripped() {
        return !tripped.isEmpty();
    }

    /** 一次运行内护栏的四项计数与触发状态的只读快照。 */
    public synchronized Snapshot snapshot() {
        return new Snapshot(turn.get(), llmCallCount.get(), totalTokens(), tripped, reason);
    }

    /** 只读快照；诊断与测试用。 */
    public record Snapshot(int turn, int llmCallCount, long totalTokens, String tripped, String reason) {
    }

    /**
     * 给每个工具回调套上“工具步骤之前先过护栏”的包装（§12.1 的检查点之一）。
     *
     * <p>工具本身不产生 token，但轮次/调用/token 已经越界时不允许再执行任何工具——
     * 否则一次越界运行仍会读到业务数据。触发时工具回调抛
     * {@link GuardrailTripException}，由专家节点转成“停住图、去 finalize”的状态更新。</p>
     *
     * <p>包装<em>绝不改写入参或结果</em>：它只做前置检查后原样委托，因此 Task 6 四道门的
     * 授权语义、参数校验与脱敏轨迹全部保持不变。</p>
     */
    public List<ToolCallback> guardedTools(String expertName, List<ToolCallback> tools) {
        Objects.requireNonNull(expertName, "expertName");
        if (tools == null || tools.isEmpty()) {
            return List.of();
        }
        return tools.stream().map(tool -> (ToolCallback) new GuardedToolCallback(expertName, tool)).toList();
    }

    /** 前置护栏检查后原样委托给真实回调；参数与返回值都不经本类改动。 */
    private final class GuardedToolCallback implements ToolCallback {

        private final String expertName;
        private final ToolCallback delegate;

        private GuardedToolCallback(String expertName, ToolCallback delegate) {
            this.expertName = expertName;
            this.delegate = Objects.requireNonNull(delegate, "delegate");
        }

        @Override
        public org.springframework.ai.tool.definition.ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public org.springframework.ai.tool.metadata.ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            checkToolStep();
            return delegate.call(toolInput);
        }

        @Override
        public String call(String toolInput, org.springframework.ai.chat.model.ToolContext toolContext) {
            checkToolStep();
            return delegate.call(toolInput, toolContext);
        }

        private void checkToolStep() {
            checkBeforeToolStep(expertName);
            if (isTripped()) {
                // 触发已经在护栏里记好账（唯一一条 guardrail 事件），这里只负责让工具步骤停住。
                throw tripAndThrow(tripped, reason, expertName);
            }
            int rounds = expertToolRounds
                    .computeIfAbsent(expertName, k -> new AtomicInteger())
                    .incrementAndGet();
            if (rounds > maxExpertToolRounds) {
                recorder.recordExpertRoundLimit(expertName, rounds, maxExpertToolRounds);
                throw new ExpertRoundLimitException(expertName, rounds, maxExpertToolRounds);
            }
        }
    }

    /** 单专家 ReAct 工具轮次超限异常：仅终止该专家，整图可继续其他专家或进入 finalize。 */
    public static final class ExpertRoundLimitException extends RuntimeException {
        private final String expertName;
        private final int rounds;
        private final int maxRounds;

        public ExpertRoundLimitException(String expertName, int rounds, int maxRounds) {
            super("专家 " + expertName + " 工具调用轮次超过上限 " + maxRounds + "（第 " + rounds + " 次）");
            this.expertName = expertName;
            this.rounds = rounds;
            this.maxRounds = maxRounds;
        }

        public String expertName() {
            return expertName;
        }

        public int rounds() {
            return rounds;
        }

        public int maxRounds() {
            return maxRounds;
        }
    }

    /** 触发原因：先脱敏再截断，绝不把原文写进轨迹或结果。 */
    private static String redact(String text) {
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(text)
                .replaceAll("\\s+", " ")
                .trim());
    }

    private static String bound(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int codePoints = text.codePointCount(0, text.length());
        if (codePoints <= DELIVERY_MAX_CHARS) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, DELIVERY_MAX_CHARS));
    }
}
