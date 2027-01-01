package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.agent.flow.node.TransparentNode;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import org.springframework.ai.tool.ToolCallback;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * 按 {@link AgentGraphDefinition} 生成固定的 Supervisor 拓扑（设计 §6.1）：
 *
 * <pre>
 * START -&gt; transparent -&gt; supervisor -&gt;(条件边) {专家..., FINISH -&gt; finalize}
 * 专家 -&gt; ReactAgent: AgentLlmNode &lt;-&gt; AgentToolNode -&gt; supervisor（强制回边）
 * finalize -&gt; END
 * </pre>
 *
 * <p>节点、合法目标与工具白名单全部来自 YAML：Java 侧不出现 graphId、专家名或固定专家顺序。
 * {@code FINISH} 只被映射到 {@code finalize} 节点。条件边唯一的实现是
 * {@link TracedSupervisorEdgeAction}——M1 的占位路由器已被删除，不存在两套路由器并存。</p>
 *
 * <p>每次运行都重新构建并编译一次图，因为轨迹收集器是<em>每次运行</em>的对象、
 * 被节点动作与边动作闭包捕获。</p>
 */
public final class AgentGraphBuilder {

    /** 透明入口节点名。 */
    public static final String TRANSPARENT_NODE = "transparent";

    /** Supervisor 节点名。 */
    public static final String SUPERVISOR_NODE = "supervisor";

    /** finalize 节点名。 */
    public static final String FINALIZE_NODE = "finalize";

    /** 终止目标。 */
    public static final String FINISH_TARGET = "FINISH";

    /**
     * §7.2 缺省值的<strong>唯一来源</strong>：{@code AiAgentProperties.Graph} 自己的字段初始化器。
     *
     * <p>这里不再写第二份 {@code 8}/{@code 8000}：改配置类缺省值时，直接构造
     * {@link AgentGraphBuilder} 的测试与 {@link AgentGraphRegistry} 的回落值会一起跟着变，
     * 不会出现“配置改了、builder 还留着一个旧数字”的静默漂移。</p>
     */
    private static final AiAgentProperties.Graph DEFAULT_GRAPH_PROPERTIES = new AiAgentProperties.Graph();

    private final AgentGraphDefinition definition;
    private final TracedChatModel chatModel;
    private final AgentTrajectoryRecorder recorder;
    private final GraphExpertFactory expertFactory;
    private GraphToolCallbackFactory.GraphToolContext graphToolContext;
    private GraphToolCallbackFactory graphToolCallbackFactory;
    private int messageWindow = DEFAULT_GRAPH_PROPERTIES.getMessageWindow();
    private int maxPromptTokens = DEFAULT_GRAPH_PROPERTIES.getMaxPromptTokens();
    private AiAgentProperties.Graph.ModelTiering modelTiering;
    private FinopsModelTierRouter finopsModelTierRouter;

    /** §12.1 的运行预算；{@code null} 表示用同步缺省。 */
    private Duration deadline;

    /**
     * 本次运行的护栏执行器（§12.1 三条护栏 + 预算出口）。
     *
     * <p>由 {@link #build()} 创建：同一个实例被 Supervisor 节点、条件边、全部专家节点与
     * 工具回调<strong>共享</strong>，因此护栏状态在一次运行里只有一份，且并行分支不可能
     * 各自越过同一条上限。</p>
     */
    private AgentGraphGuardrail guardrail;

    public AgentGraphBuilder(AgentGraphDefinition definition,
                             TracedChatModel chatModel,
                             AgentTrajectoryRecorder recorder) {
        this.definition = Objects.requireNonNull(definition, "definition");
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.expertFactory = new GraphExpertFactory(chatModel);
    }

    /**
     * 注入本次运行的服务端工具边界（身份 Scope + 角色卡白名单 + 轨迹收集器）。
     *
     * <p>Task 7 的专家节点用它构造 {@code tools(...)} 回调；Task 4 的“解析了学生 Scope 却丢掉”
     * 由此闭合。</p>
     */
    public AgentGraphBuilder withGraphToolContext(GraphToolCallbackFactory.GraphToolContext context) {
        this.graphToolContext = context;
        return this;
    }

    /** 图链路工具授权的唯一入口；为 {@code null} 时专家节点不注册任何工具。 */
    public AgentGraphBuilder withGraphToolCallbackFactory(GraphToolCallbackFactory factory) {
        this.graphToolCallbackFactory = factory;
        return this;
    }

    /**
     * 注入 §7.2 的上下文预算：{@code message-window} 与 {@code max-prompt-tokens}。
     *
     * <p>由 {@code AgentGraphRegistry} 从 {@code AiAgentProperties.Graph} 传入，是这两个配置键在
     * 图链路上的<strong>唯一读取点</strong>；非正数在<em>建图期</em>就被拒绝（与
     * {@link GraphExpertFactory#validateBudget} 同一份契约），避免“配置写 0 就静默丢掉全部上下文”。</p>
     */
    public AgentGraphBuilder withContextBudget(int messageWindow, int maxPromptTokens) {
        GraphExpertFactory.validateBudget(messageWindow, maxPromptTokens);
        this.messageWindow = messageWindow;
        this.maxPromptTokens = maxPromptTokens;
        return this;
    }

    /**
     * 注入本次运行的 deadline 预算（设计 §12.1）。
     *
     * <p>它决定每次模型调用的 timeout：{@code min(25s, 剩余预算 × 0.6)}。由
     * {@code AgentGraphRegistry} 从 {@code AiAgentProperties.Graph.syncMaxExecutionMillis}
     * 传入；不调用时按同步缺省 {@link AgentGraphRunContext#SYNC_DEADLINE}（40 秒）建预算，
     * 与 {@link AgentGraphBuilder} 的其他缺省值同一策略：缺省实例写在配置类/运行上下文里，
     * 这里不再抄第二份数字。</p>
     */
    public AgentGraphBuilder withDeadline(Duration deadline) {
        if (deadline != null && (deadline.isZero() || deadline.isNegative())) {
            throw new IllegalArgumentException("图运行 deadline 必须为正数，实际为 " + deadline);
        }
        this.deadline = deadline;
        return this;
    }

    /** SPEC-04 FR-04-08：注入节点级模型分层配置（仅作用于 Supervisor 路由节点，绝不切换供应商）。 */
    public AgentGraphBuilder withModelTiering(AiAgentProperties.Graph.ModelTiering modelTiering) {
        this.modelTiering = modelTiering;
        return this;
    }

    /** R1 AI FinOps：可选注入分级模型路由器（未显式传时自动感知当前激活的 Spring Bean）。 */
    public AgentGraphBuilder withFinopsModelTierRouter(FinopsModelTierRouter finopsModelTierRouter) {
        this.finopsModelTierRouter = finopsModelTierRouter;
        return this;
    }

    /** 编译本图；坏拓扑在这里就失败，不会留到运行时。 */
    public CompiledGraph build() throws GraphStateException {
        Duration budget = deadline == null ? AgentGraphRunContext.SYNC_DEADLINE : deadline;
        AgentGraphRunContext runContext = runContextFor(budget);
        recorder.useRunContext(runContext);
        this.guardrail = AgentGraphGuardrail.of(definition, recorder);
        // 注意：护栏**不**绑定到共享的 TracedChatModel 上（那会让并发运行互相覆盖，
        // Task 15 的 4-worker 执行器正是这种场景）。它随每次调用的 AgentModelCallScope
        // 传递，因此天然是 per-run 的，模型 Bean 保持无状态。

        List<AgentGraphDefinition.Expert> experts = definition.experts();
        List<String> outputKeys = experts.stream().map(AgentGraphDefinition.Expert::outputKey).toList();
        KeyStrategyFactory keyStrategies = AgentGraphStateFactory.keyStrategies(outputKeys);

        StateGraph graph = new StateGraph(definition.graphId(), keyStrategies);
        graph.addNode(TRANSPARENT_NODE, AsyncNodeAction.node_async(new TransparentNode()));
        graph.addNode(SUPERVISOR_NODE, supervisorNode());
        for (AgentGraphDefinition.Expert expert : experts) {
            GraphExpertFactory.ExpertNode node = createExpert(expert);
            graph.addNode(node.name(), node.action());
        }
        graph.addNode(FINALIZE_NODE, finalizeNode(finalAuthor()));

        graph.addEdge(StateGraph.START, TRANSPARENT_NODE);
        graph.addEdge(TRANSPARENT_NODE, SUPERVISOR_NODE);
        FinopsModelTierRouter effectiveRouter = this.finopsModelTierRouter != null
                ? this.finopsModelTierRouter
                : FinopsModelTierRouter.currentActive();
        String routerModel = new AgentModelTieringPolicy().resolveModelName(
                chatModel.getModelName(), chatModel.getBaseUrl(), modelTiering, definition.roleCode(),
                AgentModelTieringPolicy.NodeRole.ROUTER, effectiveRouter);
        String routerOverride = Objects.equals(routerModel, chatModel.getModelName()) ? null : routerModel;
        graph.addConditionalEdges(SUPERVISOR_NODE,
                new TracedSupervisorEdgeAction(definition, chatModel, recorder, guardrail, routerOverride),
                targetMapping());
        for (AgentGraphDefinition.Expert expert : experts) {
            graph.addEdge(expert.name(), SUPERVISOR_NODE);
        }
        graph.addEdge(FINALIZE_NODE, StateGraph.END);
        return graph.compile();
    }

    /**
     * 本次运行的护栏执行器；{@link #build()} 之后才可用。
     *
     * <p>{@link AgentGraphRegistry} 用它把“是否触发、哪一条、原因是什么、降级交付物是什么”
     * 读进结果对象，因此护栏状态只有一个权威来源。</p>
     */
    public AgentGraphGuardrail guardrail() {
        if (guardrail == null) {
            throw new IllegalStateException("护栏在 build() 之后才存在");
        }
        return guardrail;
    }

    /**
     * 建专家节点：先对本卡片声明的工具过 Task 6 的四道门，再把<strong>返回的回调列表</strong>
     * 交给 {@link GraphExpertFactory} 注册进 {@code ReactAgent.builder().tools(...)}。
     *
     * <p>门 1 的白名单就是 YAML 里这张卡片的 {@code tools}，由 {@code callbacks(...)} 绑定成
     * 该卡片专属的生效上下文；运行级身份（scope/roleCode/recorder）保持不变。没有 factory 或
     * 没有身份上下文时回调列表为空：专家照常建图，但模型一个工具都看不到。</p>
     */
    private GraphExpertFactory.ExpertNode createExpert(AgentGraphDefinition.Expert expert) {
        List<ToolCallback> callbacks = expertToolCallbacks(expert);
        return expertFactory.create(definition, expert, recorder, guardrail, callbacks,
                messageWindow, maxPromptTokens);
    }

    /**
     * 本卡片声明的工具回调，交给 {@link #createExpert} → {@code ReactAgent.builder().tools(...)}。
     *
     * <p>final author 按设计无工具，返回空列表而不触发任何门。服务端工具边界未装配
     * （没有 factory 或没有已解析身份上下文）时同样返回空列表——本方法自身保证安全，
     * 不依赖调用方先做判空。</p>
     */
    public List<ToolCallback> expertToolCallbacks(AgentGraphDefinition.Expert expert) {
        Objects.requireNonNull(expert, "expert");
        if (graphToolCallbackFactory == null || graphToolContext == null) {
            return List.of();
        }
        if (expert.finalAuthor() || expert.tools().isEmpty()) {
            return List.of();
        }
        return graphToolCallbackFactory.callbacks(graphToolContext, expert.tools());
    }

    /** 合法目标 -> 实际节点名；只有 FINISH 是别名，专家原名直达。 */
    private Map<String, String> targetMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        for (String target : definition.supervisor().allowedTargets()) {
            mapping.put(target, FINISH_TARGET.equals(target) ? FINALIZE_NODE : target);
        }
        return mapping;
    }

    /**
     * Supervisor 节点：<strong>轮次护栏的唯一检查点</strong>，并在通过后推进轮次。
     *
     * <p>{@code maxRounds} 在这里判定（{@code turn >= maxRounds}），因此“已跑满上限”时
     * 第 N+1 轮根本不会开始、不会产生任何模型调用。模型调用护栏与 token 护栏由条件边在
     * <em>每一次</em>路由调用之前检查（一次进入最多 3 次非法重试，必须逐个计数）。</p>
     *
     * <p>{@code turn} 同时写进轨迹 recorder，因此这一轮的 {@code route}/{@code model}/{@code tool}
     * 事件都带同一个 §11.2 要求的 {@code turn}。</p>
     */
    private AsyncNodeAction supervisorNode() {
        return state -> {
            Map<String, Object> update = guardrail.checkBeforeRouteStep(SUPERVISOR_NODE);
            if (guardrail.tripped().isEmpty()) {
                int turn = state.value(AgentGraphStateKeys.TURN, 0) + 1;
                recorder.beginTurn(turn);
                recorder.useOutputKey("");
            }
            // New Minor 1：状态通道里的两个运行计数由节点更新写回（值读自护栏，唯一真相来源）。
            update.putAll(guardrail.stateCounters());
            return CompletableFuture.completedFuture(update);
        };
    }

    /**
     * finalize 只读取 {@code final_author_key} 指向的交付物，绝不从 messages 猜最后一条。
     *
     * <p>交付物的组装只可能是三种形态之一，每种都<strong>非空且写明原因</strong>（设计 §12.2）：</p>
     * <ol>
     *   <li>没有触发护栏 → 作者原文；</li>
     *   <li>触发了护栏、但作者<strong>已经</strong>产出 → 带标注的降级通知在前，作者原文
     *       一字不改在后（{@link AgentGraphGuardrail#postDeliveryNotice(String)}）；
     *       绝不替换已产出的文本；</li>
     *   <li>触发了护栏、作者还没产出 → {@link AgentGraphGuardrail#delivery()} 的完整降级文案。</li>
     * </ol>
     *
     * <p><b>“交付物文本”与“运行状态”是两件事</b>（Important 2）：形态 2/3 都会把交付物换成
     * 带标注的文本，因此<em>不能</em>再用“交付物是否为空”判断状态——那会把“作者什么都没写”
     * 报成 {@code completed}。这里在替换之前先让护栏记下
     * {@link AgentGraphGuardrail#noteDeliveryMissing()}，状态判定由
     * {@code AgentGraphRegistry.assemble} 依据“护栏触发 / 归类失败 / 交付物缺失”三者决定，
     * 于是 {@code incomplete} 仍然可达。</p>
     */
    private AsyncNodeAction finalizeNode(AgentGraphDefinition.Expert finalAuthor) {
        String finalAuthorKey = finalAuthor.outputKey();
        AgentModelCallScope scope = new AgentModelCallScope(definition.graphId(), definition.roleCode(),
                finalAuthor.name(), AgentTrajectoryEvent.FINALIZE, recorder, guardrail);
        return state -> {
            String delivery = state.value(finalAuthorKey, "");
            String tripped = guardrail.tripped();
            boolean produced = !delivery.isBlank();
            if (!produced) {
                guardrail.noteDeliveryMissing();
                delivery = tripped.isEmpty()
                        ? AgentGraphGuardrail.noDeliveryNotice()
                        : guardrail.delivery();
            }
            else if (!tripped.isEmpty()) {
                delivery = AgentGraphResult.DEGRADE_LABEL + AgentGraphGuardrail.postDeliveryNotice(tripped)
                        + System.lineSeparator() + delivery;
            }
            // §13.1：把最终交付物原文交给护栏保存，供"图在 finalize 之后仍崩掉"的出口组合使用。
            //
            // 2026-09-18 修正（线上 run 89 的假阳性）：这里**只在作者真的产出过内容时**才记，
            // 绝不把兜底文案当成作者产出。此前无条件调用会把上面刚设好的 deliveryMissing
            // 清回 false，于是 assemble 读到"作者产出过"，一次"作者空白"的运行被报成 completed
            // 并以 status=SUCCEEDED / degraded=0 落库，真实失败被伪装成成功。
            if (produced) {
                guardrail.noteDelivered(delivery);
            }
            recorder.useOutputKey(finalAuthorKey);
            AgentTrajectoryEvent event = chatModel.recordFinalize(scope, delivery);
            Map<String, Object> update = new LinkedHashMap<>();
            // finalize 是锁的第二道保险：走到这里，final_author_key 与 locked 必须一起成立。
            update.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, true);
            update.put(AgentGraphStateKeys.FINAL_AUTHOR_KEY, finalAuthorKey);
            // finalize 是交付物的<strong>唯一固化点</strong>：它把最终文本写回
            // final_author_key 指向的 output key。这样结果装配读到的键与轨迹里 finalize
            // 事件记录的内容永远是同一份文本（否则框架不会把专家的产出汇进父级状态，
            // 结果就会拿到空交付物）。
            update.put(finalAuthorKey, delivery);
            // 终点把 token/调用计数也固化一次：状态通道因此始终带有本次运行的真实计数
            // （缺失会让“护栏读一个恒为 0 的键”那个缺口重新出现）。
            update.putAll(guardrail.stateCounters());
            update.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, List.of(event));
            if (!tripped.isEmpty()) {
                // 终点把护栏名与原因一并落进状态通道，供结果装配与后续落库读取。
                update.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, tripped);
                update.put(AgentGraphStateKeys.GUARDRAIL_STATE, guardrail.state());
            }
            return CompletableFuture.completedFuture(update);
        };
    }

    private AgentGraphDefinition.Expert finalAuthor() {
        return definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "图 " + definition.graphId() + " 没有 final author（validator 本应拒绝该定义）"));
    }

    /**
     * 建本次运行的预算上下文，并为 final author 划出专属预留（设计 §12.1）。
     *
     * <p>预留取自 {@code guardrails.finalAuthorReserveMillis}（未配置时用
     * {@link AgentGraphDefinition.Guardrails#DEFAULT_FINAL_AUTHOR_RESERVE_MILLIS}）。
     * 之所以在这里划：图定义知道谁是 final author，而预算是 per-run 的，
     * 两者只在建图这一刻同时可见。</p>
     *
     * <p><b>预留不小于整份预算时不划</b>：那种配置会让专家永远算不出可用额度（图一步都跑不动），
     * 属于坏配置。这里选择"忽略预留、按无预留跑"而不是抛异常，因为测试脚手架与嵌入式装配常用
     * 很短的预算（例如 2 秒），生产四张图则都显式配置 30 秒
     * （{@code agent-graphs.yml:154 / :262 / :373 / :474} 的 {@code finalAuthorReserveMillis: 30000}）
     * 且同步预算 40 秒（{@code application.yml:99} 的 {@code sync-max-execution-millis: 40000}），
     * 不会走到这一支。生产配置由 {@code RoleCardConfigTest} 的契约断言兜住。</p>
     */
    private AgentGraphRunContext runContextFor(Duration budget) {
        long reserveMillis = definition.guardrails() == null
                ? 0L
                : definition.guardrails().effectiveFinalAuthorReserveMillis(budget.toMillis());
        if (reserveMillis <= 0 || reserveMillis >= budget.toMillis()) {
            return AgentGraphRunContext.of(budget);
        }
        return AgentGraphRunContext.withFinalAuthorReserve(
                budget, finalAuthor().name(), Duration.ofMillis(reserveMillis));
    }
}
