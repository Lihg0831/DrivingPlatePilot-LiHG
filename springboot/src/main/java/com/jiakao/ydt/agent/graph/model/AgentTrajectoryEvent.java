package com.jiakao.ydt.agent.graph.model;

import java.util.List;
import java.util.Set;

/**
 * 一条脱敏轨迹事件（设计 §11.2 的事件合同）。
 *
 * <p>字段与 §11.2 的 JSON 逐项对应：{@code seq}/{@code event}/{@code graphId}/{@code role}/
 * {@code agent}/{@code model}/{@code turn}/{@code llmCallIndex}/{@code systemPromptHash}/
 * {@code decision}/字符数与 SHA-256/token/{@code usageSource}/{@code outputKey}/{@code durationMs}/
 * {@code summary}/{@code toolCalls}。</p>
 *
 * <p><b>只保存脱敏结果</b>：hash 一律基于
 * {@code RoleAgentSensitiveDataPolicy.redactModelText} 之后的文本计算（先脱敏再 hash，绝不反过来），
 * {@code summary} 是脱敏后最多 {@value #SUMMARY_MAX_CHARS} 字的截断片段。因此事件里永远没有
 * 完整 prompt、完整模型输出、JWT、SQL、密码或完整手机号。</p>
 *
 * <p><b>{@code llmCallIndex} 为什么在每条事件上</b>：§11.2 要求每个事件都带它，
 * 于是 route/model/tool/guardrail/finalize 可以按同一条调用序号对齐；它由 recorder 单调递增，
 * Task 9 的非法路由重试计数与 Task 13 的重放日志都依赖它连续可读。</p>
 *
 * <p><b>{@code usageSource} 的明确偏离（Controller ruling P33-3）</b>：§11.2 字面要求“每个事件必须包含
 * {@code usageSource}”，但只有真正调用模型的 {@code route}/{@code model} 事件才可能有 token 来源；
 * {@code tool}/{@code guardrail} 事件不调用模型，凭空填一个来源就是往运行记录里写假话。
 * 因此本字段的<strong>强制不变式</strong>是：<em>非空即恰为 {@code provider} 或 {@code estimate}</em>
 * （紧凑构造器强制），没有 token 语义的事件写空串表示“本次没有 provider usage 可报”。
 * 这是对字面合同的有意、文档化的偏离，理由是“宁可为空，不可造假”。</p>
 *
 * <p><b>序列化注意</b>：本记录不在框架 {@code DefaultTyping.NON_FINAL} 的类型信息覆盖范围内，
 * 状态通道 {@code trajectory_events} 克隆回来的元素会退化成 Map，因此
 * {@code AgentTrajectoryRecorder} 才是结果装配与落库的类型权威。</p>
 *
 * @param seq               recorder 全局单调序号（从 0 开始，无缺口）
 * @param event             事件类型，见 {@link #ROUTE}/{@link #MODEL}/{@link #TOOL}/
 *                          {@link #GUARDRAIL}/{@link #FINALIZE}
 * @param runId             本次运行的行 ID（{@code biz_ai_agent_run.id}）；未绑定运行时为 0。
 *                          §11.2 把 {@code runId} 列在每个事件上，Task 12 遗留到 Task 13：
 *                          一旦事件离开运行行（JSONL sink、批量导出行）就会丢掉行上下文，
 *                          因此由 recorder 在产生点写入（见 {@code AgentTrajectoryRecorder#useRunId}）
 * @param graphId           图 ID
 * @param role              角色码
 * @param agent             产生事件的节点名
 * @param model             唯一图模型名（{@code qwen-plus}）；无模型调用的事件可为 {@code null}
 * @param turn              当前 Supervisor 轮次（入图前事件为 0）
 * @param llmCallIndex      本次运行内的模型调用序号（从 0 开始）；route/model/tool/finalize 共用一个序号空间
 * @param systemPromptHash  脱敏后 system prompt 的 SHA-256；无 system prompt 的事件为空串
 * @param decision          路由决策或护栏原因；无决策时为空串
 * @param inputChars        脱敏后输入字符数
 * @param inputHash         脱敏后输入的 SHA-256（64 位小写十六进制）
 * @param outputChars       脱敏后输出字符数
 * @param outputHash        脱敏后输出的 SHA-256（64 位小写十六进制）
 * @param promptTokens      prompt token 数；无值时 0
 * @param completionTokens  completion token 数；无值时 0
 * @param totalTokens       两个 token 数之和
 * @param usageSource       {@link #USAGE_PROVIDER} 或 {@link #USAGE_ESTIMATE}；不调用模型的事件
 *                          （{@code tool}/{@code guardrail}）为空串——见类注释里的 P33-3 偏离说明
 * @param outputKey         事件对应的专家 output key；路由等无 output key 的事件为空串
 * @param durationMs        耗时毫秒
 * @param summary           脱敏后最多 200 字的摘要（有决策时以决策开头）
 * @param toolCalls         结构化工具调用摘要；没有工具调用时是空列表，绝不是 {@code null}
 * @param degraded          本事件是否属于一次显式降级出口（§11.2 的 {@code degraded} 字段）。
 *                          Task 10 起交付物事实约束/兼容格式化失败补写的 {@code finalize} 事件为
 *                          {@code true}；其余事件为 {@code false}——"运行是否降级"另由
 *                          {@code AgentOrchestration.degraded} 表达，两者语义不同，绝不互相顶替。
 */
public record AgentTrajectoryEvent(
        int seq,
        String event,
        long runId,
        String graphId,
        String role,
        String agent,
        String model,
        int turn,
        int llmCallIndex,
        String systemPromptHash,
        String decision,
        int inputChars,
        String inputHash,
        int outputChars,
        String outputHash,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        String usageSource,
        String outputKey,
        long durationMs,
        String summary,
        List<ToolCall> toolCalls,
        boolean degraded,
        String spanType,
        String spanId,
        String parentSpanId,
        Long startedAtMs,
        String status,
        String errorCategory,
        Integer cachedTokens) {

    /** Supervisor 路由决策事件。 */
    public static final String ROUTE = "route";

    /** 专家/final author 的模型调用事件。 */
    public static final String MODEL = "model";

    /** 工具调用事件。 */
    public static final String TOOL = "tool";

    /** 护栏触发事件（Task 9 使用）。 */
    public static final String GUARDRAIL = "guardrail";

    /** finalize 事件。 */
    public static final String FINALIZE = "finalize";

    /** 分段生命周期 Span 事件（SPEC-03 T3-2）。 */
    public static final String SPAN = "span";

    public static final String SPAN_QUEUE = "QUEUE";
    public static final String SPAN_ROUTE = "ROUTE";
    public static final String SPAN_EXPERT = "EXPERT";
    public static final String SPAN_TOOL = "TOOL";
    public static final String SPAN_FINAL_AUTHOR = "FINAL_AUTHOR";
    public static final String SPAN_FORMAT = "FORMAT";
    public static final String SPAN_VERIFY = "VERIFY";
    public static final String SPAN_PERSIST = "PERSIST";

    public static final Set<String> SPAN_TYPES = Set.of(
            SPAN_QUEUE, SPAN_ROUTE, SPAN_EXPERT, SPAN_TOOL,
            SPAN_FINAL_AUTHOR, SPAN_FORMAT, SPAN_VERIFY, SPAN_PERSIST);

    public static final String SPAN_STARTED = "STARTED";
    public static final String SPAN_SUCCEEDED = "SUCCEEDED";
    public static final String SPAN_FAILED = "FAILED";
    public static final String SPAN_SKIPPED = "SKIPPED";

    public static final Set<String> SPAN_STATUSES = Set.of(
            SPAN_STARTED, SPAN_SUCCEEDED, SPAN_FAILED, SPAN_SKIPPED);

    /** 摘要保留的最大字符数。 */
    public static final int SUMMARY_MAX_CHARS = 200;

    /** token 来自 {@code ChatResponse} 的 provider usage。 */
    public static final String USAGE_PROVIDER = "provider";

    /** token 由框架 {@code TokenCounter} 估算。 */
    public static final String USAGE_ESTIMATE = "estimate";

    public AgentTrajectoryEvent {
        // 先归一化新增 String 字段（历史 24 字段 JSON 反序列化会传入 null），再执行闭集校验。
        spanType = spanType == null ? "" : spanType;
        spanId = spanId == null ? "" : spanId;
        parentSpanId = parentSpanId == null ? "" : parentSpanId;
        status = status == null ? "" : status;
        errorCategory = errorCategory == null ? "" : errorCategory;

        if (seq < 0) {
            throw new IllegalArgumentException("seq 不能为负: " + seq);
        }
        if (event == null || event.isBlank()) {
            throw new IllegalArgumentException("轨迹事件类型不能为空");
        }
        if (llmCallIndex < 0) {
            throw new IllegalArgumentException("llmCallIndex 不能为负: " + llmCallIndex);
        }
        if (turn < 0) {
            throw new IllegalArgumentException("turn 不能为负: " + turn);
        }
        if (runId < 0) {
            throw new IllegalArgumentException("runId 不能为负: " + runId);
        }
        // 不变式：usageSource 非空时只能是 provider 或 estimate，绝不允许第三种来源
        // （也不允许把估算值偷偷标成 provider）。
        if (usageSource != null && !usageSource.isEmpty()
                && !USAGE_PROVIDER.equals(usageSource) && !USAGE_ESTIMATE.equals(usageSource)) {
            throw new IllegalArgumentException("usageSource 只能是 provider/estimate: " + usageSource);
        }
        if (!spanType.isEmpty() && !SPAN_TYPES.contains(spanType)) {
            throw new IllegalArgumentException("spanType 非法: " + spanType);
        }
        if (!status.isEmpty() && !SPAN_STATUSES.contains(status)) {
            throw new IllegalArgumentException("status 非法: " + status);
        }
        if (startedAtMs != null && startedAtMs < 0L) {
            throw new IllegalArgumentException("startedAtMs 不能为负: " + startedAtMs);
        }
        if (cachedTokens != null && cachedTokens < 0) {
            throw new IllegalArgumentException("cachedTokens 不能为负: " + cachedTokens);
        }
        decision = decision == null ? "" : decision;
        outputKey = outputKey == null ? "" : outputKey;
        systemPromptHash = systemPromptHash == null ? "" : systemPromptHash;
        summary = summary == null ? "" : summary;
        toolCalls = List.copyOf(toolCalls == null ? List.of() : toolCalls);
    }

    /**
     * Compatibility constructor for the 24-component pre-span signature.
     */
    public AgentTrajectoryEvent(
            int seq,
            String event,
            long runId,
            String graphId,
            String role,
            String agent,
            String model,
            int turn,
            int llmCallIndex,
            String systemPromptHash,
            String decision,
            int inputChars,
            String inputHash,
            int outputChars,
            String outputHash,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            String usageSource,
            String outputKey,
            long durationMs,
            String summary,
            List<ToolCall> toolCalls,
            boolean degraded) {
        this(seq, event, runId, graphId, role, agent, model, turn, llmCallIndex, systemPromptHash,
                decision, inputChars, inputHash, outputChars, outputHash, promptTokens,
                completionTokens, totalTokens, usageSource, outputKey, durationMs, summary, toolCalls,
                degraded, "", "", "", null, "", "", null);
    }

    /**
     * Compatibility constructor for the pre-{@code runId} 23-component signature: {@code runId} is
     * an additive field (design §11.2 lists it on every event, Task 12 deferred it to Task 13), and
     * every caller written against the previous shape keeps compiling. A recorder that never binds
     * a run (embedded/unit use) writes {@code 0}, which is the documented "unknown run" value — it
     * is never confused with a real run id, because {@code biz_ai_agent_run.id} starts at 1.
     */
    public AgentTrajectoryEvent(
            int seq,
            String event,
            String graphId,
            String role,
            String agent,
            String model,
            int turn,
            int llmCallIndex,
            String systemPromptHash,
            String decision,
            int inputChars,
            String inputHash,
            int outputChars,
            String outputHash,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            String usageSource,
            String outputKey,
            long durationMs,
            String summary,
            List<ToolCall> toolCalls,
            boolean degraded) {
        this(seq, event, 0L, graphId, role, agent, model, turn, llmCallIndex, systemPromptHash,
                decision, inputChars, inputHash, outputChars, outputHash, promptTokens,
                completionTokens, totalTokens, usageSource, outputKey, durationMs, summary, toolCalls,
                degraded);
    }

    /**
     * Compatibility constructor for the pre-degraded 22-component signature: the {@code degraded}
     * flag is an addition (design §11.2 lists it on every event), and every caller written against
     * the previous shape keeps compiling and behaving exactly as before (defaults to {@code false}).
     */
    public AgentTrajectoryEvent(
            int seq,
            String event,
            String graphId,
            String role,
            String agent,
            String model,
            int turn,
            int llmCallIndex,
            String systemPromptHash,
            String decision,
            int inputChars,
            String inputHash,
            int outputChars,
            String outputHash,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            String usageSource,
            String outputKey,
            long durationMs,
            String summary,
            List<ToolCall> toolCalls) {
        this(seq, event, 0L, graphId, role, agent, model, turn, llmCallIndex, systemPromptHash,
                decision, inputChars, inputHash, outputChars, outputHash, promptTokens,
                completionTokens, totalTokens, usageSource, outputKey, durationMs, summary, toolCalls,
                false);
    }

    /**
     * 一条工具调用的结构化摘要：只记工具名、参数 hash、是否成功与结果字符数。
     * 工具参数原文绝不落进事件（§11.2）。
     */
    public record ToolCall(String name, String argsHash, boolean ok, int resultChars) {

        public ToolCall {
            name = name == null ? "" : name;
            argsHash = argsHash == null ? "" : argsHash;
            if (resultChars < 0) {
                throw new IllegalArgumentException("resultChars 不能为负: " + resultChars);
            }
        }
    }

    /** 有 token 语义的事件才带 {@code usageSource}，其余事件为空串。 */
    public boolean hasUsage() {
        return !usageSource.isEmpty();
    }

    /** 没有 token 语义的事件（例如工具事件）以空串表示来源。 */
    public static String noUsageSource() {
        return "";
    }
}
