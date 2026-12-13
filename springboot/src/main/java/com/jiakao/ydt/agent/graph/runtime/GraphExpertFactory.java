package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.graph.serializer.AgentInstructionMessage;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从角色卡构建专家节点（设计 §6.1 / §6.2 / §6.4）。
 *
 * <p>每个专家都是一个 RC2 {@link ReactAgent}：唯一 {@link TracedChatModel} 的 scoped 视图作为模型、
 * 角色卡 system prompt 作为 system message、角色卡 output_key 作为子图输出键，
 * {@code includeContents=true} + {@code returnReasoningContents=false} 与设计 §6.2 一致。
 * 声明了工具的专家把 Task 6 四道门产出的 {@link ToolCallback} 列表交给
 * {@code ReactAgent.builder().tools(...)}，于是模型可以在 {@code AgentLlmNode} 与
 * {@code AgentToolNode} 之间循环；final author 的工具列表为空。</p>
 *
 * <p><b>为什么仍然显式调用 {@code ReactAgent.call(messages)} 而不是注册成子图节点</b>：框架的
 * {@code AgentToSubCompiledGraphNodeAdapter} 在回灌时会合并子图的<em>整份</em>最终状态，而父图是按
 * APPEND 合并 {@code decisions}/{@code trajectory_events} 的——子图继承的那份副本会被再追加一次，
 * 通道内容成倍重复。显式调用只把 {@code ReactAgent} 的 output key（模型最后一条 assistant 消息）
 * 写回父图，正好满足“子图回父级时仅保留最后必要消息，内部思考不回灌”。</p>
 *
 * <p><b>上下文预算的真实读取点</b>（设计 §6.2「上下文预算的实现落点」）：专家节点构造用户消息
 * <em>之前</em>调用 {@link #expertConversation(AgentGraphDefinition, AgentGraphDefinition.Expert,
 * OverAllState, int, int, String)}：按 {@code ai.agent.graph.message-window} 截取最近 N 条 messages，
 * 把全部专家 output key 拼成一个 String 注入 {@code {known_outputs}}，再按
 * {@code ai.agent.graph.max-prompt-tokens} 估算并<strong>从最旧的 messages 开始丢弃</strong>；
 * 专家 output key 在任何情况下都不丢。</p>
 */
public final class GraphExpertFactory {

    /**
     * 注入模板：只引用 {@code input}/{@code turn}/{@code known_outputs} 与上一轮反馈。
     *
     * <p>刻意<strong>不</strong>引用 {@code {messages}}：框架的
     * {@code AgentLlmNode.renderTemplatedUserMessage()} 会跳过 {@code messages} 键，该占位符只会
     * 静默渲染为空。消息历史由编排层按窗口裁剪后直接作为父级 messages 透传（{@code includeContents=true}）。</p>
     */
    public static final String DEFAULT_INSTRUCTION = """
            当前任务：{input}
            当前轮次：{turn}
            已知专家输出（每个 output key 一行，chars 为原始字符数）：
            {known_outputs}
            {previous_feedback}
            请只依据你自己的角色卡职责与上述已知事实作答；不得编造未出现过的数字、姓名或状态。""";

    /**
     * {@code previous_feedback} 的读取键：{@link AgentGraphStateKeys#GUARDRAIL_STATE}。
     *
     * <p>设计 §6.2 的两行分工是：{@code guardrail_tripped} 只记“已触发的护栏<em>名称</em>”，
     * {@code guardrail_state} 记“剩余预算与<strong>触发原因</strong>”。专家要的是能据以改写的
     * 原因文本，而不是一个护栏名，所以这里读 {@code guardrail_state}。</p>
     *
     * <p><b>写入者</b>：{@link AgentGraphGuardrail} 的护栏触发点（每次 route/model 步骤之前）
     * 以及 {@link AgentGraphBuilder} 的 finalize 收尾；没有触发时该键保持
     * {@code AgentGraphStateFactory.initialState} 写入的空串。</p>
     *
     * <h3>Minor 2 的诚实结论：这一行目前<strong>渲染不到</strong>触发原因</h3>
     * <p>{@code previous_feedback} 只在 {@link #expertConversation} 构造专家消息时渲染一次，
     * 而护栏触发的那一刻图就停住（专家动作要么带着护栏状态返回、要么抛
     * {@code GuardrailTripException} 让运行中止），因此不存在“护栏触发之后、同一个专家再被
     * 调用一次以读取反馈”的时序。换句话说：写入者已经就位（Task 9 补齐了
     * {@code guardrail_state}），但<strong>读者在护栏路径上没有机会运行</strong>。</p>
     *
     * <p>这条读路径因此被保留但不谎称有效：真正需要“用护栏原因改写下一轮输出”的语义，
     * 需要一次显式的 last-chance / 重入设计（例如允许图在护栏触发后再给同一专家一轮），
     * 那属于 <b>Task 10/11</b>（与 P34 把 §13.1 的组合规则带到 Task 10 同批）。本任务只保证：
     * 该键<em>有</em>真实写入者、值含“剩余预算 + 原因”，一旦将来有重入路径就能直接渲染出来。</p>
     */
    private static final String FEEDBACK_KEY = AgentGraphStateKeys.GUARDRAIL_STATE;

    /** 每个 output key 摘要保留的脱敏字符数。 */
    private static final int SUMMARY_CHARS = 200;

    /** cause 链遍历的深度上限：防止坏掉的异常链把归一化拖进死循环。 */
    private static final int CAUSE_CHAIN_LIMIT = 16;

    /** 全图唯一的 token 估算器：框架自带的近似计数器（默认 4 字符/token）。 */
    private static final TokenCounter TOKEN_COUNTER = TokenCounter.approximateMsgCounter();

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(input|turn|known_outputs|previous_feedback)\\}");

    private final TracedChatModel chatModel;

    public GraphExpertFactory(TracedChatModel chatModel) {
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel");
    }

    /**
     * 图链路唯一的 token 估算器；测试直接读它来锁定“预算用的是框架口径”而不是自造公式。
     */
    public static TokenCounter tokenCounter() {
        return TOKEN_COUNTER;
    }

    /**
     * 窗口与预算的<strong>唯一合法性契约</strong>：两者都必须为正数。
     *
     * <p>{@code AgentGraphBuilder.withContextBudget}（建图期 fail-fast）与本类的
     * {@link #expertConversation} 都调用它，因此“非正数窗口到底表示不注入历史还是被拒绝”不会出现两套说法：
     * 配置写 0/负数会让建图直接失败，而不是静默丢掉全部上下文。</p>
     */
    public static void validateBudget(int messageWindow, int maxPromptTokens) {
        if (messageWindow <= 0) {
            throw new IllegalArgumentException("message-window 必须为正数，实际为 " + messageWindow);
        }
        if (maxPromptTokens <= 0) {
            throw new IllegalArgumentException("max-prompt-tokens 必须为正数，实际为 " + maxPromptTokens);
        }
    }

    /** 默认注入模板（唯一来源；expert 未声明 instruction 时使用）。 */
    public static String defaultInstruction() {
        return DEFAULT_INSTRUCTION;
    }

    /**
     * final author 的注入模板：与 {@link #DEFAULT_INSTRUCTION} 逐字相同，<strong>只去掉轮次那一行</strong>。
     *
     * <p>为什么要单独一套（2026-09-18 线上 runs 169/185/186）：作者会把注入模板里的
     * {@code 当前轮次：7} 照抄进交付物——实测产出过 {@code # 平台治理报告（PLATFORM_PULSE 第7轮）}
     * 与「对应当前轮次15下可观察到的单次练习题数」。轮次是编排层的执行计数，不是任何服务端事实，
     * 因此它一旦进入交付物，事实门禁必然以「数字 N 不在服务端事实中」拒掉整份内容正确的报告。</p>
     *
     * <p>去掉它不损失任何信息：轮次只描述"图跑到第几步"，对"这份报告该写什么"没有信息量。
     * 专家卡片仍然保留轮次——它们不产出用户可见的交付物。</p>
     */
    public static String authorInstruction() {
        return AUTHOR_INSTRUCTION;
    }

    /** 与 {@link #DEFAULT_INSTRUCTION} 同源：构建期从默认模板里摘掉 {@code 当前轮次：{turn}} 一行。 */
    private static final String AUTHOR_INSTRUCTION =
            DEFAULT_INSTRUCTION.replace("当前轮次：{turn}\n", "");

    /**
     * @param graph    当前图定义（提供 graphId/roleCode 供轨迹归属）
     * @param expert   角色卡
     * @param recorder 本次运行的轨迹收集器
     * @param guardrail 本次运行的护栏执行器（§12.1）；每个专家在模型轮次与每个工具之前检查它
     * @param tools    本卡片已授权的工具回调（Task 6 四道门的产物）；final author 传空列表
     * @param messageWindow    最近 N 条 messages；必须为正数
     * @param maxPromptTokens  注入内容的估算预算；必须为正数
     */
    public ExpertNode create(AgentGraphDefinition graph,
                             AgentGraphDefinition.Expert expert,
                             AgentTrajectoryRecorder recorder,
                             AgentGraphGuardrail guardrail,
                             List<ToolCallback> tools,
                             int messageWindow,
                             int maxPromptTokens) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(expert, "expert");
        Objects.requireNonNull(recorder, "recorder");
        Objects.requireNonNull(guardrail, "guardrail");
        validateBudget(messageWindow, maxPromptTokens);
        List<ToolCallback> cardTools = tools == null ? List.of() : List.copyOf(tools);
        if (expert.finalAuthor() && !cardTools.isEmpty()) {
            // final author 按设计无工具；声明了工具就不许静默降级成“有工具的最终作者”。
            throw new IllegalStateException("final author " + expert.name() + " 不得携带工具回调");
        }
        List<ToolCallback> guardedTools = guardrail.guardedTools(expert.name(), cardTools);

        AgentModelCallScope scope = new AgentModelCallScope(graph.graphId(), graph.roleCode(),
                expert.name(), AgentTrajectoryEvent.MODEL, recorder, guardrail);
        ReactAgent agent = ReactAgent.builder()
                .name(expert.name())
                .description(expert.description())
                .model(chatModel.scoped(scope))
                .systemPrompt(expert.systemPrompt())
                // SAA 1.1.2 的 InstructionAgentHook 会把 ReactAgent.instruction() 再次包装成未渲染的
                // AgentInstructionMessage 并触发 StTemplateRenderer 严格校验，而子图状态不含父图变量；
                // 本工厂已在 expertConversation() 中完成定点渲染并传入 AgentInstructionMessage，
                // 因此不再向 ReactAgent.builder() 重复传入模板字符串。
                .tools(propagatingToolCallbacks(guardedTools))
                // SAA 1.1.2 的 AgentToolNode.executeSyncTool 会吞掉非 ToolExecutionException 异常
                // 并用 DefaultToolExecutionExceptionProcessor(alwaysThrow=false) 把工具异常转成文本回喂 LLM；
                // 显式包装为 ToolExecutionException 且 alwaysThrow=true，确保门 4 SecurityException、
                // 缺失服务端科目的失败、护栏与轮次上限都能像 RC2 一样真实冒泡到 expertAction。
                .toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(true))
                // 框架会把 provider 异常吞成 "Exception: …" 文本；这个拦截器把它重新变成异常，
                // 否则失败会以成功的形式写进 output key（含 final author 的最终交付物）。
                .interceptors(List.of(new ProviderFailureInterceptor(expert.name())))
                .outputKey(expert.outputKey())
                .includeContents(true)
                .returnReasoningContents(false)
                .build();

        return new ExpertNode(expert.name(), expert.outputKey(), expert.finalAuthor(),
                expertAction(graph, expert, agent, recorder, guardrail, messageWindow, maxPromptTokens));
    }

    private static AgentGraphGuardrail.ExpertRoundLimitException findExpertRoundLimit(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof AgentGraphGuardrail.ExpertRoundLimitException limitEx) {
                return limitEx;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private AsyncNodeAction expertAction(AgentGraphDefinition graph,
                                         AgentGraphDefinition.Expert expert,
                                         ReactAgent agent,
                                         AgentTrajectoryRecorder recorder,
                                         AgentGraphGuardrail guardrail,
                                         int messageWindow,
                                         int maxPromptTokens) {
        return state -> {
            int trajectoryCursor = recorder.size();
            // 这一次专家调用的模型事件带本卡片的 output key（§11.2 的 outputKey 字段）。
            recorder.useOutputKey(expert.outputKey());

            // 护栏不再在节点入口检查：强制点与计数点在 TracedChatModel（唯一模型入口），
            // 因此专家 ReAct 循环里的每一轮模型调用都被逐个计数（Important 6）。
            // 触发时 agent.call() 会抛 GuardrailTripException，由下面的 expertFailure 原样抛给
            // 图的框架层，再被 AgentGraphRegistry 归成显式 DEGRADED。
            ExpertConversation conversation = expertConversation(graph, expert, state,
                    messageWindow, maxPromptTokens,
                    expert.finalAuthor() ? authorInstruction() : defaultInstruction());

            String spanType = expert.finalAuthor()
                    ? AgentTrajectoryEvent.SPAN_FINAL_AUTHOR
                    : AgentTrajectoryEvent.SPAN_EXPERT;
            AgentTrajectoryRecorder.SpanHandle spanHandle = recorder.beginSpan(
                    spanType, expert.name(), "", "执行节点 " + expert.name());
            String spanStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
            String spanErrorCategory = "";
            String spanSummary = "节点完成 " + expert.name();

            AssistantMessage output;
            try {
                output = agent.call(conversation.messages());
            }
            catch (GraphRunnerException ex) {
                AgentGraphGuardrail.ExpertRoundLimitException limitEx = findExpertRoundLimit(ex);
                if (limitEx != null) {
                    spanSummary = "专家工具轮次达上限收敛";
                    output = new AssistantMessage("专家分析已达到工具调用轮次上限，已基于已有事实收敛返回。");
                } else {
                    RuntimeException normalized = expertFailure(expert, ex, guardrail);
                    spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                    spanErrorCategory = DegradedReasonCodeMapper.classifySpanError(normalized);
                    spanSummary = "节点失败 " + expert.name();
                    throw normalized;
                }
            }
            catch (RuntimeException ex) {
                AgentGraphGuardrail.ExpertRoundLimitException limitEx = findExpertRoundLimit(ex);
                if (limitEx != null) {
                    spanSummary = "专家工具轮次达上限收敛";
                    output = new AssistantMessage("专家分析已达到工具调用轮次上限，已基于已有事实收敛返回。");
                } else {
                    RuntimeException normalized = expertFailure(expert, ex, guardrail);
                    spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                    spanErrorCategory = DegradedReasonCodeMapper.classifySpanError(normalized);
                    spanSummary = "节点失败 " + expert.name();
                    throw normalized;
                }
            }
            finally {
                recorder.endSpan(spanHandle, spanStatus, spanErrorCategory, spanSummary);
            }

            Map<String, Object> update = new LinkedHashMap<>();
            // New Minor 1：专家节点同样把运行计数写回状态通道（值读自护栏）。
            update.putAll(guardrail.stateCounters());
            String text = output == null || output.getText() == null ? "" : output.getText();
            update.put(expert.outputKey(), text);
            update.put(AgentGraphStateKeys.KNOWN_OUTPUTS, conversation.knownOutputs());
            if (output != null) {
                // 只回灌最后一条必要消息（模型最终答复），中间推理与工具报文不回灌父级 messages。
                update.put(AgentGraphStateKeys.MESSAGES, output);
            }
            if (expert.finalAuthor()) {
                // 交付物一旦产出即上锁：同一份状态更新里同时写 locked 与 key，
                // 路由闭集随后必须移除该 final author（§6.4 的原子锁）。
                update.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, true);
                update.put(AgentGraphStateKeys.FINAL_AUTHOR_KEY, expert.outputKey());
                // §13.1：图在 finalize 之前崩掉时，降级出口必须由“已经生成的 delivery + 最小兜底文本”
                // 组成，因此这里把作者产出的原文交给护栏保存（绝不改写它）。
                //
                // 只在真的有产出时记：空回复不是交付物，记进去会把 deliveryMissing 清掉，
                // 让一次"作者空白"的运行被误报成 completed（2026-09-18 线上 run 89）。
                if (!text.isBlank()) {
                    guardrail.noteDelivered(text);
                }
            }
            update.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, recorder.eventsFrom(trajectoryCursor));
            return CompletableFuture.completedFuture(update);
        };
    }

    /**
     * 专家调用失败的归一化：护栏触发必须<strong>原样以 {@link GuardrailTripException}
     * 冒泡</strong>（它已经在护栏里记过账，绝不能再包一层），provider 真实失败必须以
     * {@link AgentProviderFailureException} 冒出（Task 9 的降级路径按类型归类），
     * 其他失败包一层带专家名的上下文。
     *
     * <p><b>预算被拒也要转成护栏出口（2026-09-18，线上 run 99）</b>：专家 ReAct 循环里的某一次调用
     * 被 {@code AgentGraphRunContext.reserve} 以"低于最小可用额度"拒绝时抛的是
     * {@link DeadlineExceededException}。若让它原样冒泡，{@code AgentGraphRegistry} 会走
     * {@code degradeAfterAbort}——整张图就地结束，<strong>finalize 与作者都不再运行</strong>，
     * 交付物只剩兜底文案。这里把它登记成同形状的 {@code maxDeadline} 出口，于是专家节点像其它护栏
     * 触发一样"停住图、去 finalize"，作者仍有机会用它的专属预留产出交付物。</p>
     *
     * <p>包装层不隐藏原因：{@code cause} 链完整保留，因此测试与排障仍能看到底层异常。</p>
     */
    private static RuntimeException expertFailure(AgentGraphDefinition.Expert expert, Throwable failure,
                                                  AgentGraphGuardrail guardrail) {
        GuardrailTripException guardrailTrip = guardrailTripIn(failure);
        if (guardrailTrip != null) {
            return guardrailTrip;
        }
        DeadlineExceededException refused = deadlineRefusalIn(failure);
        if (refused != null && guardrail != null) {
            // 与 TracedSupervisorEdgeAction 的处理同源：登记护栏后按护栏出口冒泡，
            // 让结果归类走 maxDeadline，而图能走到 finalize。
            guardrail.tripOnDeadline(expert.name(), refused.remaining());
            return new GuardrailTripException(refused.graphId(), AgentGraphGuardrail.MAX_DEADLINE,
                    expert.name(), guardrail.reason());
        }
        AgentProviderFailureException providerFailure = providerFailureIn(failure);
        if (providerFailure != null) {
            return providerFailure;
        }
        return new IllegalStateException("专家节点 " + expert.name() + " 调用失败", failure);
    }

    /**
     * 在异常原因链里找 {@link DeadlineExceededException}（预算拒绝，可能被框架/ReAct 层包过）。
     */
    static DeadlineExceededException deadlineRefusalIn(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < CAUSE_CHAIN_LIMIT; depth++) {
            if (current instanceof DeadlineExceededException refused) {
                return refused;
            }
            if (current.getCause() == current) {
                return null;
            }
            current = current.getCause();
        }
        return null;
    }

    /**
     * 在异常原因链里找 {@link GuardrailTripException}（工具回调经由框架的工具执行层抛出）。
     *
     * <p>深度上限 {@value #CAUSE_CHAIN_LIMIT} 并对自环成因提前退出：异常链本身坏掉时不能把
     * 专家失败归一化拖进死循环（与 {@link #providerFailureIn} 和
     * {@code AgentGraphRegistry.failureOfType} 同一契约，Minor 1）。</p>
     */
    static GuardrailTripException guardrailTripIn(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < CAUSE_CHAIN_LIMIT; depth++) {
            if (current instanceof GuardrailTripException guardrailTrip) {
                return guardrailTrip;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                return null;
            }
            current = cause;
        }
        return null;
    }

    /**
     * 在异常原因链里找 {@link AgentProviderFailureException}（含 reactor/框架的包装层）。
     * 带深度上限并防自环，避免异常链异常时死循环。
     *
     * <p>包级可见性同时服务于 {@link AgentGraphRegistry} 的结果归类：节点层把“被吞掉的
     * provider 失败”重新抛成这个类型，结果层再从框架的包装链里把它找回来——同一条查找逻辑
     * 只有这一份实现。</p>
     */
    static AgentProviderFailureException providerFailureIn(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof AgentProviderFailureException providerFailure) {
                return providerFailure;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                return null;
            }
            current = cause;
        }
        return null;
    }

    /**
     * 一次专家调用的子图视图：窗口 + 预算都是真实读取点，不是只声明配置。
     *
     * @param graph          当前图定义；用于枚举该图<strong>全部</strong>专家 output key
     * @param expert         当前专家（提供 instruction 模板来源）
     * @param state          父图状态
     * @param messageWindow  最近 N 条 messages；必须为正数（与
     *                       {@link AgentGraphBuilder#withContextBudget} 同一契约）
     * @param maxPromptTokens 估算预算；必须为正数
     * @param instructionTemplate instruction 模板；为空时使用 {@link #defaultInstruction()}
     */
    public static ExpertConversation expertConversation(AgentGraphDefinition graph,
                                                        AgentGraphDefinition.Expert expert,
                                                        OverAllState state,
                                                        int messageWindow,
                                                        int maxPromptTokens,
                                                        String instructionTemplate) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(expert, "expert");
        Objects.requireNonNull(state, "state");
        validateBudget(messageWindow, maxPromptTokens);
        String template = instructionTemplate == null || instructionTemplate.isBlank()
                ? defaultInstruction()
                : instructionTemplate;

        List<Message> history = parentMessages(state);
        List<Message> window = lastMessages(history, messageWindow);
        String knownOutputs = knownOutputs(graph, state);
        String previousFeedback = text(state.value(FEEDBACK_KEY, ""));

        AgentInstructionMessage instruction = renderInstruction(template, state, knownOutputs, previousFeedback);
        List<Message> bounded = trimToBudget(window, instruction, maxPromptTokens);
        int budgetDropped = window.size() - bounded.size();

        List<Message> messages = new ArrayList<>(bounded.size() + 1);
        messages.addAll(bounded);
        messages.add(instruction);

        return new ExpertConversation(
                List.copyOf(messages),
                instruction,
                List.copyOf(bounded),
                knownOutputs,
                previousFeedback,
                history.size() - bounded.size(),
                history.size() - window.size(),
                budgetDropped,
                TOKEN_COUNTER.countTokens(messages));
    }

    /**
     * 把本图<strong>全部</strong>专家 output key 拼成一个 String：
     * 每行 {@code key | chars=NNN | 首 200 字脱敏摘要}。
     *
     * <p>必须是 String 而不是 List：{@code AgentLlmNode.renderTemplatedUserMessage()} 会跳过所有
     * {@code List} 值，用 List 会让 {@code {known_outputs}} 静默渲染为空。字符数是<em>原始</em>长度，
     * 摘要是脱敏后的前 200 字，两者口径与 {@code AgentTrajectoryRecorder} 一致（先脱敏再计数展示）。</p>
     */
    public static String knownOutputs(AgentGraphDefinition graph, OverAllState state) {
        StringBuilder known = new StringBuilder();
        for (AgentGraphDefinition.Expert expert : graph.experts()) {
            String value = text(state.value(expert.outputKey(), ""));
            if (known.length() > 0) {
                known.append('\n');
            }
            // 2026-09-18（用户要求）：注入给模型的**是角色卡描述，不是内部 output key**。
            //
            // 此前这里注入 `exam_stats_digest | chars=NNN | …`，作者便原样把 `exam_stats_digest`
            // 写进用户可见的报告（实测 runs 215/217/218/219/221/222 都出现"来自 xxx digest"）。
            // 提示词里再怎么写"不要输出字段名"都治不住——把键名从它的视野里拿掉才是根治，
            // 顺带也就没有了"用表名/字段名探测库表"的线索。
            //
            // 描述本身就是人话（例如"统计当前学员模拟考试次数、平均分…"），因此模型照样知道
            // 每段上下文是什么，只是不再知道它的工程键名。
            known.append(displayLabel(expert))
                    .append(" | chars=").append(value.length())
                    .append(" | ").append(summarize(value));
        }
        return known.toString();
    }

    /** 注入给模型的段落标题：优先用角色卡描述（人话），没有描述时退回 output key。 */
    private static String displayLabel(AgentGraphDefinition.Expert expert) {
        String description = expert.description();
        return description == null || description.isBlank() ? expert.outputKey() : description.strip();
    }

    /**
     * 渲染 instruction：只做一次定点替换，不把注入值当作模板再次解析。
     *
     * <p>用定点替换而不是 {@code PromptTemplate.render} 的原因是后者会把<em>值</em>里的
     * {@code {…}} 也当成占位符继续解析（例如用户输入里的花括号会导致渲染异常）。</p>
     */
    private static AgentInstructionMessage renderInstruction(String template,
                                                             OverAllState state,
                                                             String knownOutputs,
                                                             String previousFeedback) {
        Map<String, String> values = Map.of(
                "input", input(state),
                "turn", String.valueOf(turn(state)),
                "known_outputs", knownOutputs,
                "previous_feedback", previousFeedback == null ? "" : previousFeedback);
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder rendered = new StringBuilder();
        while (matcher.find()) {
            String replacement = values.getOrDefault(matcher.group(1), "");
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(rendered);
        return AgentInstructionMessage.builder()
                .text(rendered.toString())
                .rendered(true)
                .build();
    }

    private static List<ToolCallback> propagatingToolCallbacks(List<ToolCallback> tools) {
        if (tools == null || tools.isEmpty()) {
            return List.of();
        }
        return tools.stream()
                .map(tool -> (ToolCallback) new ExceptionPropagatingToolCallback(tool))
                .toList();
    }

    private record ExceptionPropagatingToolCallback(ToolCallback delegate) implements ToolCallback {

        private ExceptionPropagatingToolCallback {
            Objects.requireNonNull(delegate, "delegate");
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            try {
                return delegate.call(toolInput);
            }
            catch (ToolExecutionException ex) {
                throw ex;
            }
            catch (RuntimeException ex) {
                throw new ToolExecutionException(delegate.getToolDefinition(), ex);
            }
        }

        @Override
        public String call(String toolInput, org.springframework.ai.chat.model.ToolContext toolContext) {
            try {
                return delegate.call(toolInput, toolContext);
            }
            catch (ToolExecutionException ex) {
                throw ex;
            }
            catch (RuntimeException ex) {
                throw new ToolExecutionException(delegate.getToolDefinition(), ex);
            }
        }
    }

    /** 从最旧的 messages 开始丢弃，直到估算不超预算；至少保留最新一条，绝不丢 output key。 */
    private static List<Message> trimToBudget(List<Message> window, Message instruction, int maxPromptTokens) {
        if (window.isEmpty()) {
            return List.of();
        }
        List<Message> bounded = new ArrayList<>(window);
        while (bounded.size() > 1 && estimate(bounded, instruction, maxPromptTokens) > maxPromptTokens) {
            bounded.remove(0);
        }
        return List.copyOf(bounded);
    }

    private static int estimate(List<Message> bounded, Message instruction, int maxPromptTokens) {
        List<Message> probe = new ArrayList<>(bounded.size() + 1);
        probe.addAll(bounded);
        probe.add(instruction);
        return TOKEN_COUNTER.countTokens(probe);
    }

    /** 最近 N 条；{@code messageWindow} 的正数性由 {@link #validateBudget} 保证。 */
    private static List<Message> lastMessages(List<Message> history, int messageWindow) {
        if (history.isEmpty()) {
            return List.of();
        }
        int from = Math.max(0, history.size() - messageWindow);
        return List.copyOf(history.subList(from, history.size()));
    }

    /**
     * 父图 messages 的类型过滤视图。
     *
     * <p>状态里的消息可能因为框架的 Jackson 克隆或上游写入而丢失 {@code Message} 类型，因此这里
     * 只保留真正的 {@link Message}；失败/为空的判定由 {@link #input} 回落保证专家始终有可渲染内容。</p>
     */
    private static List<Message> parentMessages(OverAllState state) {
        Object messages = state.value(AgentGraphStateKeys.MESSAGES).orElse(null);
        if (!(messages instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(Message.class::isInstance)
                .map(Message.class::cast)
                .toList();
    }

    private static String input(OverAllState state) {
        return text(state.value(AgentGraphStateKeys.INPUT, ""));
    }

    private static int turn(OverAllState state) {
        Object value = state.value(AgentGraphStateKeys.TURN).orElse(0);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** 先脱敏再截断到 200 字；空值用显式占位符，避免“摘要为空”歧义。 */
    private static String summarize(String raw) {
        if (raw.isEmpty()) {
            return "<empty>";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw);
        return redacted.length() <= SUMMARY_CHARS ? redacted : redacted.substring(0, SUMMARY_CHARS);
    }

    /**
     * 一次专家调用的上下文窗口与预算视图。
     *
     * @param messages             最终交给专家的消息（窗口 + 渲染后的 instruction）
     * @param instructionMessage   渲染后的 instruction（永远是最后一条）
     * @param windowedMessages     窗口内保留下来的历史消息
     * @param knownOutputs         全部专家 output key 的预拼 String（永不为 List）
     * @param previousFeedback     上一轮反馈（当前取自护栏通道；无反馈时为空串）
     * @param droppedMessageCount  完全没有进入本次调用的历史消息总数（窗口丢弃 + 预算丢弃）
     * @param windowDroppedCount   仅因为 {@code messageWindow} 而没有进入窗口的消息数
     * @param budgetDroppedCount   进入窗口后又因为 {@code maxPromptTokens} 被丢掉的<em>最旧</em>消息数
     * @param estimatedTokens      最终消息按框架 {@link TokenCounter} 估算的 token 数
     */
    public record ExpertConversation(List<Message> messages,
                                     AgentInstructionMessage instructionMessage,
                                     List<Message> windowedMessages,
                                     String knownOutputs,
                                     String previousFeedback,
                                     int droppedMessageCount,
                                     int windowDroppedCount,
                                     int budgetDroppedCount,
                                     int estimatedTokens) {

        public ExpertConversation {
            Objects.requireNonNull(messages, "messages");
            Objects.requireNonNull(instructionMessage, "instructionMessage");
            Objects.requireNonNull(windowedMessages, "windowedMessages");
            Objects.requireNonNull(knownOutputs, "knownOutputs");
        }

        /** 窗口实际保留的历史消息条数（不含 instruction）。 */
        public int windowSize() {
            return windowedMessages.size();
        }
    }

    /** 一个可注册进父图的专家节点。 */
    public record ExpertNode(String name, String outputKey, boolean finalAuthor, AsyncNodeAction action) {

        public ExpertNode {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(outputKey, "outputKey");
            Objects.requireNonNull(action, "action");
        }
    }
}
