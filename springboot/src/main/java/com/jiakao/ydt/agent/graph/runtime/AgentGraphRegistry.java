package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 生产图注册表：启动期读取并 fail-fast 校验 {@code classpath:agent-graphs.yml}，
 * 之后按 graphId 查询、编译并运行对应图。
 *
 * <p><b>§5.2 的落点</b>：这个类是生产 Bean，构造函数里就调用
 * {@link AgentGraphConfigurationLoader#load()} 与
 * {@link AgentGraphConfigurationValidator#validate(List)}。因此坏 YAML（未知键、camelCase
 * 角色卡键、无 FINISH、final author 数量不为 1、未注册工具、开关映射缺失……）会让
 * <em>应用启动失败</em>，而不是等到运行时才跳过或降级。</p>
 *
 * <p>YAML 位置默认是 classpath 资源；测试可用名为
 * {@value #YAML_RESOURCE_BEAN} 的 {@link Resource} Bean 覆盖（与
 * {@code GraphTestContext} 的同一 Bean 名对齐），生产环境没有该 Bean 时走默认路径。</p>
 *
 * <p><b>Minor 8（类体积）</b>：本类已经承担了四件事——YAML 加载/校验、身份与范围、图的编译与运行、
 * 以及 §12.2 的降级映射。下一步自然的拆分点是<strong>把降级映射整块搬到一个专门的
 * {@code AgentGraphDegradeMapper}</strong>（{@code classify}/{@code explicitDegradeDelivery}/
 * {@code failureOfType}/{@code appendFinalizeEvent}/{@code assemble} 这几组静态方法自成一体，
 * 只依赖 recorder + guardrail + 图定义），本类只保留“装配 + 委托”。本轮<em>不做</em>结构性重排，
 * 以免把行为修正与搬迁混在同一个 diff 里（Task 11 落结果装配时可以顺手完成）。</p>
 */
@Component
public class AgentGraphRegistry {

    /** 可选的图 YAML 资源覆盖点；生产缺省为 {@code classpath:agent-graphs.yml}。 */
    public static final String YAML_RESOURCE_BEAN = "agentGraphYamlResource";

    /** cause 链遍历的深度上限：坏掉的异常链不得把降级路径拖进死循环（fix round 2）。 */
    private static final int CAUSE_CHAIN_LIMIT = 16;

    private final Map<String, AgentGraphDefinition> definitions;
    private final String contractVersion;
    private final Map<String, List<String>> sharedContracts;
    private final TracedChatModel chatModel;
    private final StudentAgentScopeResolver studentScopeResolver;
    private final AgentScopeResolver agentScopeResolver;
    private final GraphToolCallbackFactory graphToolCallbackFactory;
    private final AiAgentProperties.Graph graphProperties;

    /**
     * 本实例的整份预算覆盖值；{@code null} 表示按配置使用同步/异步缺省。
     *
     * <p><b>不可变</b>（Task 11 关闭 Task 9 遗留项）：{@link #withDeadline} 返回<em>新的</em>
     * registry 实例，而不是改写共享 Bean 的字段。生产路径（{@code AgentGraphExecutionService}）
     * 更是把每次运行的 deadline 作为参数传进 {@link #runTraced}，因此并发运行之间不存在任何
     * 共享可变状态；“一次运行覆盖整份预算”只剩测试/诊断缝。</p>
     */
    private final Duration deadlineOverride;

    /**
     * 生产装配：真实工具 Bean 的只读名称 + 既有 AI 开关，交给 validator；
     * 图的模型必须解析到唯一的 {@link TracedChatModel}。
     *
     * <p>{@link GraphToolCallbackFactory} 与 {@link AgentScopeResolver} 共同构成图链路的工具边界：
     * 注册表把服务端解析出的身份 Scope 与角色卡白名单交给工厂，由它构造专家节点的工具回调
     * （Task 7 使用）。Task 4 遗留的“解析了 StudentScope 却没传下去”在这里修正。</p>
     *
     * <p>这两个协作者用 {@link ObjectProvider} 注入：它们是可选增强，缺省时注册表仍能加载与校验图
     * （只是不注册任何工具回调、角色范围退化为身份占位），因此既有的最小上下文测试不必新增 Bean。
     * 生产上下文里两个 Bean 都存在，角色图范围一定由 {@code AgentScopeResolver} 解析。</p>
     */
    @Autowired
    public AgentGraphRegistry(@Qualifier(AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN) ChatModel chatModel,
                             DrivingAgentToolRegistry drivingAgentTools,
                             RoleAgentToolRegistry roleAgentTools,
                             AiAgentProperties properties,
                             StudentAgentScopeResolver studentScopeResolver,
                             ObjectProvider<AgentScopeResolver> agentScopeResolver,
                             ObjectProvider<GraphToolCallbackFactory> graphToolCallbackFactory,
                             @Qualifier(YAML_RESOURCE_BEAN) ObjectProvider<Resource> graphYaml) {
        this(loaderFor(graphYaml),
                new AgentGraphConfigurationValidator(
                        drivingAgentTools.names(),
                        roleAgentTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                chatModel,
                studentScopeResolver,
                agentScopeResolver == null ? null : agentScopeResolver.getIfAvailable(),
                graphToolCallbackFactory == null ? null : graphToolCallbackFactory.getIfAvailable(),
                properties == null ? null : properties.getGraph());
    }

    /**
     * 测试/嵌入式装配缝：允许替换 YAML 资源与 validator，加载与校验语义完全一致。
     */
    public AgentGraphRegistry(AgentGraphConfigurationLoader loader,
                              AgentGraphConfigurationValidator validator,
                              ChatModel chatModel) {
        this(loader, validator, chatModel, new StudentAgentScopeResolver(), null, null, null);
    }

    public AgentGraphRegistry(AgentGraphConfigurationLoader loader,
                              AgentGraphConfigurationValidator validator,
                              ChatModel chatModel,
                              StudentAgentScopeResolver studentScopeResolver) {
        this(loader, validator, chatModel, studentScopeResolver, null, null, null);
    }

    public AgentGraphRegistry(AgentGraphConfigurationLoader loader,
                              AgentGraphConfigurationValidator validator,
                              ChatModel chatModel,
                              StudentAgentScopeResolver studentScopeResolver,
                              AgentScopeResolver agentScopeResolver,
                              GraphToolCallbackFactory graphToolCallbackFactory) {
        this(loader, validator, chatModel, studentScopeResolver, agentScopeResolver,
                graphToolCallbackFactory, null);
    }

    /**
     * 完整装配缝：{@code graphProperties} 提供 §7.2 的 {@code message-window} 与
     * {@code max-prompt-tokens}，为 {@code null} 时回落到设计缺省（8 / 8000）。
     */
    public AgentGraphRegistry(AgentGraphConfigurationLoader loader,
                              AgentGraphConfigurationValidator validator,
                              ChatModel chatModel,
                              StudentAgentScopeResolver studentScopeResolver,
                              AgentScopeResolver agentScopeResolver,
                              GraphToolCallbackFactory graphToolCallbackFactory,
                              AiAgentProperties.Graph graphProperties) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(validator, "validator");
        this.chatModel = requireTracedChatModel(chatModel);
        this.studentScopeResolver = Objects.requireNonNull(studentScopeResolver, "studentScopeResolver");
        this.agentScopeResolver = agentScopeResolver;
        this.graphToolCallbackFactory = graphToolCallbackFactory;
        // 缺省回落是“配置类自己的缺省实例”，不是本类里另写一份 8/8000：
        // 配置类改缺省值时，图链路的缺省行为自动跟随。
        this.graphProperties = graphProperties == null ? new AiAgentProperties.Graph() : graphProperties;

        AgentGraphConfigurationLoader.LoadedGraphRegistry loadedRegistry = loader.loadRegistry();
        List<AgentGraphDefinition> loaded = loadedRegistry.graphs();
        validator.validate(loaded);
        Map<String, AgentGraphDefinition> byId = new LinkedHashMap<>();
        for (AgentGraphDefinition definition : loaded) {
            AgentGraphDefinition previous = byId.put(definition.graphId(), definition);
            if (previous != null) {
                throw new IllegalStateException("agent-graphs.yml 校验失败: graphId 重复 " + definition.graphId());
            }
        }
        this.definitions = Collections.unmodifiableMap(byId);
        this.contractVersion = loadedRegistry.contractVersion();
        this.sharedContracts = loadedRegistry.sharedContracts() == null
                ? Map.of() : loadedRegistry.sharedContracts();
        this.deadlineOverride = null;
    }

    /**
     * {@link #withDeadline} 的私有拷贝构造器：定义、装配与配置全部共享，只有预算覆盖值不同。
     *
     * <p>它让“覆盖本次运行的整份预算”变成<strong>不可变</strong>行为：共享 Bean 的字段永不改写，
     * 因此并发运行不可能互相覆盖（Task 9 遗留项）。</p>
     */
    private AgentGraphRegistry(AgentGraphRegistry source, Duration deadlineOverride) {
        this.definitions = source.definitions;
        this.contractVersion = source.contractVersion;
        this.sharedContracts = source.sharedContracts;
        this.chatModel = source.chatModel;
        this.studentScopeResolver = source.studentScopeResolver;
        this.agentScopeResolver = source.agentScopeResolver;
        this.graphToolCallbackFactory = source.graphToolCallbackFactory;
        this.graphProperties = source.graphProperties;
        this.deadlineOverride = deadlineOverride;
    }

    /** 已注册的图 ID（不可变，顺序与 YAML 一致）。 */
    public Set<String> ids() {
        return definitions.keySet();
    }

    /** YAML 顶层契约版本（例如 {@code "v1"}），未配置时返回 {@code null}。 */
    public String contractVersion() {
        return contractVersion;
    }

    /** YAML {@code shared_contracts.writing} 共享写作契约（单一来源，绝不在 Java 复制）。 */
    public List<String> sharedWritingContract() {
        return sharedContracts.getOrDefault("writing", List.of());
    }

    /**
     * §7.2 的 {@code ai.agent.graph.message-window} 读取点。
     *
     * <p>生产值来自 {@code AiAgentProperties.Graph}（由 Spring Boot 严格绑定 {@code application.yml}）；
     * 测试/嵌入式装配没有 properties 时回落到<strong>配置类自己的缺省实例</strong>，本类不再另写数字。
     * 非正数会导致建图失败而不是静默丢上下文。</p>
     */
    public int messageWindow() {
        return graphProperties.getMessageWindow();
    }

    /**
     * §7.2 的 {@code ai.agent.graph.max-prompt-tokens} 读取点；缺省值同样来自配置类。
     */
    public int maxPromptTokens() {
        return graphProperties.getMaxPromptTokens();
    }

    /**
     * 运行一张图：服务端身份校验 -> 初始状态 -> 编译并执行 -> 结果装配。
     *
     * <p><b>边界错误不在这里降级</b>：请求校验、授权、限流、队列已满与跨属主访问仍保持原有
     * 错误契约（{@link IllegalArgumentException}/{@link ScopeUnavailableException} 等直接冒泡）。
     * 本方法只把<em>运行内</em>的护栏触发、provider 失败、预算耗尽与 final author 失败
     * 映射成显式的 {@code DEGRADED} 结果（设计 §12.2）。</p>
     *
     * <p><b>编译失败同样不降级</b>：坏拓扑在 {@link AgentGraphBuilder#build()} 就
     * {@link IllegalStateException}（且生产 YAML 早已在启动期被 validator 拒绝）。
     * 那是配置/代码缺陷，应当响亮失败，绝不能被降级掩成一次“正常返回”。</p>
     *
     * <p>护栏、provider 失败与超时都<strong>正常返回</strong>（绝不 500），且这条路径上没有任何
     * 指向旧 {@code Planner}/{@code Executor}/{@code Replanner} 的依赖——图链路没有它们的引用，
     * 因此不可能“悄悄回退”（不变式 §13.1）。</p>
     *
     * <p><b>服务端知识输入是必填参数</b>（Task 15 裁定）：学生图的知识专家必须拿到服务端科目，
     * 否则 {@code KNOWLEDGE_SEARCH} 会带着 {@code null} 科目进工具并失败（Task 11 修掉的致命失败
     * 模式）。服务端知识输入的唯一生产者是 {@code AgentGraphExecutionService}；嵌入/测试装配要声明
     * "本次运行没有服务端知识通道"时必须显式写 {@link GraphToolCallbackFactory.KnowledgeInputs#NONE}，
     * 缺口不再有任何"少写一个参数"的绕过路径。</p>
     *
     * @param graphId        已注册的图 ID
     * @param user           登录主体（学生图只接受学生本人；其他角色图要求角色码一致）
     * @param input          规范化后的任务文本
     * @param knowledgeInputs <strong>服务端</strong>知识输入（科目 + 检索词）；没有服务端知识通道的
     *                       嵌入/测试装配必须显式写
     *                       {@link GraphToolCallbackFactory.KnowledgeInputs#NONE}
     */
    public AgentGraphResult run(String graphId, SecurityUser user, String input,
                                GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs) {
        return runTraced(graphId, user, input, syncDeadline(), knowledgeInputs, 0L, "", null, null).result();
    }

    /**
     * 无服务端知识输入的嵌入/测试形状（Task 4 的旧签名）。
     *
     * <p><b>已弃用</b>（Task 15 fix round 1，Minor 5）：它没有服务端知识通道，学生图的知识专家会拿到
     * {@code null} 科目并失败，因此生产路径一律走
     * {@link #run(String, SecurityUser, String, GraphToolCallbackFactory.KnowledgeInputs)}。</p>
     *
     * <p>异步入口<strong>没有</strong>这个形状：{@link #runAsync} 强制要求知识输入，因此 Task 16
     * 不可能把异步入口接到一个丢掉服务端科目的重载上（那正是本项裁定要消除的风险）。</p>
     *
     * @deprecated 嵌入/测试装配请显式传
     *             {@link GraphToolCallbackFactory.KnowledgeInputs#NONE}
     */
    @Deprecated
    public AgentGraphResult run(String graphId, SecurityUser user, String input) {
        return run(graphId, user, input, GraphToolCallbackFactory.KnowledgeInputs.NONE);
    }

    /**
     * 用<strong>较长的异步预算</strong>运行一张图（{@code ai.agent.graph.async-max-execution-millis}，
     * §12.1 的 120 秒），降级合同与 {@link #run} 完全一致。
     *
     * <p><b>Minor 3 澄清</b>：本方法名里的 “async” 指的是<em>异步入口的预算档位</em>，
     * 不是返回类型——它<strong>阻塞</strong>直到图跑完，并同步返回结果。真正的异步执行
     * （提交到执行器、返回句柄/Flux）属于 Task 11/16 的入口层；本任务只负责把两档预算都接上
     * 同一套护栏与降级映射。</p>
     *
     * <p><b>服务端知识通道是必填的</b>（理由见
     * {@link #run(String, SecurityUser, String, GraphToolCallbackFactory.KnowledgeInputs)}）：
     * 异步 worker 线程不会继承入口线程的任何上下文，服务端科目/检索词必须在提交时显式带进来。
     * 注册表只把它原样交给 {@link GraphToolCallbackFactory.GraphToolContext}
     * （不推导、不回落、不从模型参数读取）。</p>
     */
    public AgentGraphResult runAsync(String graphId, SecurityUser user, String input,
                                     GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs) {
        return runTraced(graphId, user, input, asyncDeadline(), knowledgeInputs, 0L, "", null, null).result();
    }

    /**
     * 一次运行的内部句柄：结果 + <strong>权威轨迹收集器</strong> + 本次运行的护栏执行器。
     *
     * <p>Task 11 的结果装配需要这三样东西同时在场：装配器要往同一个 recorder 追加降级
     * {@code finalize} 事件（轨迹的唯一权威来源），重试/兼容格式化缝要把这次模型调用挂在
     * 本次运行的护栏与 recorder 上（预算计费因此是结构性的，而不是靠纪律）。
     * 它们都只属于这一次运行，因此只能随结果一起返回，不能挂在共享 Bean 上。</p>
     *
     * @param result    已经过 §12.2 降级映射的运行结果
     * @param recorder  本次运行的轨迹收集器（{@code result.trajectory()} 就是它的事件序列）
     * @param guardrail 本次运行的护栏执行器（含 {@code turn}/{@code llmCallCount}/触发状态）
     */
    public record TracedRun(AgentGraphResult result, AgentTrajectoryRecorder recorder,
                            AgentGraphGuardrail guardrail) {

        public TracedRun {
            Objects.requireNonNull(result, "result");
            Objects.requireNonNull(recorder, "recorder");
            Objects.requireNonNull(guardrail, "guardrail");
        }
    }

    /**
     * 生产入口（Task 11 起 {@code AgentGraphExecutionService} 唯一调用）：用给定的
     * <strong>本次运行预算</strong>跑完一张图，并返回 recorder/guardrail 句柄。
     *
     * <p>deadline 是参数而不是字段：并发运行之间因此没有共享可变状态。</p>
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline) {
        return runTraced(request, user, deadline, GraphToolCallbackFactory.KnowledgeInputs.NONE);
    }

    /**
     * 同上，并携带<strong>服务端知识输入</strong>（Task 11 裁定）。
     *
     * <p>注册表只是把执行服务算出的科目/检索词原样放进
     * {@link GraphToolCallbackFactory.GraphToolContext}：它<em>不</em>推导、<em>不</em>回落、
     * 也<em>不</em>从模型参数读取，因此"服务端知识通道"的唯一生产者仍是
     * {@code AgentGraphExecutionService}。</p>
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs) {
        Objects.requireNonNull(request, "request");
        return runTraced(request.graphId(), user, request.input(), deadline,
                knowledgeInputs == null ? GraphToolCallbackFactory.KnowledgeInputs.NONE : knowledgeInputs,
                0L, "", null, null, request.periodDays());
    }

    /**
     * 同上，并把<strong>本次运行的行 ID</strong>绑定到 recorder（§11.2 的 {@code runId}，Task 12 遗留项）。
     *
     * <p>生产路径（{@code AgentGraphExecutionService}）总是先 {@code AiAgentRunService.start} 拿到
     * runId 再跑图，因此事件在产生点就带行上下文；没有运行行的调用方（嵌入式/单测）沿用
     * {@code 0} 的"未知运行"值，绝不伪造一个 ID。</p>
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs, long runId) {
        Objects.requireNonNull(request, "request");
        return runTraced(request.graphId(), user, request.input(), deadline,
                knowledgeInputs == null ? GraphToolCallbackFactory.KnowledgeInputs.NONE : knowledgeInputs,
                runId, "", null, null, request.periodDays());
    }

    /**
     * 同上，并额外绑定<strong>请求 ID</strong>（在入口线程上从 MDC 捕获一次）。
     *
     * <p>结构化日志在产生点发射，而模型调用将来可能跑在别的线程上（异步入口）：把请求 ID 绑在
     * recorder 上，日志就不依赖"发射点的线程恰好带着 MDC"这个假设。</p>
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs, long runId,
                              String requestId) {
        Objects.requireNonNull(request, "request");
        return runTraced(request.graphId(), user, request.input(), deadline,
                knowledgeInputs == null ? GraphToolCallbackFactory.KnowledgeInputs.NONE : knowledgeInputs,
                runId, requestId, null, null, request.periodDays());
    }

    /**
     * 同上，并绑定<strong>本次运行的事实截止点</strong>（{@code biz_ai_agent_run} 上 AI 运行计数
     * 的上界）。
     *
     * <p>它是执行服务在运行开始时捕获一次的<em>同一个</em>值，随上下文进入每一个角色工具的
     * {@code RoleAgentToolContext}：模型运行中途读到的 AI 计数因此与运行开始预读进事实集的那份
     * 逐字一致（线上 runs 353/357：冻结事实 344、工具输出 345，报告被判成编造数字而降级）。
     * 注册表只做搬运——它不推导、不回落，也不从模型参数读取。</p>
     *
     * @param factCutoffAt 运行开始时的事实截止点；{@code null} 表示没有运行上下文
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs, long runId,
                              String requestId, LocalDateTime factCutoffAt) {
        return runTraced(request, user, deadline, knowledgeInputs, runId, requestId, factCutoffAt, null);
    }

    /**
     * 生产与固定模型运行入口（SPEC-01 T1-6）：显式使用本次运行解析出来的 {@link TracedChatModel}，
     * 为 {@code null} 时回退到注册表构造期持有的默认 {@link #chatModel}。
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs, long runId,
                              String requestId, LocalDateTime factCutoffAt,
                              TracedChatModel perRunChatModel) {
        return runTraced(request, user, deadline, knowledgeInputs, runId, requestId,
                factCutoffAt, perRunChatModel, null);
    }

    /**
     * 生产入口（SPEC-03 T3-2）：复用调用方在入口创建的 {@link AgentTrajectoryRecorder}，
     * 使排队/取证/图运行/验证/格式化/持久化共享同一个单调时钟与双流轨迹。
     */
    public TracedRun runTraced(AgentGraphRequest request, SecurityUser user, Duration deadline,
                              GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs, long runId,
                              String requestId, LocalDateTime factCutoffAt,
                              TracedChatModel perRunChatModel,
                              AgentTrajectoryRecorder externalRecorder) {
        Objects.requireNonNull(request, "request");
        return runTraced(request.graphId(), user, request.input(), deadline,
                knowledgeInputs == null ? GraphToolCallbackFactory.KnowledgeInputs.NONE : knowledgeInputs,
                runId, requestId, factCutoffAt, perRunChatModel, request.periodDays(), externalRecorder);
    }

    /** 已注册图的定义（只读；执行服务按它取角色卡的合法专家与工具集）。 */
    public AgentGraphDefinition definition(String graphId) {
        return require(graphId);
    }

    /**
     * 覆盖本次运行的整份 deadline（<strong>测试与诊断缝</strong>）。
     *
     * <p><b>不可变</b>：返回一个<em>新的</em> registry 实例（定义与装配共享，只有预算不同），
     * 因此不会在共享 Bean 上留下任何可变状态——Task 15 的并发运行即便误用这个缝也不会互相覆盖。
     * 生产调用方一律走 {@link #run}/{@link #runAsync}，或由
     * {@code AgentGraphExecutionService} 把每次运行的 deadline 作为参数传给 {@link #runTraced}。</p>
     */
    public AgentGraphRegistry withDeadline(Duration deadline) {
        if (deadline != null && (deadline.isZero() || deadline.isNegative())) {
            throw new IllegalArgumentException("图运行 deadline 必须为正数，实际为 " + deadline);
        }
        return new AgentGraphRegistry(this, deadline);
    }

    private Duration syncDeadline() {
        return deadlineOverride != null
                ? deadlineOverride
                : Duration.ofMillis(graphProperties.getSyncMaxExecutionMillis());
    }

    private Duration asyncDeadline() {
        return deadlineOverride != null
                ? deadlineOverride
                : Duration.ofMillis(graphProperties.getAsyncMaxExecutionMillis());
    }

    private TracedRun runTraced(String graphId, SecurityUser user, String input, Duration deadline,
                                GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs,
                                long runId, String requestId, LocalDateTime factCutoffAt,
                                TracedChatModel perRunChatModel) {
        return runTraced(graphId, user, input, deadline, knowledgeInputs,
                runId, requestId, factCutoffAt, perRunChatModel, null);
    }

    private TracedRun runTraced(String graphId, SecurityUser user, String input, Duration deadline,
                                GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs,
                                long runId, String requestId, LocalDateTime factCutoffAt,
                                TracedChatModel perRunChatModel, Integer requestedPeriodDays) {
        return runTraced(graphId, user, input, deadline, knowledgeInputs, runId, requestId,
                factCutoffAt, perRunChatModel, requestedPeriodDays, null);
    }

    private TracedRun runTraced(String graphId, SecurityUser user, String input, Duration deadline,
                                GraphToolCallbackFactory.KnowledgeInputs knowledgeInputs,
                                long runId, String requestId, LocalDateTime factCutoffAt,
                                TracedChatModel perRunChatModel, Integer requestedPeriodDays,
                                AgentTrajectoryRecorder externalRecorder) {
        AgentGraphDefinition definition = require(graphId);
        int windowDays = com.jiakao.ydt.agent.scope.AgentWindowResolver.resolve(requestedPeriodDays);
        // 服务端解析出的身份范围与统计窗口只在这里产生一次，随后一直向下传递（SPEC-02A FR-2A-01）。
        StudentAgentScopeResolver.StudentScope studentScope = requireIdentity(definition, user, windowDays);

        AgentGraphDefinition.Expert finalAuthor = finalAuthor(definition);
        AgentTrajectoryRecorder recorder = externalRecorder != null
                ? externalRecorder
                : new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode());
        // §11.2 的 runId 与结构化日志用的 requestId 都在产生点之前绑定：事件离开运行行
        // （JSONL/批量导出）后仍然带着行上下文，日志也不再依赖发射点线程的 MDC。
        recorder.useRunId(runId);
        recorder.useRequestId(requestId);

        TracedChatModel effectiveModel = perRunChatModel != null ? perRunChatModel : this.chatModel;
        AgentGraphBuilder builder = new AgentGraphBuilder(definition, effectiveModel, recorder)
                .withGraphToolContext(GraphToolCallbackFactory.GraphToolContext.of(
                        definition.graphId(), definition.roleCode(),
                        roleScopeFor(definition, user, studentScope), studentScope, null, recorder,
                        // 服务端知识通道：只有执行服务能给值，注册表只做搬运。
                        knowledgeInputs.subject(), knowledgeInputs.query(),
                        // 事实截止点同理：运行开始时捕获的那一个值，原样搬给每一个角色工具。
                        factCutoffAt,
                        // 唯一统计窗口：预读事实与运行中工具共用同一 windowDays。
                        windowDays))
                .withGraphToolCallbackFactory(graphToolCallbackFactory)
                .withContextBudget(messageWindow(), maxPromptTokens())
                .withDeadline(deadline)
                .withModelTiering(graphProperties.getModelTiering());

        CompiledGraph graph;
        try {
            graph = builder.build();
        }
        catch (GraphStateException ex) {
            throw new IllegalStateException("图 " + graphId + " 编译失败", ex);
        }
        AgentGraphGuardrail guardrail = builder.guardrail();

        Map<String, Object> initialState = AgentGraphStateFactory.initialState(
                input, finalAuthor.outputKey());
        OverAllState state;
        try {
            state = graph.invoke(initialState)
                    .orElseThrow(() -> new IllegalStateException("图 " + graphId + " 未返回最终状态"));
        }
        catch (RuntimeException failure) {
            return degradeAfterAbort(definition, finalAuthor, recorder, guardrail, failure);
        }
        return new TracedRun(assemble(definition, finalAuthor, recorder, guardrail,
                deliveryFrom(state, finalAuthor), new Failure("", "")), recorder, guardrail);
    }

    /**
     * 交付物的唯一来源：{@code final_author_key}（{@code finalize} 已在终点把它固定为 YAML
     * 声明的 final author output key）。绝不从 {@code messages} 猜最后一条。
     */
    private static String deliveryFrom(OverAllState state, AgentGraphDefinition.Expert finalAuthor) {
        Object key = state.value(AgentGraphStateKeys.FINAL_AUTHOR_KEY, finalAuthor.outputKey());
        String resolvedKey = key == null || String.valueOf(key).isBlank()
                ? finalAuthor.outputKey()
                : String.valueOf(key);
        return String.valueOf(state.value(resolvedKey, ""));
    }

    // ------------------------------------------------------------------
    // degrade mapping (设计 §12.2)
    // ------------------------------------------------------------------

    /**
     * 图在找到合法目标之前就失败了的降级出口。
     *
     * <p>这里<strong>不走 catch 具体类型</strong>：框架会把节点失败包进
     * {@code CompletionException}/{@code GraphRunnerException} 等外壳，
     * {@link AgentProviderFailureException} 很少是顶层异常。因此本方法遍历整条 cause 链，
     * 按“最具体者优先”的顺序归类（护栏 &gt; provider &gt; 预算 &gt; 路由 &gt; 其他），
     * 再拼一条非空的、显式标注的降级交付物。</p>
     *
     * <p><b>§13.1 的组合规则</b>（Important 4）：交付物由“已经生成的 {@code delivery} +
     * 最小兜底文本”构成。作者在崩溃前已经写出过交付物时，那段原文必须保留在通知之下，
     * 而不是被整份丢掉。</p>
     */
    private TracedRun degradeAfterAbort(AgentGraphDefinition definition,
                                        AgentGraphDefinition.Expert finalAuthor,
                                        AgentTrajectoryRecorder recorder,
                                        AgentGraphGuardrail guardrail,
                                        RuntimeException failure) {
        Failure classified = classify(failure);
        if (AgentGraphGuardrail.MAX_DEADLINE.equals(classified.kind())) {
            // 预算耗尽发生在护栏检查点之外（节点动作直接抛错），这里补登同一形状的护栏状态，
            // 让 guardrail_state（专家的上一轮反馈）与轨迹都不会漏掉这条出口。
            DeadlineExceededException deadline = deadlineExceededIn(failure);
            guardrail.tripOnDeadline(definition.supervisor().name(),
                    deadline == null ? null : deadline.remaining());
        }
        // 护栏可能已经在 TracedChatModel 里触发过（那是唯一的强制点）：以它为权威，
        // 归类结果只作为“没有护栏可归因时的失败类型”。
        String kind = guardrail.tripped().isEmpty() ? classified.kind() : guardrail.tripped();
        String reason = guardrail.tripped().isEmpty() ? classified.reason() : guardrail.reason();
        String delivery = explicitDegradeDelivery(kind, reason, guardrail.delivered());
        appendFinalizeEvent(recorder, finalAuthor, delivery);
        return new TracedRun(
                assemble(definition, finalAuthor, recorder, guardrail, delivery, new Failure(kind, reason)),
                recorder, guardrail);
    }

    /**
     * <p>归类结果：{@code kind} 一定是<strong>非空</strong>的失败类型
     * （{@code provider}/{@code routing}/{@code maxDeadline} 或异常类名）——Important 1：
     * 无法识别的崩溃也必须是显式降级，绝不能因为“归类不出来”就报成 {@code completed}。</p>
     *
     * @return 失败类型（永不返回空串）与已脱敏的原因
     */
    private static Failure classify(Throwable failure) {
        GuardrailTripException guardrailTrip = guardrailTripIn(failure);
        if (guardrailTrip != null) {
            // 用户 2026-09-20：内部配置键不得出现在用户可见文案里（这条原因会进 degradedReason）。
            return new Failure(guardrailTrip.guardrail(),
                    "护栏 " + AgentGraphGuardrail.displayName(guardrailTrip.guardrail())
                            + " 触发（节点 " + guardrailTrip.agent() + "）："
                            + guardrailTrip.reason());
        }
        DeadlineExceededException deadline = deadlineExceededIn(failure);
        if (deadline != null) {
            return new Failure(AgentGraphGuardrail.MAX_DEADLINE, deadlineReason());
        }
        AgentProviderFailureException providerFailure = providerFailureIn(failure);
        if (providerFailure != null) {
            if (swallowedDeadlineIn(providerFailure)) {
                return new Failure(AgentGraphGuardrail.MAX_DEADLINE, deadlineReason());
            }
            return new Failure("provider", "模型服务调用失败（节点 " + providerFailure.agent() + "）");
        }
        if (routingFailureIn(failure) != null) {
            return new Failure("routing", "调度未能在候选节点里给出合法目标");
        }
        // 兜底：不认识的崩溃同样是降级出口，类型用异常类名（不含业务文本），原因固定文案。
        // 用户 2026-09-20：原因文案里不再回显那个英文类名——分类值本身仍在
        // orchestration.guardrailTripped 里（契约），展示层把它读成「未识别的运行失败」。
        String type = failureType(failure);
        return new Failure(type.isEmpty() ? "unknown" : type,
                "图运行提前中止（未识别的失败类型）");
    }

    /** 预算耗尽出口的固定文案：只含结构化数值语义，不含任何 prompt 或模型输出。 */
    private static String deadlineReason() {
        return "运行预算不足，无法再发起一次模型调用";
    }

    /**
     * 被框架吞成哨兵文本的 deadline：{@link AgentProviderFailureException} 已经不存在原始
     * 类型，只剩 {@link DeadlineExceededException} 的固定中文文案。这里只匹配那段文案，
     * 不做任何“猜异常类型”的启发式。
     */
    private static boolean swallowedDeadlineIn(AgentProviderFailureException failure) {
        String excerpt = failure.providerExcerpt();
        return excerpt != null && excerpt.contains("未能获得一次可用模型调用额度");
    }

    /**
     * 遍历 cause 链找类型化失败。三条查找都带深度上限并防自环，避免异常链异常时死循环。
     *
     * <p>provider 失败的查找复用 {@link GraphExpertFactory#providerFailureIn(Throwable)}：
     * “在链里找 provider 失败”只有一份实现，节点层的归一化与结果层的归类不会漂移。</p>
     */
    static AgentProviderFailureException providerFailureIn(Throwable failure) {
        return GraphExpertFactory.providerFailureIn(failure);
    }

    static DeadlineExceededException deadlineExceededIn(Throwable failure) {
        return failureOfType(failure, DeadlineExceededException.class);
    }

    static GuardrailTripException guardrailTripIn(Throwable failure) {
        return failureOfType(failure, GuardrailTripException.class);
    }

    static GraphRoutingException routingFailureIn(Throwable failure) {
        return failureOfType(failure, GraphRoutingException.class);
    }

    /**
     * 在 cause 链里找第一个指定类型的异常；{@code null} 表示链上不存在。
     *
     * <p>深度上限 16 并对自环成因提前退出：异常链本身坏掉时不能把降级映射拖进死循环。</p>
     */
    private static <T extends Throwable> T failureOfType(Throwable failure, Class<T> type) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < CAUSE_CHAIN_LIMIT; depth++) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            if (current.getCause() == current) {
                return null;
            }
            current = current.getCause();
        }
        return null;
    }

    /**
     * 非护栏出口的降级交付物：显式标注 + 写明是哪一类失败结束了运行，
     * 并在作者<strong>已经产出</strong>交付物时按 §13.1 的组合规则保留那段原文。
     *
     * <p>组合顺序固定为：降级通知（标注 + 类型 + 原因 + §12.2 的那句话）→ 换行 → 作者原文。
     * 绝不替换、绝不截断作者写下的文本；没有已产出交付物时就只给最小兜底文本。</p>
     *
     * <p><strong>绝不</strong>回显异常原文：provider/框架异常可能把 prompt、SQL、JWT 或凭据
     * 嵌在 message 里，因此签名只接受<em>已经脱敏</em>的原因与<em>异常类名</em>
     * （类名不含业务文本）。</p>
     */
    private static String explicitDegradeDelivery(String kind, String reason, String producedDelivery) {
        // 用户 2026-09-20：内部配置键不得出现在用户可见文案里。kind 在护栏出口上就是
        // guardrail.tripped()（maxRounds/maxLlmCalls/maxTotalTokens/maxDeadline 这类契约值），
        // 拼进中文句子时必须换成中文说法。字典未命中的失败类型（将来新增的 classify 分支、
        // 裸 JDK 类名）**不保留原值**：displayName 一律落成「未识别的运行失败」——
        // 前端 formatGuardrailKind（labelMaps.js:82-89）对分类值同样没有任何英文兜底，
        // 只有 graphId / finalAuthor 那类标识符值才保留英文（设计 §4.3）。
        String notice = AgentGraphResult.DEGRADE_LABEL + "本次运行提前结束（"
                + AgentGraphGuardrail.displayName(kind) + "）：" + reason
                + "；以下为降级输出。";
        if (producedDelivery == null || producedDelivery.isBlank()) {
            return notice;
        }
        return notice + System.lineSeparator() + producedDelivery;
    }

    /**
     * 最内层（cause 链末端）的异常类名，只用于区分故障种类，绝不携带业务文本。
     *
     * <p><b>必须有深度上限</b>（fix round 2，从 out-of-scope 提升）：本方法位于
     * {@code classify} 的<strong>强制兜底路径</strong>上，而异常链可能是 A→B→A 的环；
     * 无上限遍历会让整条降级路径挂死——比报错更糟（§12.2 要求出口一定可达）。
     * 与 {@link #failureOfType}、{@code GraphExpertFactory} 和日志闸门同一契约：
     * {@value #CAUSE_CHAIN_LIMIT} 深度 + 自环提前返回。</p>
     */
    private static String failureType(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < CAUSE_CHAIN_LIMIT; depth++) {
            Throwable cause = current.getCause();
            if (cause == null || cause == current) {
                return current.getClass().getSimpleName();
            }
            current = cause;
        }
        return failure == null ? "" : failure.getClass().getSimpleName();
    }

    /**
     * 补一条 {@code finalize} 事件：§12.2 要求每条降级出口都留下
     * {@code guardrail} 或 {@code finalize} 轨迹。图在 finalize 之前就崩了，
     * 因此这里补记同一形状的事件（交付物正是降级文本本身）。
     */
    private static void appendFinalizeEvent(AgentTrajectoryRecorder recorder,
                                            AgentGraphDefinition.Expert finalAuthor, String delivery) {
        if (recorder.last(AgentTrajectoryEvent.FINALIZE) != null) {
            return;
        }
        recorder.useOutputKey(finalAuthor.outputKey());
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, finalAuthor.name(),
                recorder.graphModel(), "", delivery, null, 0L, "");
    }

    /**
     * 结果装配：状态、交付物、编排摘要与轨迹都从同一个权威来源读。
     *
     * <p><b>状态判定</b>（设计 §12.2，按优先级）：</p>
     * <ol>
     *   <li>护栏触发 <strong>或</strong> 归类出任何失败（含无法识别的崩溃）→ {@code DEGRADED}。
     *       一次护栏触发永远是 {@code DEGRADED}，即使交付物看起来完整（保守状态是安全错）；
     *       Task 11/16 不得把这种运行“升级”成 {@code SUCCEEDED}。</li>
     *   <li>否则 final author 始终没有产出交付物 → {@code incomplete}（{@link #STATUS_INCOMPLETE}
     *       仍然可达：交付物文本可能已被替换成最小兜底文案，因此不能再用“文本是否为空”判断）。</li>
     *   <li>否则 → {@code completed}。</li>
     * </ol>
     */
    private AgentGraphResult assemble(AgentGraphDefinition definition,
                                      AgentGraphDefinition.Expert finalAuthor,
                                      AgentTrajectoryRecorder recorder,
                                      AgentGraphGuardrail guardrail,
                                      String delivery,
                                      Failure failure) {
        boolean tripped = !guardrail.tripped().isEmpty();
        boolean aborted = !failure.kind().isEmpty();
        boolean degraded = tripped || aborted;
        String degradedReason = tripped ? guardrail.reason() : (aborted ? failure.reason() : "");

        String status;
        if (degraded) {
            status = AgentGraphResult.STATUS_DEGRADED;
        }
        else if (guardrail.deliveryMissing()) {
            status = AgentGraphResult.STATUS_INCOMPLETE;
        }
        else {
            status = AgentGraphResult.STATUS_COMPLETED;
        }

        // §12.2：guardrailTripped 在每一条降级出口上都非空——三条 §12.1 护栏用护栏名，
        // 其余出口用失败类型（provider/routing/异常类名），绝不留下空串让读者以为“这不是降级”。
        String guardrailTripped = tripped ? guardrail.tripped() : (aborted ? failure.kind() : "");

        AgentOrchestration orchestration = new AgentOrchestration(
                definition.graphId(),
                definition.roleCode(),
                guardrail.turn(),
                guardrail.llmCallCount(),
                recorder.providerPromptTokens(),
                recorder.providerCompletionTokens(),
                // token 总数 = provider 合计 + 估算合计，与护栏判定用的是同一个数。
                // 状态通道里的 total_tokens 会被框架克隆，因此这里绝不从状态反推。
                recorder.providerPromptTokens() + recorder.providerCompletionTokens()
                        + recorder.estimatedTokens(),
                finalAuthor.name(),
                guardrailTripped,
                degraded,
                degradedReason);

        return new AgentGraphResult(definition.graphId(), status, delivery, orchestration, recorder.events());
    }

    /**
     * 归类结果，供测试与诊断逐字锁定“任何输入都给出非空失败类型”（Important 1）。
     *
     * @return 失败类型，<strong>永不为空串</strong>
     */
    public static String classifyForResult(Throwable failure) {
        Failure classified = classify(failure);
        return classified.kind().isEmpty() ? "unknown" : classified.kind();
    }

    /**
     * 归类结果。
     *
     * @param kind   失败类型，<strong>永不为空串</strong>：{@code maxDeadline}/{@code provider}/
     *               {@code routing}/护栏名/异常类名。空串只用于“图正常跑到 finalize”的那次装配
     * @param reason 已脱敏的原因；{@code kind} 非空时必定非空
     */
    private record Failure(String kind, String reason) {
    }

    private AgentGraphDefinition require(String graphId) {
        AgentGraphDefinition definition = graphId == null ? null : definitions.get(graphId);
        if (definition == null) {
            throw new IllegalArgumentException("未知图: " + graphId + "（已注册: " + definitions.keySet() + "）");
        }
        return definition;
    }

    /**
     * 服务端身份校验，并返回本次运行要贯穿下去的身份范围。
     *
     * <p>Task 4 的遗留项：学生图之前解析了 {@code StudentScope} 却把它丢掉，身份校验成了装饰。
     * 现在返回值由 {@link #run} 一路传给 {@link GraphToolCallbackFactory.GraphToolContext}，
     * Task 7 的专家节点因此能拿到服务端解析过的本人范围，而不是重新推导身份。</p>
     *
     * @return 学生图的本人范围；角色图返回 {@code null}
     */
    private StudentAgentScopeResolver.StudentScope requireIdentity(
            AgentGraphDefinition definition, SecurityUser user, int windowDays) {
        if (StudentAgentScopeResolver.STUDENT_ROLE_CODE.equals(definition.roleCode())) {
            // 学生图只接受“学生本人”的主体；客户端字段不参与；窗口沿用唯一解析结果（FR-2A-01）。
            return studentScopeResolver.resolve(user, windowDays);
        }
        if (user == null || user.getId() == null || !user.isEnabled()
                || !definition.roleCode().equalsIgnoreCase(user.getRoleCode())) {
            throw new ScopeUnavailableException("当前登录身份与图 " + definition.graphId() + " 不匹配");
        }
        return null;
    }

    /**
     * 角色图的服务端范围；学生图返回 {@code null}（它的身份范围是 {@code studentScope}）。
     *
     * <p>生产装配下由 {@link AgentScopeResolver} 解析真实数据边界（教练档案、驾校归属、
     * 平台聚合），与旧 {@code RoleAgentExecutor} 链路用的是同一个解析器，因此图链路
     * 既不放宽也不收紧旧边界。</p>
     *
     * <p>解析器缺失时<strong>直接失败</strong>：这是安全路径，绝不能凭空造一个
     * {@code AgentScope}（把用户自己的 id 当成 {@code coachId}）交给工具去取数。</p>
     */
    private com.jiakao.ydt.agent.role.scope.AgentScope roleScopeFor(
            AgentGraphDefinition definition,
            SecurityUser user,
            StudentAgentScopeResolver.StudentScope studentScope) {
        if (studentScope != null) {
            return null;
        }
        if (user == null) {
            throw new ScopeUnavailableException("当前登录身份不可用");
        }
        if (agentScopeResolver == null) {
            throw new ScopeUnavailableException(
                    "角色图 " + definition.graphId() + " 缺少 AgentScopeResolver，无法建立服务端数据范围");
        }
        return agentScopeResolver.resolve(user);
    }

    private static AgentGraphDefinition.Expert finalAuthor(AgentGraphDefinition definition) {
        return definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "图 " + definition.graphId() + " 没有 final author（validator 本应拒绝该定义）"));
    }

    private static TracedChatModel requireTracedChatModel(ChatModel chatModel) {
        if (chatModel instanceof TracedChatModel traced) {
            return traced;
        }
        throw new IllegalStateException("图链路必须使用唯一的 TracedChatModel 入口，实际解析到: "
                + (chatModel == null ? "null" : chatModel.getClass().getName()));
    }

    private static AgentGraphConfigurationLoader loaderFor(ObjectProvider<Resource> graphYaml) {
        Resource resource = graphYaml == null ? null : graphYaml.getIfAvailable();
        return resource == null
                ? new AgentGraphConfigurationLoader()
                : new AgentGraphConfigurationLoader(resource);
    }
}
