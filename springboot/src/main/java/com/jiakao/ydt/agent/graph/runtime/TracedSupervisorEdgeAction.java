package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.action.AsyncCommandAction;
import com.alibaba.cloud.ai.graph.action.Command;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Supervisor 条件边的生产路由器（设计 §6.3 / §6.4）：每次路由调用一次图链路唯一的
 * {@link TracedChatModel}（{@code @Primary agentGraphChatModel}，请求级固定 {@code qwen-plus}），
 * 只接受当前图 YAML 闭集内的目标，非法输出最多追加两次重试，三次仍非法就抛
 * {@link GraphRoutingException}——<strong>除非</strong>反饿死触发成立（见下），那时改为把作者派出去。
 *
 * <p><b>闭集是唯一权威，并且是<em>有窗口</em>的</b>：合法集合 = {@code definition.supervisor().allowedTargets()}
 * 加上「作者还没跑过时的 final author」，再减去已上锁的 final author；此外，<strong>取证下限</strong>
 * 生效期间（零证据、仍有带工具专家没产出、且反饿死触发未成立）还会同时减去 final author 与
 * {@code FINISH}——{@code FINISH} 必须一起减，否则 {@link #redirectedToFinalAuthor} 会把它改道到作者
 * （线上 run 422 的失败形状）。渲染给模型的就是这个闭集，与实际可去之处逐字一致。
 * {@code agentType}（旧链路的 {@code analysisType} 语义）只作为目标描述写进用户消息，
 * <em>绝不参与过滤</em>（设计 §6.3）。</p>
 *
 * <p><b>无规则兜底（2026-09-20 限缩，设计 §4.4）</b>：类里没有默认专家、没有固定专家顺序、
 * 没有“解析失败就 FINISH”的回退。那个 {@code for} 循环只驱动<em>非法模型输出的重试</em>，
 * 不驱动专家执行顺序，因此不违反不变式 I2（正常路径的下一步始终由模型决定）。
 * 两条例外都只在「模型坚持要作者/要收尾」的失败形状里触发，并带中文兜底标记写进轨迹以便审计：</p>
 * <ol>
 *   <li><strong>取证下限</strong>（{@link #floorFallbackTarget}）：零证据时闭集里移出作者与 FINISH，
 *       三次重试都没拿到闭集内目标时，按角色卡顺序落到第一个「带工具且未产出」的专家；</li>
 *   <li><strong>反饿死</strong>（{@link #authorMustBeDispatched}）：轮次将尽（2026-09-18 run 143）或
 *       调用预算将尽（2026-09-20 R19/R21；作者的调用必须留得住，让位线含一次最坏的<em>下限</em>决策，
 *       见 {@link #FLOOR_CALL_BUDGET_FLOOR}）时，闭集恢复、作者被强制派发，
 *       且模型三次都没给出闭集内目标时<em>不抛异常</em>，同样落到作者——抛出去等于整图降级、交付物
 *       只剩兜底文案。</li>
 * </ol>
 *
 * <p><b>小预算图</b>（{@code maxLlmCalls} 放不下「一次最坏下限决策 + 作者那一轮的决策起点预留」）：
 * 下限整轮关闭、预算维度的反饿死触发也不启用——否则每一次路由都会被强制改道到作者，而图其实
 * 从来没有做过取证。轮次维度的反饿死规则不受影响（见 {@link #budgetArmingEnabled}）。</p>
 *
 * <p><b>决策解析（Task 5 遗留项）</b>：只认“最后一个结束于回复尾部、且字段位于顶层的平衡
 * JSON 对象”。Task 5 的第一版用左到右第一个 {@code "agent"} 子串，于是推理文本里<em>先</em>提到的
 * {@code {"agent":"author"}} 会劫持结论 {@code {"agent":"expert_a"}}——模型“先想后答”的常见格式
 * 反而成了越权通道。严格化后：先提及不算数、被截断的尾部 JSON 判非法重试、字符串值里的
 * 转义提及（{@code \"agent\":\"x\"}）不参与匹配。细节见 {@code parseAgent}。</p>
 *
 * <p><b>final author 锁</b>：一旦 {@code final_author_locked} 为真，final author 立即从合法
 * 集合移除；模型再请求它时当次调用立刻以 {@code final author is locked} 拒绝——不重试、不改选
 * 其他专家，已有交付物不可被覆盖（设计 §6.4）。</p>
 *
 * <p><b>轨迹</b>：复用既有 recorder/event 合同——每次真实模型调用由
 * {@link TracedChatModel#call(Prompt, AgentModelCallScope)} 记一条 {@code route} 事件
 * （模型名、{@code turn}、{@code llmCallIndex}、hash、usage 与脱敏摘要）。判定为合法目标后，
 * {@link AgentTrajectoryRecorder#relabelLastWithDecision(String)} 在同一个 {@code seq} 上补上决策
 * 文本，因此 route 事件的 {@code decision} 与 {@code summary} 真的携带本次决定。合法决策同时追加到
 * 状态通道 {@code decisions} 与 {@code trajectory_events}（Append）。</p>
 *
 * <p><b>脱敏</b>：模型输出、prompt 文本与用户文本都不进异常信息；异常里用于诊断的
 * {@code {"agent":"..."}} 片段先经 {@link RoleAgentSensitiveDataPolicy#redactModelText}
 * 脱敏再截断。这里不做任何 hash——hash 只在 recorder 内部对脱敏后的文本计算。</p>
 */
public final class TracedSupervisorEdgeAction implements AsyncCommandAction {

    /** 一次路由最多 3 次模型调用（首次 + 两次非法重试），不是 3 次重试。 */
    private static final int MAX_ATTEMPTS = 3;

    /** 诊断片段与重试反馈的最大字符数（先脱敏再截断）。 */
    private static final int EXCERPT_CHARS = 200;

    /** 锁定拒绝的标记文本；契约测试断言这个子串。 */
    private static final String FINAL_AUTHOR_LOCKED = "final author is locked";

    /** 合法集合在提示词里的渲染前缀。 */
    private static final String ALLOWED_TARGETS_LABEL = "Allowed targets: ";

    /**
     * 取证下限兜底决策的标记前缀（2026-09-20，设计 §3-D2 / §5-W3）。
     *
     * <p>兜底是控制器作出的<strong>确定性</strong>选择（不是模型决策），因此它必须可审计地写进
     * 轨迹：{@link AgentTrajectoryRecorder#relabelLastWithDecision(String)} 里带上这个标记，
     * 回放与导出就能看出「这一步的去向由下限兜底决定」。用中文是为了与轨迹里那串节点名
     * （{@code coach_roster_expert} 等）区分开，也避免把英文标记混进用户可见的编排摘要。</p>
     */
    private static final String FLOOR_DECISION_PREFIX = "取证下限兜底：";

    /**
     * 反饿死兜底决策的标记前缀（2026-09-20 R20）：轮次/调用预算将尽时，模型三次都没给出闭集内
     * 目标也不能让整图降级，改为把作者派出去。与 {@link #FLOOR_DECISION_PREFIX} 同理，写进轨迹以便审计。
     */
    private static final String STARVATION_DECISION_PREFIX = "反饿死兜底：";

    /**
     * 作者那一轮（<strong>不含</strong>把作者派出去的那次路由）最多消耗的模型调用数：
     * 作者生成 {@code 1} + 交稿后收敛到 {@code FINISH} 的路由 <strong>{@code MAX_ATTEMPTS = 3}</strong> +
     * 交付物事实门禁的一次重试 {@code 1} + 兼容格式化 {@code 1} = {@code 6}。
     *
     * <p><b>依据（逐条可核对，不是估计）</b>：</p>
     * <ol>
     *   <li>作者生成恰好 1 次：final author 不允许携带工具（{@code GraphExpertFactory:179-182}
     *       直接抛 {@code IllegalStateException}），而无工具的 {@code ReactAgent} 图就是
     *       {@code model → exit}（agent-framework {@code ReactAgent:525-533}），没有工具节点可回环；</li>
     *   <li><strong>收敛路由最多 3 次</strong>：它走的是<em>同一个 Supervisor 决策循环</em>
     *       （{@link #apply} 的 {@code for (attempt < MAX_ATTEMPTS)}，{@code :270-321}），上锁分支
     *       只在 {@link #routingWindow} 里裁剪闭集（{@code :375-378}），<strong>并不短路这次循环</strong>。
     *       因此「两个非法值 + 一个合法值」要花 3 次计数调用（{@code TracedChatModel:283-290} →
     *       {@code AgentGraphGuardrail:385-390}）。只有「模型又点名已上锁的作者」那一条
     *       （{@code :292-296} 的 {@code throw}）才是 1 次调用的出口，不能当作上界；</li>
     *   <li>事实门禁重试最多 1 次（{@code AgentGraphResultAssembler:1067-1079} 的 {@code retryOnce}）
     *       ——它走同一个 {@link TracedChatModel}，因此也计入；重试失败被吞掉，但<em>被拒绝的调用
     *       同样会让护栏触发</em>（{@code AgentGraphGuardrail:385-387}），所以必须预留；</li>
     *   <li>兼容格式化 1 次（{@code AgentCompatibilityFormatter.forChatModel:100-112} 走
     *       {@code TracedChatModel.call}）；它失败会把整次运行标成 DEGRADED
     *       （{@code AgentGraphResultAssembler:1095-1099}），因此更必须预留。</li>
     * </ol>
     *
     * <p>与既有测试的口径一致：{@code AgentGraphExecutionServiceTest.finalAuthorRetryIsChargedThroughTheTracedSeam}
     * 把「路由(t11_author) + 专家(=作者) + 路由(FINISH) + 重试 + 兼容格式化」数成 5 —— 那是<em>收敛路由
     * 一次就收口</em>的常见形状（派发路由 1 + 4）；本常量取的是上界，所以是 6。</p>
     */
    private static final int AUTHOR_ROUND_CALLS = 1 + MAX_ATTEMPTS + 1 + 1;

    /**
     * 取证下限派出的专家一次进入最多消耗的模型调用数：<strong>一次工具往返</strong>的 {@code 2} 次
     * （发出工具调用的那次模型调用 + 读到工具结果后的那次模型调用；agent-framework
     * {@code ReactAgent.setupToolRouting} 就是 {@code model → AGENT_TOOL_NAME → model}）。
     *
     * <p><b>这不是 ReAct 循环的硬上限</b>：本仓库没有给图链路的专家配任何工具轮次上限
     * （{@code GraphExpertFactory:187-201} 不传 {@code compileConfig}/{@code recursionLimit}，
     * agent-framework {@code Builder:348-358} 默认 {@code recursionLimit(Integer.MAX_VALUE)}；
     * {@code AiAgentProperties.maxToolCalls} 只服务旧执行器 {@code DrivingAgentExecutor}/
     * {@code RoleAgentExecutor}，图链路不读它）。因此这是「按设计形状（角色卡点名工具、一次往返后
     * 给出结构化摘要）」的界，不是理论界——见 {@link #FLOOR_CALL_BUDGET_FLOOR} 的残留说明。</p>
     */
    private static final int FLOOR_EXPERT_CALL_BOUND = 2;

    /**
     * 一次「下限还开着」的路由决策最坏消耗的调用数：{@link #MAX_ATTEMPTS} 次非法路由重试
     * 加上一次被兜底派出的专家（{@link #FLOOR_EXPERT_CALL_BOUND}）。
     *
     * <p>它就是复审要求的 <strong>straddle margin</strong>：触发线只在决策起点采样，因此在触发线上方
     * 一点开始的决策仍然会把这 5 次调用花掉——让位线必须把它算进去，否则一次跨界决策就能吃掉作者的
     * 预留（实测形状：下限决策起点 8、消耗 5，下一轮起点只剩 4，作者写出交付物却因收敛路由被拒而降级）。</p>
     */
    private static final int FLOOR_DECISION_MAX_CALLS = MAX_ATTEMPTS + FLOOR_EXPERT_CALL_BOUND;

    /**
     * 作者必须拿到一轮所需的<strong>决策起点预留</strong>：一次最坏的路由决策（{@link #MAX_ATTEMPTS}，
     * 可能三次都被模型浪费掉）加上作者那一轮本身（{@link #AUTHOR_ROUND_CALLS}）＝ {@code 3 + 6 = 9}。
     *
     * <p>这是「决策起点还剩多少调用，作者那一轮就一定付得起」的最小值：派发决策最多烧掉 3 次，
     * 之后还剩 6 次，正好覆盖作者生成 1 + 收敛路由 3 + 重试 1 + 格式化 1。</p>
     */
    private static final int AUTHOR_DELIVERY_CALL_RESERVE = MAX_ATTEMPTS + AUTHOR_ROUND_CALLS;

    /**
     * 调用预算的让位线（2026-09-20 R19 / R21 / R23）：剩余调用不足以再支撑「一次最坏的<em>下限</em>决策
     * （{@link #FLOOR_DECISION_MAX_CALLS}）+ 作者那一轮所需的决策起点预留
     * （{@link #AUTHOR_DELIVERY_CALL_RESERVE}）」时，下限必须让位、作者立即被派发。
     * 数值 = {@code 5 + 9 = 14}。
     *
     * <p><b>不变量（就是这条让位线要保证的东西）</b>：下限只允许在
     * {@code remaining - FLOOR_DECISION_MAX_CALLS >= AUTHOR_DELIVERY_CALL_RESERVE} 的位置开始。
     * 本实现更严一档：剩余 {@code >} 让位线（即 {@code >= 15}）才取证，所以
     * {@code remaining - 5 >= 10 > 9}；剩余 {@code <=} 让位线时下限让位 <em>且</em>作者被强制派发
     * （{@link #authorMustBeDispatched}）。于是「被派发决策烧掉 3 次 + 作者那一轮最坏 6 次 = 9」
     * 在任何可达的触发位置都付得起。</p>
     *
     * <p><b>小预算语义（显式且安全）</b>：若整张图的 {@code maxLlmCalls} 本身就放不下
     * 「一次最坏下限决策 + 作者那一轮」，预算维度的让位线从不生效，且下限<strong>整轮关闭</strong>
     * （见 {@link #budgetArmingEnabled}）：小预算图不取证，只保证作者拿得到一轮；轮次维度的反饿死
     * 规则（{@code turn >= maxRounds - 1}）仍然照常生效。</p>
     *
     * <p><b>残留（如实记录）</b>：{@link #FLOOR_EXPERT_CALL_BOUND} 之外的专家回环（同一张卡连续
     * 多轮调工具）没有仓库内的硬上限，理论上仍可把预算一次吃穿。要彻底封死只能在护栏层给作者预留
     * 调用（让 {@code checkBeforeModelStep} 对非作者 agent 提前拒绝），那是比本任务更大的改动，
     * 本轮不做。</p>
     */
    private static final int FLOOR_CALL_BUDGET_FLOOR =
            FLOOR_DECISION_MAX_CALLS + AUTHOR_DELIVERY_CALL_RESERVE;

    private final AgentGraphDefinition definition;
    private final TracedChatModel chatModel;
    private final AgentTrajectoryRecorder recorder;

    /**
     * 本次运行的护栏执行器（§12.1）。
     *
     * <p><b>Minor 6 之后本类不再自己检查或计数</b>：护栏的计数与强制是
     * {@link TracedChatModel}（唯一模型入口）的职责，因此专家 ReAct 循环与这里的非法重试
     * 共用同一份计数、不存在第二个真相来源。本类只保留这次绑定的引用以便诊断与将来扩展；
     * {@code null} 表示纯路由单测（不做护栏强制）。</p>
     */
    private final AgentGraphGuardrail guardrail;

    private final String supervisorName;
    private final String finalAuthorName;
    private final String routerModelOverride;

    /**
     * 纯路由测试用的装配缝：不做护栏检查。
     *
     * @param definition 当前图定义（合法闭集与 supervisor prompt 的唯一来源）
     * @param chatModel  图链路唯一的 {@link TracedChatModel} 入口
     * @param recorder   本次运行的轨迹权威来源
     */
    public TracedSupervisorEdgeAction(AgentGraphDefinition definition,
                                      TracedChatModel chatModel,
                                      AgentTrajectoryRecorder recorder) {
        this(definition, chatModel, recorder, null, null);
    }

    /**
     * @param definition 当前图定义（合法闭集与 supervisor prompt 的唯一来源）
     * @param chatModel  图链路唯一的 {@link TracedChatModel} 入口；类型上就排除绕过记账层的
     *                   原始 {@code DashScopeChatModel}
     * @param recorder   本次运行的轨迹权威来源
     * @param guardrail  本次运行的护栏执行器；{@code null} 表示不检查（纯路由单测）
     */
    public TracedSupervisorEdgeAction(AgentGraphDefinition definition,
                                      TracedChatModel chatModel,
                                      AgentTrajectoryRecorder recorder,
                                      AgentGraphGuardrail guardrail) {
        this(definition, chatModel, recorder, guardrail, null);
    }

    public TracedSupervisorEdgeAction(AgentGraphDefinition definition,
                                      TracedChatModel chatModel,
                                      AgentTrajectoryRecorder recorder,
                                      AgentGraphGuardrail guardrail,
                                      String routerModelOverride) {
        this.definition = Objects.requireNonNull(definition, "definition");
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.guardrail = guardrail;
        this.routerModelOverride = (routerModelOverride == null || routerModelOverride.isBlank())
                ? null : routerModelOverride.trim();
        this.supervisorName = Objects.requireNonNull(definition.supervisor().name(), "supervisor.name");
        this.finalAuthorName = definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .map(AgentGraphDefinition.Expert::name)
                .findFirst()
                .orElse(null);
    }

    /**
     * 作出一次路由决策。
     *
     * @return 合法目标上的 {@link Command}（目标名交给 `addConditionalEdges` 的目标映射翻译成节点名）
     * @throws GraphRoutingException 三次调用都没有闭集内的目标，或模型请求了已上锁的 final author。
     *         两者都有例外：<strong>取证下限生效时</strong>前者改为按角色卡顺序兜底到一个专家
     *         （见 {@link #floorFallbackTarget}）；<strong>反饿死触发成立时</strong>（轮次或调用预算
     *         将尽）前者改为把作者派出去（见 {@link #authorMustBeDispatched}）。两种情况都是为了
     *         不把「模型不给合法目标」放大成整图降级——那等于交付物只剩兜底文案
     */
    @Override
    public CompletableFuture<Command> apply(OverAllState state, RunnableConfig config) {
        AgentTrajectoryRecorder.SpanHandle spanHandle = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_ROUTE, supervisorName, "", "Supervisor 路由决策");
        String spanStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
        String spanErrorCategory = "";
        String spanSummary = "路由完成";
        try {
            // 护栏状态由 TracedChatModel（唯一强制点与计数点）维护：这里只**读**它，不检查、不计数。
            // 已经触发过（例如轮次护栏在 Supervisor 节点入口就触发）时，把这一次路由直接引到
            // finalize——优雅出口与正常出口共用同一条收尾路径，绝不回退旧编排。
            if (guardrail != null && !guardrail.tripped().isEmpty()) {
                spanStatus = AgentTrajectoryEvent.SPAN_SKIPPED;
                spanSummary = "护栏已触发，跳过路由";
                return CompletableFuture.completedFuture(finishCommandForTrippedGuardrail());
            }

            String lockedFinalAuthor = Boolean.TRUE.equals(
                    state.value(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, false)) ? finalAuthorName : null;
            RoutingWindow window = routingWindow(state, lockedFinalAuthor);
            Set<String> allowedNow = window.allowedTargets();
            String userContext = userContext(state);
            int trajectoryCursor = recorder.size();
            AgentModelCallScope scope = new AgentModelCallScope(definition.graphId(), definition.roleCode(),
                    supervisorName, AgentTrajectoryEvent.ROUTE, recorder, guardrail, routerModelOverride);

            String previousInvalidValue = null;
            String lastOutput = "";
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                ChatResponse response;
                try {
                    response = chatModel.call(
                            routingPrompt(allowedNow, userContext, previousInvalidValue, lockedFinalAuthor), scope);
                }
                catch (DeadlineExceededException refused) {
                    if (guardrail == null) {
                        throw refused;
                    }
                    spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                    spanErrorCategory = "TIMEOUT";
                    spanSummary = "预算耗尽转入收尾";
                    return CompletableFuture.completedFuture(finishCommandForRefusedCall(refused));
                }
                lastOutput = outputText(response);
                String target = parseAgent(lastOutput);

                if (target != null && target.equals(lockedFinalAuthor)) {
                    throw new GraphRoutingException("Supervisor requested '" + lockedFinalAuthor
                            + "' again, but final author is locked and its output key must not be overwritten;"
                            + " last model output " + excerpt(lastOutput));
                }
                if (target != null && allowedNow.contains(target)) {
                    String effectiveTarget =
                            redirectedToFinalAuthor(target, lockedFinalAuthor, window.authorMustBeDispatched());
                    recorder.relabelLastWithDecision(effectiveTarget);
                    spanSummary = "路由 -> " + effectiveTarget;
                    Map<String, Object> update = new LinkedHashMap<>();
                    update.put(AgentGraphStateKeys.DECISIONS, effectiveTarget);
                    update.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, recorder.eventsFrom(trajectoryCursor));
                    return CompletableFuture.completedFuture(new Command(effectiveTarget, update));
                }
                previousInvalidValue = excerpt(lastOutput);
            }
            if (window.floorFallback() != null) {
                spanSummary = "路由 -> " + window.floorFallback();
                return CompletableFuture.completedFuture(
                        fallbackCommand(FLOOR_DECISION_PREFIX + window.floorFallback(),
                                window.floorFallback(), trajectoryCursor));
            }
            if (window.authorMustBeDispatched() && lockedFinalAuthor == null && finalAuthorName != null) {
                spanSummary = "路由 -> " + finalAuthorName;
                return CompletableFuture.completedFuture(
                        fallbackCommand(STARVATION_DECISION_PREFIX + finalAuthorName,
                                finalAuthorName, trajectoryCursor));
            }
            throw new GraphRoutingException("Supervisor returned no legal target after " + MAX_ATTEMPTS
                    + " calls; last model output " + excerpt(lastOutput));
        }
        catch (RuntimeException ex) {
            spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
            spanErrorCategory = DegradedReasonCodeMapper.classifySpanError(ex);
            spanSummary = "路由失败";
            throw ex;
        }
        finally {
            recorder.endSpan(spanHandle, spanStatus, spanErrorCategory, spanSummary);
        }
    }

    /**
     * 控制器的确定性兜底命令（取证下限 / 反饿死）：目标就是兜底目标，决策文本带中文兜底标记以便审计。
     *
     * <p>状态通道 {@code decisions} 写的仍是**纯目标名**：它必须与 {@code Command} 的真实去向一致
     * （既有测试与读者都按节点名读它）。兜底的“为什么”只落在轨迹事件的 {@code decision} 上。</p>
     */
    private Command fallbackCommand(String decisionText, String target, int trajectoryCursor) {
        recorder.relabelLastWithDecision(decisionText);
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(AgentGraphStateKeys.DECISIONS, target);
        update.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, recorder.eventsFrom(trajectoryCursor));
        return new Command(target, update);
    }

    /**
     * 本次路由的窗口：渲染给模型、也用于资格判定的合法闭集 + 取证下限的兜底目标 +
     * 本次决策是否已进入反饿死（作者必须拿到一轮）。
     *
     * <p>三者一起算出来，是为了让它们不可能漂移：兜底目标一定是闭集里的专家（否则
     * {@code Command} 会被交给一个没有目标映射的节点名），闭集一旦被下限裁剪兜底目标就一定存在，
     * 而反饿死的判定只读一次快照——重试中途再翻转变判会改变整条路由失败的语义（见 {@link #apply}）。</p>
     */
    private RoutingWindow routingWindow(OverAllState state, String lockedFinalAuthor) {
        boolean mustDispatchAuthor = authorMustBeDispatched();
        Set<String> allowed = new LinkedHashSet<>(definition.supervisor().allowedTargets());
        if (lockedFinalAuthor == null && finalAuthorName != null) {
            allowed.add(finalAuthorName);
        }
        if (lockedFinalAuthor != null) {
            // 交稿即定稿：作者已上锁时闭集裁剪与下限无关（§6.4），闭环只留 YAML 闭集减作者。
            allowed.remove(lockedFinalAuthor);
            return new RoutingWindow(allowed, null, mustDispatchAuthor);
        }
        // 小预算图（放不下「一次最坏下限决策 + 作者那一轮」）整轮不做取证：预算维度的让位线在那里
        // 从不生效，若还允许下限取证，它就可能在没有任何预留保护的情况下花掉预算。
        String fallback = mustDispatchAuthor || !budgetArmingEnabled()
                ? null : floorFallbackTarget(state, allowed);
        if (fallback != null) {
            allowed.remove(finalAuthorName);
            allowed.remove(AgentGraphBuilder.FINISH_TARGET);
        }
        return new RoutingWindow(allowed, fallback, mustDispatchAuthor);
    }

    /**
     * 取证下限（2026-09-20，设计 §3-D2 / §5-W3）：仍处在「零证据」时，作者不得被派发。
     *
     * <p><b>判据</b>：任一非 final author 专家的 {@code output_key} 在状态通道里有非空白值即为
     * 「证据就绪」。读的是各专家状态值本身，<strong>不是</strong>
     * {@link GraphExpertFactory#knownOutputs} 渲染出来的、给人看的
     * {@code <描述> | chars=NNN | <摘要>} 字符串（那份字符串同样编码了已产出性，但形态是展示文本，
     * 解析它会把下限绑死在展示格式上）。</p>
     *
     * <p><b>为什么是「有窗口的」</b>：{@link #redirectedToFinalAuthor} 有三条路径会把目标改成作者，
     * 而闭集检查发生在改道之前，所以下限必须与那三条路径对齐：</p>
     * <ol>
     *   <li>{@code target == FINISH} → 作者。FINISH 本来就在闭集里，因此下限必须<strong>同时</strong>把
     *       FINISH 移出闭集——否则模型说一句 FINISH 就被改道到作者（线上 run 422 的失败形状），
     *       下限形同虚设；</li>
     *   <li>反饿死触发成立（{@link #authorMustBeDispatched}）→ 任何 target 都改成作者。
     *       这条规则<strong>绝不能被下限挡住</strong>——挡住它会把「内容差」换成「没内容 + 降级」。
     *       因此窗口在反饿死触发成立时关闭，而且调用方会直接跳过本方法（{@code fallback} 为 null）；</li>
     *   <li>作者已上锁 → FINISH。与下限无关，本方法在上锁时根本不会被调用。</li>
     * </ol>
     *
     * <p><b>兜底目标</b>：按角色卡 {@code experts} 顺序的第一个「带工具（{@code tools} 非空）且尚未
     * 产出」的专家，且必须仍在闭集内。闭集里没有这样的专家时返回 {@code null}——下限整体不生效，
     * 作者重新可选，否则模型无处可去、图只会空转。</p>
     */
    private String floorFallbackTarget(OverAllState state, Set<String> allowed) {
        if (finalAuthorName == null || anyExpertProduced(state)) {
            return null;
        }
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            if (expert.finalAuthor() || expert.tools() == null || expert.tools().isEmpty()) {
                continue;
            }
            if (produced(state, expert) || !allowed.contains(expert.name())) {
                continue;
            }
            return expert.name();
        }
        return null;
    }

    /**
     * 反饿死触发：<strong>作者必须拿到一轮</strong>。两个触发条件同源读同一个 {@link #guardrail}，
     * 因此不可能与闭集裁剪、改道规则漂移：
     *
     * <ol>
     *   <li><b>轮次将尽</b>（{@code turn >= maxRounds - 1}）：2026-09-18 从线上 run 143 学到的规则。
     *       模型会一直挑专家、把轮次用满，然后在 {@code maxRounds} 处被截停，作者一次都没跑，
     *       交付物只能由 finalize 的兜底路径产生。<strong>它与预算无关，任何图都生效</strong>；</li>
     *   <li><b>调用预算将尽</b>（剩余调用 {@code <=} {@link #FLOOR_CALL_BUDGET_FLOOR}）：2026-09-20
     *       R19/R21。下限开着时一次决策最坏要花 {@link #FLOOR_DECISION_MAX_CALLS} 次；专家若一直产出
     *       空白，它会一轮又一轮重派同一个专家（空白写进 output key 后仍算「未产出」），
     *       {@code maxLlmCalls} 先于作者触发，交付物只剩兜底文案。{@code finalAuthorReserveMillis}
     *       预留的是时间，这里补上调用的维度。</li>
     * </ol>
     *
     * <p><b>小预算图（{@link #budgetArmingEnabled} 为假）时只保留轮次条件</b>：整张图的调用预算连
     * 「一次最坏下限决策 + 作者那一轮」都放不下时，预算本来就总是「将尽」，再加一条按剩余调用触发的
     * 规则只会让每一次路由都被强制改道（图退化成「只跑作者」）。因此那里不启用预算维度的触发——
     * 与下限关闭是同一条裁定。</p>
     *
     * <p>没有护栏（纯路由单测）时既不计数轮次也不计数调用，两个条件都无从谈起，返回 {@code false}。</p>
     */
    private boolean authorMustBeDispatched() {
        if (guardrail == null) {
            return false;
        }
        return guardrail.turn() >= guardrail.maxRounds() - 1
                || (budgetArmingEnabled() && remainingLlmCalls() <= FLOOR_CALL_BUDGET_FLOOR);
    }

    /**
     * 这张图的调用预算是否放得下「一次最坏的下限决策 + 作者那一轮」。
     *
     * <p>放不下时：①下限整轮关闭（不取证，也就不会花预算）；②预算维度的反饿死触发不启用
     * （剩下的调用本来就不够，按剩余量触发等于把每一次路由都强制改道到作者）。轮次维度的反饿死
     * 规则不受影响。生产四张图 {@code maxLlmCalls=45}，远大于让位线，本判定恒为真。</p>
     *
     * <p>纯路由单测（{@code guardrail == null}）视作放得下：那里没有预算，下限的既有行为逐字不变。</p>
     */
    private boolean budgetArmingEnabled() {
        return guardrail == null || guardrail.maxLlmCalls() > FLOOR_CALL_BUDGET_FLOOR;
    }

    /**
     * 本次运行还剩多少次可用模型调用。
     *
     * <p>读的是与轮次同一个 {@link #guardrail} 实例（{@code llmCallCount} 由
     * {@code TracedChatModel} 这个唯一模型入口在调用<em>之前</em>推进），因此不存在第二条计数路径。</p>
     */
    private int remainingLlmCalls() {
        return guardrail.maxLlmCalls() - guardrail.llmCallCount();
    }

    /** 证据就绪：任一非 final author 专家的 {@code output_key} 在状态通道里有非空白值。 */
    private boolean anyExpertProduced(OverAllState state) {
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            if (!expert.finalAuthor() && produced(state, expert)) {
                return true;
            }
        }
        return false;
    }

    /** 该专家的 output key 是否已经有非空白值。 */
    private static boolean produced(OverAllState state, AgentGraphDefinition.Expert expert) {
        return !text(state.value(expert.outputKey(), "")).isBlank();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 一次路由的窗口快照。
     *
     * @param allowedTargets        真正交给资格判定的闭集（下限生效时已移除作者与 FINISH）
     * @param floorFallback         下限的确定性兜底目标；下限不生效时为 {@code null}
     * @param authorMustBeDispatched 本次决策是否已进入反饿死（轮次/调用预算将尽，作者必须拿到一轮）；
     *                               决策开始时取一次快照，重试期间不再翻转
     */
    private record RoutingWindow(Set<String> allowedTargets, String floorFallback,
                                 boolean authorMustBeDispatched) {
    }

    /**
     * 已经触发护栏时唯一合法的下一步：{@code FINISH}（由目标映射翻译成 finalize 节点）。
     *
     * <h3>Minor 7：本方法<strong>不</strong>写 {@code trajectory_events}</h3>
     * <p>触发动作（记账 + 写轨迹）只发生在 {@link AgentGraphGuardrail#checkBeforeModelStep} 里，
     * 而它返回的状态更新<strong>已经</strong>带着那一条 {@code guardrail} 事件；Supervisor 节点
     * 会把那份更新交给框架合并进状态通道。因此这里再写一次就会把同一个 seq <em>append 两次</em>。
     * 本方法只写护栏名与护栏原因（状态通道的单值键），事件交给 recorder 与那次触发更新——
     * 轨迹的权威永远是 recorder，不是状态通道。</p>
     */
    private Command finishCommandForTrippedGuardrail() {
        Map<String, Object> command = new LinkedHashMap<>();
        command.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, guardrail.tripped());
        command.put(AgentGraphStateKeys.GUARDRAIL_STATE, guardrail.state());
        return new Command(AgentGraphBuilder.FINISH_TARGET, command);
    }

    /**
     * 路由调用被预算拒绝时的收场：登记 {@code maxDeadline} 护栏，然后把这一次路由引到 finalize。
     *
     * <p>与 {@link #finishCommandForTrippedGuardrail()} 的区别只有一个：护栏还没触发，要先登记。
     * 登记之后 {@code AgentGraphRegistry.classify} 会把它归类成 {@code maxDeadline}，运行如实降级
     * ——但**图是先走完 finalize 的**，因此作者（它的专属预留不受共享预算见底影响）仍然有机会产出
     * 交付物并写进 {@code final_author_key}，而不是像 {@code degradeAfterAbort} 那样带着空交付物收场。</p>
     */
    private Command finishCommandForRefusedCall(DeadlineExceededException refused) {
        guardrail.tripOnDeadline(supervisorName, refused.remaining());
        return finishCommandForTrippedGuardrail();
    }

    /**
     * {@code FINISH} 在作者还没跑过时改成"派发作者"；**反饿死触发成立时也抢先派发作者**；
     * 其余决策原样返回。
     *
     * <p>为什么这条必须由路由层保证（而不是靠提示词）：交付物只从 final author 的 output key 读，
     * 因此 {@code FINISH} 在作者产出之前到达，等于这次运行注定没有交付物。提示词里写了"证据足够
     * 或没有更多数据就返回 FINISH"，模型完全可能据"现有证据不够"提前收尾——线上四个角色的运行
     * 几乎次次如此。这是一个<strong>结构性前置条件</strong>，只能由代码保证。</p>
     *
     * <p><b>反饿死触发（2026-09-18 线上 run 143 + 2026-09-20 R19）</b>：模型会一直挑专家、把轮次
     * 用满，于是在 {@code maxRounds} 处被护栏截停——{@code guardrail} 事件之后直接进 finalize，
     * <strong>作者从未作为节点被派发</strong>，交付物只能由 finalize 的兜底路径产生
     * （run 143 的轨迹就是 {@code ... → 54 guardrail → 55 finalize}，14 轮全给了专家）。
     * 因此不再等到最后一轮：只要<strong>还剩一轮余量</strong>（{@code turn >= maxRounds - 1}）
     * 或<strong>调用预算将尽</strong>（见 {@link #authorMustBeDispatched}）且作者还没跑过，就直接把
     * 作者派出去，让它在护栏截停前完成一次完整生成。留出余量还顺带保证作者之后仍有一次路由机会
     * 决定收尾。</p>
     *
     * <p>{@code lockedFinalAuthor != null} 表示作者已经跑过（锁与产出同一条状态更新写入），
     * 此时一律尊重模型决策，绝不重复派发作者。</p>
     *
     * <p><b>取证下限期间本条的第一条分支不可达</b>（2026-09-20，§5-W3）：下限生效时
     * {@link #routingWindow} 已把 {@code FINISH} 与作者一起移出闭集，因此 {@code target} 不可能等于
     * {@code FINISH}——模型说 FINISH 会被当成非法值走反馈重试，而不是在这里被改道到作者。</p>
     *
     * @param antiStarvation 本次决策是否已进入反饿死（决策开始时的窗口快照，见 {@link RoutingWindow}）
     */
    private String redirectedToFinalAuthor(String target, String lockedFinalAuthor, boolean antiStarvation) {
        if (finalAuthorName == null) {
            return target;
        }
        // 交稿即收尾（2026-09-18，线上 runs 148/149）：final author 写入产出时会把
        // final_author_locked 置位，此后**任何专家都不能再覆盖交付物**——继续派发专家没有任何收益，
        // 只会把轮次烧到 maxRounds，最后让一份已经写好的交付物被标成降级。
        // 实测轨迹（学员 run 149）：`35 model study_plan_author` 之后，
        // 36 route 又指回 exam_stats_expert，一直烧到 38 guardrail(maxRounds) → 39 finalize。
        // 因此锁一旦成立就直接收尾。
        if (lockedFinalAuthor != null) {
            return AgentGraphBuilder.FINISH_TARGET;
        }
        if (AgentGraphBuilder.FINISH_TARGET.equals(target)) {
            return finalAuthorName;
        }
        if (antiStarvation) {
            return finalAuthorName;
        }
        return target;
    }

    /**
     * 用户消息的稳定上下文部分：YAML instruction + 目标描述 + 当前输入与已知专家输出。
     * 这里出现的 {@code agentType} 只是目标描述（旧 analysisType 语义），不构成任何过滤。
     */
    private String userContext(OverAllState state) {
        StringBuilder context = new StringBuilder(definition.supervisor().instruction());
        context.append("\nagentType: ").append(definition.agentType());
        appendLine(context, "input", state.value(AgentGraphStateKeys.INPUT, ""));
        appendLine(context, "known_outputs", state.value(AgentGraphStateKeys.KNOWN_OUTPUTS, ""));
        return context.toString();
    }

    /**
     * 一次调用的提示词：system = YAML supervisor prompt + 渲染后的闭集；user = instruction 上下文，
     * 重试时再注入 {@code previousInvalidValue} 与闭集。任务指令文本留在用户消息里，不进 system。
     */
    private Prompt routingPrompt(Set<String> allowedNow,
                                 String userContext,
                                 String previousInvalidValue,
                                 String lockedFinalAuthor) {
        StringBuilder system = new StringBuilder(definition.supervisor().systemPrompt());
        system.append("\n\n").append(ALLOWED_TARGETS_LABEL).append(renderTargets(allowedNow));
        system.append("\n只返回一个 JSON 对象：{\"agent\":\"<target>\"}");

        StringBuilder user = new StringBuilder(userContext);
        if (lockedFinalAuthor != null) {
            user.append("\n").append(FINAL_AUTHOR_LOCKED).append(": 不得再次路由到 '")
                    .append(lockedFinalAuthor).append("'。");
        }
        if (previousInvalidValue != null) {
            user.append("\npreviousInvalidValue: ").append(previousInvalidValue);
            user.append("\n").append(ALLOWED_TARGETS_LABEL).append(renderTargets(allowedNow));
        }
        return new Prompt(List.of(new SystemMessage(system.toString()),
                new UserMessage(user.toString())));
    }

    private static String renderTargets(Set<String> allowed) {
        return "[" + String.join(", ", allowed) + "]";
    }

    private static void appendLine(StringBuilder target, String label, String value) {
        if (value != null && !value.isBlank()) {
            target.append('\n').append(label).append(": ").append(value);
        }
    }

    /**
     * 解析回复里<strong>最后一个</strong>平衡的 {@code {…}} 对象中的 {@code "agent"} 字段；
     * 没有闭合对象、对象不结束于回复尾部、或顶层没有该字段时返回 {@code null}
     * （按非法值重试，不抛错）。
     *
     * <p>三条规则合起来才封住“提及劫持”：</p>
     * <ol>
     *   <li>取最右的平衡对象——推理文本里<em>先</em>提到的目标不再算数；</li>
     *   <li>该对象必须（去掉 markdown 围栏与空白后）结束在回复末尾——否则回复真正的结论其实是一段
     *       <em>未闭合</em>的 JSON（例如 {@code … {"agent":"author"} 然后 {"agent":"expert_a" 被截断}），
     *       此时应判非法并重试，而不是回退到那句半截提及；</li>
     *   <li>字段必须位于对象<strong>顶层</strong>，且字符串字面量内部的
     *       {@code \"agent\":\"x\"} 不参与匹配（例如
     *       {@code {"reason":"he said \"agent\":\"author\"","agent":"expert_a"}} 仍应取 {@code expert_a}）。</li>
     * </ol>
     */
    private static String parseAgent(String outputText) {
        String block = lastBalancedObject(outputText);
        return block == null ? null : topLevelAgentValue(block);
    }

    /**
     * 返回文本中最后一个平衡、且<strong>结束于回复尾部</strong>的 {@code {…}} 子串（含首尾花括号）。
     *
     * <p>单次左到右扫描：记录最近一个深度归零的区块。字符串字面量（含 {@code \"} 转义）内部的
     * 花括号被跳过；未闭合的尾部区块被忽略。若该区块之后还剩下非空、非围栏的内容，说明它不是
     * 模型的结论，返回 {@code null}。</p>
     */
    private static String lastBalancedObject(String text) {
        int depth = 0;
        int start = -1;
        int lastStart = -1;
        int lastEnd = -1;
        boolean inString = false;
        boolean escaped = false;
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (inString) {
                if (escaped) {
                    escaped = false;
                }
                else if (current == '\\') {
                    escaped = true;
                }
                else if (current == '"') {
                    inString = false;
                }
                continue;
            }
            if (current == '"') {
                inString = true;
            }
            else if (current == '{') {
                if (depth == 0) {
                    start = index;
                }
                depth++;
            }
            else if (current == '}' && depth > 0) {
                depth--;
                if (depth == 0) {
                    lastStart = start;
                    lastEnd = index;
                }
            }
        }
        if (lastStart < 0 || !isReplyTail(text.substring(lastEnd + 1))) {
            return null;
        }
        return text.substring(lastStart, lastEnd + 1);
    }

    /** 结论之后只允许空白或 markdown 代码围栏。 */
    private static boolean isReplyTail(String tail) {
        return tail.replace("`", "").trim().isEmpty();
    }

    /**
     * 取对象<strong>顶层</strong> {@code "agent"} 字段的字符串值（已去转义）；不存在时返回 {@code null}。
     *
     * <p>只看深度 1 的键，因此嵌套对象里的同名键、以及字符串值里的转义提及都不会被误当成结论。</p>
     */
    private static String topLevelAgentValue(String block) {
        int depth = 0;
        for (int index = 0; index < block.length(); index++) {
            char current = block.charAt(index);
            if (current == '"') {
                int end = stringEnd(block, index);
                if (end < 0) {
                    return null;
                }
                if (depth == 1 && "agent".equals(unescape(block.substring(index + 1, end)))) {
                    return valueAfterColon(block, end + 1);
                }
                index = end;
                continue;
            }
            if (current == '{') {
                depth++;
            }
            else if (current == '}') {
                depth--;
            }
        }
        return null;
    }

    /** 从一个键的闭合引号之后读取 {@code : "value"}；形状不符时返回 {@code null}。 */
    private static String valueAfterColon(String block, int from) {
        int index = skipWhitespace(block, from);
        if (index >= block.length() || block.charAt(index) != ':') {
            return null;
        }
        index = skipWhitespace(block, index + 1);
        if (index >= block.length() || block.charAt(index) != '"') {
            return null;
        }
        int end = stringEnd(block, index);
        return end < 0 ? null : unescape(block.substring(index + 1, end));
    }

    private static int skipWhitespace(String text, int from) {
        int index = from;
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    /** {@code index} 指向开引号；返回闭引号下标（正确处理 {@code \"} 转义），未闭合返回 -1。 */
    private static int stringEnd(String text, int index) {
        boolean escaped = false;
        for (int cursor = index + 1; cursor < text.length(); cursor++) {
            char current = text.charAt(cursor);
            if (escaped) {
                escaped = false;
            }
            else if (current == '\\') {
                escaped = true;
            }
            else if (current == '"') {
                return cursor;
            }
        }
        return -1;
    }

    private static String unescape(String raw) {
        return raw.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static String outputText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    /**
     * 诊断/反馈片段：先按 {@link RoleAgentSensitiveDataPolicy#redactModelText} 脱敏，再压平空白并
     * 截断到 {@link #EXCERPT_CHARS}。绝不返回未脱敏的原文；空输出用显式占位符表示，
     * 避免异常信息里出现“last model output”后面什么都没有的歧义。
     */
    private static String excerpt(String text) {
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text)
                .replaceAll("\\s+", " ")
                .trim();
        if (redacted.isEmpty()) {
            return "<empty>";
        }
        return redacted.length() <= EXCERPT_CHARS ? redacted : redacted.substring(0, EXCERPT_CHARS);
    }
}
