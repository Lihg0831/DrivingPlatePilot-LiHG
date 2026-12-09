package com.jiakao.ydt.agent.graph.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import lombok.extern.slf4j.Slf4j;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 图链路工具适配器：每一次图工具调用都要依次通过设计 §6.4 的四道服务端门，再调用原工具，
 * 最后脱敏并写 {@code tool} 轨迹。任何一道门失败都直接抛出，
 * <strong>下游原工具的调用次数保持为 0</strong>。
 *
 * <p><b>实际执行顺序（{@code invoke}）：</b></p>
 * <ol>
 *   <li>角色卡声明白名单：工具名必须出现在当前专家的 {@code tools} 里（{@link #cardWhitelistCheck}）；</li>
 *   <li>当前身份 Scope：{@code GraphToolContext.toolScope()}（由已解析 Scope 得出）必须满足工具的
 *       归属要求（{@link #scopeCheck}）；</li>
 *   <li>工具归属当前图：先取本图的注册实现，再核对它的 {@code owner()} 与身份归属一致
 *       （{@link #requireRegistered} + {@link #graphOwnershipCheck}）；</li>
 *   <li>输入 schema / 客户端可控字段拒绝（{@link #inputSchemaCheck}，规则来自
 *       {@code RoleAgentToolRegistry.validateInputNames}）；</li>
 *   <li>调用原工具（{@link #dispatch}）；</li>
 *   <li>结果脱敏 —— <em>先脱敏再 hash</em>（{@link #redact}）；</li>
 *   <li>写 {@code tool} 轨迹事件（{@link #recordToolEvent}）。</li>
 * </ol>
 *
 * <p>第 2 步刻意排在注册表查表之前：越权必须是 {@code SecurityException}，不能因为该工具在这张图里
 * 本来就没有实现而被降级成“未知工具”的 {@code BusinessException}。门 2/3 都只回答“当前身份能否
 * 使用该工具”，两者相邻且都不读取 {@code analysisType}、提示词、周期或任何请求字段。</p>
 *
 * <p><b>{@code graphId} 只用于轨迹归属</b>：四道门都不读它；“工具归属当前图”由身份 Scope、
 * 本图注册实现与 {@code owner()} 三者交叉确定，而不是靠比较 graphId 字符串。</p>
 *
 * <p><b>{@code analysisType} 不在链路里。</b>{@link #executeForGraph(String, AgentScope, Collection)}
 * 没有该入参，因此“换一个同角色 {@code analysisType} 结果不变”由签名本身保证，而不是靠实现自律。
 * 旧 {@code RoleAgentExecutor} 入口继续按 {@code analysisType.fixedToolNames} 门控，两套入口
 * 互不放宽。角色工具需要的 {@code RoleAgentToolContext.analysisType} 是
 * {@link #canonicalAnalysisType} 按工具名从服务端目录查表得到的<em>常量</em>。</p>
 */
@Slf4j
@Component
public class GraphToolCallbackFactory {

    /** 角色图没有客户端窗口时的后端缺省天数（与学生图缺省一致）。 */
    public static final int DEFAULT_PERIOD_DAYS = StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS;

    /** 学生图工具上下文里 {@code topK} 的服务端缺省值（与 DrivingAdviceAgentService 一致）。 */
    private static final int DEFAULT_TOP_K = 3;

    private static final String REJECTED_INPUT_MESSAGE = "Tool 输入包含客户端可控字段";

    /** 角色图缺少服务端科目时，知识检索的<strong>诚实</strong>结果（裁定 P46，绝不是异常）。 */
    private static final String KNOWLEDGE_WITHOUT_SUBJECT =
            "题库检索不可用：本次运行没有服务端科目（当前角色图不提供科目语义），"
                    + "因此没有可引用的题库证据，请明确写出证据缺失。";

    /**
     * 工具名 -> 该工具唯一所需的身份范围。
     *
     * <p>与 {@link GraphToolScope} 的集合声明保持一致：学生事实工具归学生范围，角色事实工具归
     * 对应角色范围，公开题库证据不参与业务事实归属表（但同样过四道门）。{@code switch} 让
     * “每个工具恰好一个归属”在建表时就是常量，而不是运行期集合查找。</p>
     */
    public static GraphToolScope requiredScope(String toolName) {
        if (toolName == null) {
            return null;
        }
        return switch (toolName) {
            case "STUDENT_PROFILE", "WRONG_BOOK", "MOCK_EXAM_STATS" -> GraphToolScope.STUDENT_DRIVING;
            case "COACH_FACTS", "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS" ->
                    GraphToolScope.COACH_TEACHING;
            case "SCHOOL_FACTS", "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY",
                 "SCHOOL_ENROLLMENT_FUNNEL", "SCHOOL_COACH_LOAD" -> GraphToolScope.SCHOOL_OPERATION;
            case "ADMIN_FACTS", "ADMIN_ONBOARDING", "ADMIN_ENROLLMENT", "ADMIN_DATA_QUALITY",
                 "ADMIN_AI_GOVERNANCE" -> GraphToolScope.ADMIN_GOVERNANCE;
            // 公开题库知识证据：不参与业务事实归属表，但仍要过四道门。
            case "KNOWLEDGE_SEARCH" -> null;
            default -> null;
        };
    }

    /**
     * <strong>服务端</strong>知识输入（Task 11 裁定）：科目 + 检索词。
     *
     * <p>它由 {@code AgentGraphExecutionService} 从服务端规范化后的请求算出
     * （学生的 {@code subject} 与"目标 + 已确认薄弱项"派生的检索词），经
     * {@code AgentGraphRegistry#runTraced} 带进 {@link GraphToolContext}。
     * <strong>唯一</strong>生产者是执行服务：客户端字段进不来，模型提出的参数也进不来——
     * 门 4 仍然以 {@code RoleAgentToolRegistry.validateInputNames} 为唯一权威拒绝
     * {@code query}/{@code subject} 参数名。</p>
     *
     * @param subject 知识/事实科目（1 或 4）；{@code null} 表示本次运行不提供服务端知识通道
     * @param query   检索词；空串表示没有可用检索词（工具会回落到自己的兜底提示）
     */
    public record KnowledgeInputs(Integer subject, String query) {

        /** 没有服务端知识通道（角色图与非学生装配）。 */
        public static final KnowledgeInputs NONE = new KnowledgeInputs(null, "");

        public KnowledgeInputs {
            query = query == null ? "" : query;
            if (subject != null && subject != 1 && subject != 4) {
                throw new IllegalArgumentException("服务端知识科目只能是 1 或 4");
            }
        }
    }

    private final DrivingAgentToolRegistry drivingTools;
    private final RoleAgentToolRegistry roleTools;
    private final ObjectMapper objectMapper;
    private final Map<String, ToolDefinition> definitions;

    /**
     * 结构化日志边界（§11.5）；{@code null} 表示不发射。
     *
     * <p>工具事件在本类产生（门 7），因此工具日志也在本类发射：产生点发射让挂起的运行也看得见
     * 工具调用，而不是等运行结束才一次性出现。用 {@link ObjectProvider} 注入，最小装配
     * （只有注册表与 ObjectMapper 的测试/嵌入式上下文）仍然可以构造工厂。</p>
     */
    private final TrajectoryStructuredLogger structuredLogger;

    @Autowired
    public GraphToolCallbackFactory(DrivingAgentToolRegistry drivingTools,
                                    RoleAgentToolRegistry roleTools,
                                    ObjectMapper objectMapper,
                                    ObjectProvider<TrajectoryStructuredLogger> structuredLogger) {
        this(drivingTools, roleTools, objectMapper, structuredLogger.getIfAvailable());
    }

    /** 兼容构造器（Task 7 的形状）：不发射结构化日志。 */
    public GraphToolCallbackFactory(DrivingAgentToolRegistry drivingTools,
                                    RoleAgentToolRegistry roleTools,
                                    ObjectMapper objectMapper) {
        this(drivingTools, roleTools, objectMapper, (TrajectoryStructuredLogger) null);
    }

    /** 完整装配缝：显式给出（或明确不给）结构化日志边界。 */
    public GraphToolCallbackFactory(DrivingAgentToolRegistry drivingTools,
                                    RoleAgentToolRegistry roleTools,
                                    ObjectMapper objectMapper,
                                    TrajectoryStructuredLogger structuredLogger) {
        this.drivingTools = Objects.requireNonNull(drivingTools, "drivingTools");
        this.roleTools = Objects.requireNonNull(roleTools, "roleTools");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.structuredLogger = structuredLogger;
        this.definitions = buildDefinitions();
    }

    // ------------------------------------------------------------------
    // 公开入口
    // ------------------------------------------------------------------

    /**
     * 一次已授权的图工具调用（Task 7 的专家工具节点使用的入口）：白名单直接取
     * {@link GraphToolContext#cardWhitelist()}。
     */
    public String executeForGraph(GraphToolContext context, String toolName) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, null);
    }

    /**
     * 一次已授权的图工具调用（带模型提出的参数 JSON）。
     *
     * @param context  服务端授予的运行上下文（含服务端解析出的身份 Scope 与角色卡白名单）
     * @param toolName 模型提出的工具名
     * @param argsJson 模型提出的工具参数 JSON；只允许空对象或字段名合法的对象
     * @return 脱敏后的结果文本
     */
    public String executeForGraph(GraphToolContext context, String toolName, String argsJson) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, argsJson);
    }

    /**
     * 服务端直接发起的图工具调用：身份 Scope 与角色卡白名单都由服务端给出。
     *
     * <p>本方法<strong>没有</strong> {@code analysisType} 入参，因此“换一个同角色
     * {@code analysisType} 结果不变”由签名本身保证。</p>
     *
     * @param toolName      工具名；必须同时属于角色卡白名单与服务端注册表
     * @param scope         已解析的当前身份范围
     * @param cardWhitelist 当前角色卡声明的工具白名单
     * @return 脱敏后的结果文本
     */
    public String executeForGraph(String toolName, AgentScope scope, Set<String> cardWhitelist) {
        return executeForGraph(toolName, scope, cardWhitelist, null);
    }

    /**
     * 同上，并写入 {@code tool} 轨迹事件。
     *
     * @param recorder 本次运行的轨迹收集器；{@code null} 表示不记轨迹
     */
    public String executeForGraph(String toolName, AgentScope scope, Set<String> cardWhitelist,
                                  AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(scope, "scope");
        if (cardWhitelist == null) {
            throw new IllegalArgumentException("cardWhitelist 不能为空");
        }
        GraphToolContext context = GraphToolContext.of("graph", scope.agentType().agentType(),
                scope, null, cardWhitelist, recorder);
        return invoke(context, toolName, null);
    }

    /**
     * 服务端直接发起的学生图工具调用：{@code periodDays} 已由
     * {@link StudentAgentScopeResolver} 从 {@code windowDays} 规范化（缺省 90）。
     */
    public String executeForGraph(String toolName,
                                  StudentAgentScopeResolver.StudentScope studentScope,
                                  Set<String> cardWhitelist) {
        return executeForGraph(toolName, studentScope, cardWhitelist, null);
    }

    /** 同上，并写入 {@code tool} 轨迹事件。 */
    public String executeForGraph(String toolName,
                                  StudentAgentScopeResolver.StudentScope studentScope,
                                  Set<String> cardWhitelist,
                                  AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(studentScope, "studentScope");
        if (cardWhitelist == null) {
            throw new IllegalArgumentException("cardWhitelist 不能为空");
        }
        GraphToolContext context = GraphToolContext.of("graph", studentScope.roleCode(),
                null, studentScope, cardWhitelist, recorder);
        return invoke(context, toolName, null);
    }

    /**
     * 专家节点的工具回调：白名单、归属与 Scope 在<em>构造期</em>校验（同一套四道门的前三道），
     * 参数字段在 {@link ToolCallback#call(String)} 里校验，通过后才调用原工具。
     *
     * <p>门 1 的“角色卡声明白名单”就是本方法的 {@code toolNames}——它来自 YAML 里这张专家卡片的
     * {@code tools}。因此这里先构造一个<em>生效上下文</em>，把 {@code cardWhitelist} 绑定成本卡声明的
     * 集合，其余运行级身份（{@code roleCode} 与已解析 Scope）原样保留。返回的回调也持有这个生效
     * 上下文，所以 {@link ToolCallback#call(String)} 走的是同一套白名单。</p>
     */
    public List<ToolCallback> callbacks(GraphToolContext context, Collection<String> toolNames) {
        Objects.requireNonNull(context, "context");
        if (toolNames == null) {
            throw new IllegalArgumentException("toolNames 不能为空");
        }
        GraphToolContext effective = context.withCardWhitelist(toolNames);
        List<String> names = validateRequested(effective, toolNames);
        List<ToolCallback> callbacks = new ArrayList<>(names.size());
        for (String name : names) {
            callbacks.add(new GraphToolCallback(this, effective, name));
        }
        return List.copyOf(callbacks);
    }

    /**
     * 模型提出的工具调用的执行入口（{@link ToolCallback#call(String)} 的委托目标）。
     *
     * @param argsJson 模型给出的参数 JSON；{@code null}/空串按空对象处理
     */
    public String call(String argsJson, GraphToolContext context, String toolName) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, argsJson);
    }

    /** 工具名是否已在服务端注册表（两张注册表合并视图；只读查询，不执行工具）。 */
    public boolean supports(String toolName) {
        return toolName != null && definitions.containsKey(toolName);
    }

    /** 已注册工具的只读 {@link ToolDefinition}；未注册时抛 {@link BusinessException}。 */
    public ToolDefinition requireDefinition(String toolName) {
        ToolDefinition definition = toolName == null ? null : definitions.get(toolName);
        if (definition == null) {
            throw new BusinessException("未注册的图工具: " + safeName(toolName));
        }
        return definition;
    }

    // ------------------------------------------------------------------
    // 四道门 + 调用 + 脱敏 + 轨迹
    // ------------------------------------------------------------------

    private String invoke(GraphToolContext context, String toolName, String argsJson) {
        String name = toolName == null ? "" : toolName.trim();
        try {
            return invokeGated(context, name, argsJson);
        }
        catch (SecurityException rejected) {
            // 2026-09-18：四道门拒绝工具调用时只抛 SecurityException，**服务端不留任何原因**。
            // 实测：学员图 run 130 在 17 次调用后被归类成"未识别的失败类型 SecurityException"，
            // 既不知道是哪个工具、也不知道是哪道门（白名单/身份 Scope/图归属/输入字段）。
            // 这里补一条不含业务文本的结构化日志：工具名 + 拒绝原因（原因本身只含字段名与工具名）。
            log.warn("ai_agent_tool_rejected graph={} role={} tool={} reason={}",
                    context.graphId(), context.roleScope(), name, rejected.getMessage());
            throw rejected;
        }
    }

    private String invokeGated(GraphToolContext context, String name, String argsJson) {
        // 门 1：角色卡声明白名单。
        cardWhitelistCheck(context, name);
        // 门 2/3：当前身份 Scope 与工具归属当前图。
        // Scope 先于注册表查表：越权请求必须是 SecurityException，不能因为该工具在这张图里
        // 本来就没有实现而被降级成“未知工具”。
        scopeCheck(context, name);
        Registered registered = requireRegistered(context, name);
        graphOwnershipCheck(context, name, registered);
        // 门 4：输入 schema / 客户端可控字段拒绝。
        Map<String, Object> inputs = inputSchemaCheck(context, name, argsJson);
        // 门 4.5（裁定 P46）：角色图没有"科目"这个服务端语义，因此服务端科目必然缺失。
        // 这时给出一个**诚实的"证据不可用"结果**，而不是让 DrivingKnowledgeTool 抛
        // BusinessException 把整条运行打成致命失败。放在门 4 之后：模型提出的 query/subject
        // 仍然先被拒绝（那是安全属性），这里只是"服务端没给科目"时的降级输出。
        if (isKnowledgeToolWithoutServerSubject(context, name)) {
            AgentTrajectoryRecorder recorder = context.recorder();
            if (recorder != null) {
                var handle = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, name,
                        recorder.currentSpanId(), "跳过工具 " + name);
                recorder.endSpan(handle, AgentTrajectoryEvent.SPAN_SKIPPED, "", "角色图无科目语义");
            }
            recordToolEvent(context, name, argsJson, false, KNOWLEDGE_WITHOUT_SUBJECT);
            return KNOWLEDGE_WITHOUT_SUBJECT;
        }
        // 门 5：原工具调用（以 TOOL Span 包装，绑定当前专家 parentSpanId）。
        AgentTrajectoryRecorder recorder = context.recorder();
        AgentTrajectoryRecorder.SpanHandle spanHandle = recorder == null ? null
                : recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, name,
                        recorder.currentSpanId(), "调用工具 " + name);
        String spanStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
        String spanErrorCategory = "";
        Object raw;
        try {
            raw = dispatch(context, name, registered, inputs);
        }
        catch (RuntimeException failure) {
            spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
            String classified = DegradedReasonCodeMapper.classifySpanError(failure);
            spanErrorCategory = "UNKNOWN".equals(classified) ? "TOOL_ERROR" : classified;
            // 失败也要留痕：gate 全过的真实执行失败记一条 ok=false 的 tool 事件，
            // 这样 §11.2 的 toolCalls[].ok 才是有信息量的字段，而不是恒为 true。
            recordToolEvent(context, name, argsJson, false, "");
            throw failure;
        }
        finally {
            if (recorder != null && spanHandle != null) {
                recorder.endSpan(spanHandle, spanStatus, spanErrorCategory, "工具调用 " + name);
            }
        }
        // 门 6：结果脱敏（先脱敏，再交给轨迹 recorder 做 hash 与字符数）。
        String redacted = redact(raw);
        // 门 7：tool 轨迹事件。
        recordToolEvent(context, name, argsJson, true, redacted);
        return redacted;
    }

    /**
     * 服务端科目缺失时的知识检索（裁定 P46）：只有<strong>角色图</strong>会命中。
     *
     * <p>学生图的服务端科目由 {@code AgentGraphExecutionService} 提供（裁定 P43），永远不为
     * {@code null}；角色图（教练/驾校/管理员）没有"科目"语义，凭空取 1 会静默跨科目取材，
     * 因此这里返回诚实的"证据不可用"，而不是抛出让整条运行致命失败的 {@code BusinessException}。</p>
     */
    private static boolean isKnowledgeToolWithoutServerSubject(GraphToolContext context, String toolName) {
        return DrivingKnowledgeTool.NAME.equals(toolName)
                && context.studentScope() == null
                && context.serverSubject() == null;
    }

    /** 门 1：工具名必须由当前角色卡声明。 */
    private static void cardWhitelistCheck(GraphToolContext context, String toolName) {
        if (toolName.isEmpty() || !context.cardWhitelist().contains(toolName)) {
            throw new SecurityException("角色卡未声明该工具，图链路拒绝执行: " + safeName(toolName));
        }
    }

    /** 门 2：工具必须存在于服务端注册表，且其身份归属必须属于当前图。 */
    private static void graphOwnershipCheck(GraphToolContext context, String toolName, Registered registered) {
        GraphToolScope required = requiredScope(toolName);
        if (required == null) {
            return;
        }
        if (registered.kind() == ToolKind.ROLE
                && registered.roleTool().owner() != GraphToolScope.agentTypeOf(required)) {
            throw new SecurityException("工具归属与图身份不一致，拒绝执行: " + safeName(toolName));
        }
    }

    /** 门 3：当前已解析身份必须满足工具范围要求；身份取自已解析 Scope（见 {@code GraphToolContext.toolScope()}）。 */
    private static void scopeCheck(GraphToolContext context, String toolName) {
        GraphToolScope required = requiredScope(toolName);
        if (required == null) {
            return;
        }
        if (!context.toolScope().matches(required)) {
            throw new SecurityException("当前身份范围不允许该工具，拒绝执行: " + safeName(toolName));
        }
    }

    /**
     * 门 4：参数只允许 JSON 对象，字段名必须通过服务端唯一的输入名规则
     * （{@link RoleAgentToolRegistry#validateInputNames(Iterable)}，旧链路与图链路共用）。
     */
    private Map<String, Object> inputSchemaCheck(GraphToolContext context, String toolName, String argsJson) {
        ObjectNode arguments = parseArguments(argsJson);
        Set<String> fieldNames = new LinkedHashSet<>();
        arguments.fieldNames().forEachRemaining(fieldNames::add);
        try {
            roleTools.validateInputNames(fieldNames);
        }
        catch (BusinessException ex) {
            throw new SecurityException(REJECTED_INPUT_MESSAGE + ": " + fieldNames);
        }
        if (context.studentScope() != null) {
            return Map.of();
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        arguments.fields().forEachRemaining(entry -> inputs.put(entry.getKey(), toJavaValue(entry.getValue())));
        return Map.copyOf(inputs);
    }

    /** 门 5：调用原工具。参数就是服务端校验过的内容，没有客户端可以直接改写的通道。 */
    private Object dispatch(GraphToolContext context, String toolName, Registered registered,
                            Map<String, Object> inputs) {
        if (registered.kind() == ToolKind.DRIVING) {
            return registered.drivingTool().execute(new DrivingAgentToolContext(
                    drivingUser(context), studentRequest(context), inputs));
        }
        return registered.roleTool().execute(roleToolContext(context, toolName));
    }

    /**
     * 调用学生链路工具所需的服务端主体。
     *
     * <p>学生上下文用 {@link GraphToolContext#drivingUser()}；角色上下文里唯一会走学生链路的是
     * 公开题库证据 {@code KNOWLEDGE_SEARCH}，它只需要一个"已认证调用者"身份，因此按角色范围
     * 的服务端 id 构造，不接受任何客户端字段。学生专属事实工具在角色上下文里过不了第三道门。</p>
     */
    private static SecurityUser drivingUser(GraphToolContext context) {
        if (context.studentScope() != null) {
            return context.drivingUser();
        }
        AgentScope roleScope = context.roleScope();
        Long serviceId = roleScope.coachId() != null ? roleScope.coachId() : roleScope.schoolId();
        return new SecurityUser(serviceId == null ? 0L : serviceId, "agent", "",
                context.roleCode(), roleScope.schoolId(), true);
    }

    /** 门 6：结果脱敏；{@code null} 结果归一化成空串，绝不把原文交给轨迹或模型。 */
    private String redact(Object raw) {
        if (raw == null) {
            return "";
        }
        String text = raw instanceof String string ? string : serialize(raw);
        return RoleAgentSensitiveDataPolicy.redactModelText(text);
    }

    /**
     * 门 7：写一条 {@code tool} 轨迹事件（§11.2）并<strong>在产生点</strong>发射
     * {@code ai_agent_tool} 结构化日志（§11.5）。
     *
     * <p>结构化 {@code toolCalls} 只带工具名、<strong>脱敏参数的 SHA-256</strong>、是否成功与结果字符数；
     * 工具参数原文与结果原文都不落盘（结果只以脱敏后的 200 字摘要形式出现）。
     * {@code model} 由 recorder 里的 pinned 图模型填充——工具是该模型在该图中选出来的，
     * 而不是凭空造一个模型名。日志字段因此也只来自这条脱敏事件：没有参数、没有结果原文。</p>
     */
    private void recordToolEvent(GraphToolContext context, String toolName, String argsJson,
                                 boolean ok, String redactedResult) {
        AgentTrajectoryRecorder recorder = context.recorder();
        if (recorder == null) {
            return;
        }
        AgentTrajectoryEvent event = recorder.recordTool(toolName, argsJson, ok, redactedResult);
        if (structuredLogger != null) {
            structuredLogger.logToolCall(recorder.runId(), recorder.requestId(), event);
        }
    }

    // ------------------------------------------------------------------
    // 构造期校验（callbacks 路径）
    // ------------------------------------------------------------------

    private List<String> validateRequested(GraphToolContext context, Collection<String> toolNames) {
        if (toolNames == null) {
            throw new IllegalArgumentException("toolNames 不能为空");
        }
        List<String> validated = new ArrayList<>(toolNames.size());
        for (String requested : toolNames) {
            String name = requested == null ? "" : requested.trim();
            cardWhitelistCheck(context, name);
            scopeCheck(context, name);
            Registered registered = requireRegistered(context, name);
            graphOwnershipCheck(context, name, registered);
            validated.add(name);
        }
        return validated;
    }

    // ------------------------------------------------------------------
    // 上下文与目录
    // ------------------------------------------------------------------

    private RoleAgentToolContext roleToolContext(GraphToolContext context, String toolName) {
        AgentScope scope = context.roleScope() != null
                ? context.roleScope()
                : GraphToolScope.agentTypeOf(GraphToolScope.forRoleCode(context.roleCode())) == null
                ? null
                : new AgentScope(GraphToolScope.agentTypeOf(GraphToolScope.forRoleCode(context.roleCode())),
                        null, null, context.roleCode());
        if (scope == null) {
            throw new SecurityException("角色工具缺少服务端角色范围，拒绝执行: " + safeName(toolName));
        }
        RoleAgentAnalysisType analysisType = canonicalAnalysisType(toolName);
        int periodDays = context.periodDays();
        // 本次运行的事实截止点（见 GraphToolContext#factCutoffAt）：AI 运行统计以它为上界，
        // 因此"运行开始预读进事实集的那份计数"与"运行中途这个工具读到的计数"必然是同一批行。
        // 没有运行上下文的嵌入式调用（runTraced 的重载不带截止点）退化为"当时时刻"，
        // 与修复前的活动窗口语义一致——生产图链路一定带值。
        LocalDateTime factCutoffAt = context.factCutoffAt() == null
                ? LocalDateTime.now() : context.factCutoffAt();
        return new RoleAgentToolContext(scope, analysisType, periodDays, false, factCutoffAt);
    }

    /**
     * 学生工具的服务端请求：{@code subject} 与 {@code query} 都取自
     * {@link GraphToolContext} 的<strong>服务端字段</strong>（{@code serverSubject}/
     * {@code serverQuery}，唯一写入者是 {@code AgentGraphExecutionService}），
     * <strong>绝不</strong>取自模型提出的参数——门 4 仍然拒绝 {@code query}/{@code subject}
     * 作为参数名，两者互不冲突：模型一个字段都递不进来，服务端却能给出合法检索词与科目
     * （Task 11 裁定）。
     *
     * <p>{@code KNOWLEDGE_SEARCH} 因此拿到真实检索词（{@code request.goal()} 是它缺失
     * {@code inputs.query} 时的回落），{@code MOCK_EXAM_STATS}/{@code WRONG_BOOK} 也拿到
     * 服务端科目，而不是一个必然抛错的 {@code null}。</p>
     */
    private DrivingAgentRequest studentRequest(GraphToolContext context) {
        Integer windowDays = context.studentScope() == null
                ? context.periodDays()
                : context.studentScope().periodDays();
        return new DrivingAgentRequest(context.serverSubject(), windowDays,
                context.serverQuery(), DEFAULT_TOP_K);
    }

    /**
     * 工具名 -> 该工具在图链路上使用的规范 {@code analysisType}。
     *
     * <p>它只是 {@code RoleAgentToolContext} 的兼容字段，不参与授权判定：目录里同一工具可能出现在
     * 多个分析类型下（{@code COACH_FACTS} 出现在三个教练分析里），这里固定取“以自己的
     * {@code factToolName} 声明该工具”的那个分析类型，保证同一工具在任何调用下的上下文一致。</p>
     */
    public static RoleAgentAnalysisType canonicalAnalysisType(String toolName) {
        if (toolName == null) {
            throw new SecurityException("角色工具缺少服务端分析类型映射，拒绝执行: <blank>");
        }
        return switch (toolName) {
            case "COACH_FACTS" -> RoleAgentAnalysisType.STUDENT_RISK_REVIEW;
            case "SCHOOL_FACTS" -> RoleAgentAnalysisType.OPERATIONS_PULSE;
            case "ADMIN_FACTS" -> RoleAgentAnalysisType.PLATFORM_PULSE;
            case "COACH_THEORY_STATS" -> RoleAgentAnalysisType.STUDENT_RISK_REVIEW;
            case "COACH_THEORY_WEAKNESS" -> RoleAgentAnalysisType.STUDENT_RISK_REVIEW;
            case "COACH_READINESS" -> RoleAgentAnalysisType.EXAM_READINESS;
            case "SCHOOL_COACH_REVIEWS" -> RoleAgentAnalysisType.OPERATIONS_PULSE;
            case "SCHOOL_STUDENT_THEORY" -> RoleAgentAnalysisType.OPERATIONS_PULSE;
            case "SCHOOL_ENROLLMENT_FUNNEL" -> RoleAgentAnalysisType.OPERATIONS_PULSE;
            case "SCHOOL_COACH_LOAD" -> RoleAgentAnalysisType.COACH_LOAD_REVIEW;
            case "ADMIN_ONBOARDING" -> RoleAgentAnalysisType.PLATFORM_PULSE;
            case "ADMIN_ENROLLMENT" -> RoleAgentAnalysisType.PLATFORM_PULSE;
            case "ADMIN_DATA_QUALITY" -> RoleAgentAnalysisType.DATA_QUALITY_REVIEW;
            case "ADMIN_AI_GOVERNANCE" -> RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW;
            default -> throw new SecurityException(
                    "角色工具缺少服务端分析类型映射，拒绝执行: " + safeName(toolName));
        };
    }

    /**
     * 当前上下文里该工具的服务端实现。
     *
     * <p>查表顺序由身份决定：学生上下文只查学生工具注册表；角色上下文只查角色工具注册表。
     * 唯一例外是公开题库证据 {@code KNOWLEDGE_SEARCH}（设计 §4.1：不参与业务事实归属表，
     * 但同样要过四道门）——它在服务端只有一条 RAG 实现，因此四个角色图都解析到同一条实现。</p>
     */
    private Registered registered(GraphToolContext context, String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return null;
        }
        if (GraphToolScope.requiresNoBusinessScope(toolName)) {
            return drivingTools.names().contains(toolName)
                    ? new Registered(ToolKind.DRIVING, drivingTools.require(toolName), null)
                    : null;
        }
        if (context.studentScope() != null) {
            return drivingTools.names().contains(toolName)
                    ? new Registered(ToolKind.DRIVING, drivingTools.require(toolName), null)
                    : null;
        }
        if (context.roleScope() != null) {
            return roleTools.names().contains(toolName)
                    ? new Registered(ToolKind.ROLE, null, roleTools.require(toolName))
                    : null;
        }
        return null;
    }

    private Registered requireRegistered(GraphToolContext context, String toolName) {
        Registered registered = registered(context, toolName);
        if (registered == null) {
            throw new BusinessException("未注册的图工具: " + safeName(toolName));
        }
        return registered;
    }

    private Map<String, ToolDefinition> buildDefinitions() {
        Map<String, ToolDefinition> built = new LinkedHashMap<>();
        for (String name : drivingTools.names()) {
            built.put(name, definitionOf(name));
        }
        for (String name : roleTools.names()) {
            built.put(name, definitionOf(name));
        }
        return Map.copyOf(built);
    }

    private ToolDefinition definitionOf(String name) {
        return DefaultToolDefinition.builder()
                .name(name)
                .description("服务端只读工具 " + name + "；由角色卡声明白名单与当前身份范围共同授权。")
                .inputSchema(inputSchema(name))
                .build();
    }

    /**
     * 工具对模型公布的参数 schema。
     *
     * <p><b>2026-09-19（学员角色真实运行）</b>：这里原本对**所有**工具都用
     * {@code additionalProperties: true}，而门 4（{@link #inputSchemaCheck}）对任何字段名都抛
     * {@code SecurityException}——公布"参数随便给"、执行"给一个就死"，于是模型递一个
     * {@code {"query": …}} 就让整条运行以"未识别的失败类型 SecurityException"收场
     * （实测 runs 243/264）。权限边界没错，错的是<strong>公布的契约与执行的契约不一致</strong>。</p>
     *
     * <p>因此按工具类别给出真实契约：</p>
     * <ul>
     *   <li><strong>学生工具</strong>：参数全部来自服务端（{@code studentRequest(context)}），
     *       模型递什么都不影响取材，因此 schema 明确写"不要参数"（{@code additionalProperties:false}）；</li>
     *   <li><strong>角色工具</strong>：{@code inputSchemaCheck} 会把解析后的参数交给工具，
     *       宽松 schema 是它们的正确契约，保持不变。</li>
     * </ul>
     */
    private String inputSchema(String toolName) {
        if (drivingTools.names().contains(toolName)) {
            return "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                    + "\"type\":\"object\","
                    + "\"description\":\"只读工具 " + toolName
                    + " 不接受参数：检索词与科目由服务端按当前身份与请求构造。\","
                    + "\"properties\":{},"
                    + "\"additionalProperties\":false}";
        }
        return "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"type\":\"object\","
                + "\"description\":\"只读工具 " + toolName + " 的参数；禁止身份、工具与重试字段。\","
                + "\"properties\":{},"
                + "\"additionalProperties\":true}";
    }

    private ObjectNode parseArguments(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return objectMapper.createObjectNode();
        }
        JsonNode parsed;
        try {
            parsed = objectMapper.readTree(argsJson);
        }
        catch (JsonProcessingException ex) {
            throw new SecurityException("工具参数不是合法 JSON 对象");
        }
        if (!(parsed instanceof ObjectNode objectNode)) {
            throw new SecurityException("工具参数必须是 JSON 对象");
        }
        return objectNode;
    }

    private Object toJavaValue(JsonNode value) {
        return objectMapper.convertValue(value, Object.class);
    }

    private String serialize(Object raw) {
        try {
            return objectMapper.writeValueAsString(raw);
        }
        catch (JsonProcessingException ex) {
            throw new BusinessException("工具结果无法安全序列化，已拒绝返回");
        }
    }

    private static String safeName(String toolName) {
        return toolName == null || toolName.isBlank() ? "<blank>" : toolName;
    }

    /** 已注册工具的运行时形状；不会进入任何日志或异常消息。 */
    private record Registered(ToolKind kind, DrivingAgentTool drivingTool, RoleAgentTool roleTool) {

        private Registered {
            Objects.requireNonNull(kind, "kind");
            if (kind == ToolKind.DRIVING) {
                Objects.requireNonNull(drivingTool, "drivingTool");
            }
            else {
                Objects.requireNonNull(roleTool, "roleTool");
            }
        }
    }

    private enum ToolKind {
        DRIVING, ROLE
    }

    /**
     * 一次已授权图工具调用的服务端上下文。
     *
     * <p>身份范围必须由 {@code StudentAgentScopeResolver}/{@code AgentScopeResolver} 在服务端
     * 解析后传入，本记录<strong>不会</strong>从任何客户端字段重新推导身份——这正是 Task 4 遗留的
     * “学生身份校验了却没有传下去”的修正点：Task 7 的专家节点拿到本记录后，直接用
     * {@link GraphToolCallbackFactory#callbacks(GraphToolContext, Collection)} 建工具回调。</p>
     *
     * <p><b>一致性不变量</b>：{@code roleCode} 必须与已解析的 Scope 指向同一身份
     * （角色图：{@code AgentScope.toolScope()}；学生图：{@code StudentScope.toolScope()}）。
     * 否则拒绝构造——门 3 的判定必须与门 5 实际使用的数据边界一致，不允许出现
     * “按教练身份授权、却用管理员范围读取”的组合。</p>
     *
     * @param graphId        当前图 ID；仅用于轨迹归属，四道门都不读它
     * @param roleCode       当前图角色码（服务端 YAML 声明）
     * @param roleScope      服务端解析出的角色范围（学生图为 {@code null}）
     * @param studentScope   服务端解析出的学生本人范围（角色图为 {@code null}）
     * @param cardWhitelist  当前角色卡声明的工具白名单
     * @param recorder       本次运行的轨迹收集器，可为 {@code null}
     * @param serverSubject  <strong>服务端</strong>知识/事实科目（1 或 4，可为 {@code null}）：
     *                       唯一写入者是 {@code AgentGraphExecutionService}，它来自服务端规范化后的
     *                       请求，绝不是模型提出的参数
     * @param serverQuery    <strong>服务端</strong>检索词（可为空串）：同样只由执行服务从
     *                       "目标 + 已确认薄弱项"派生；模型提出的 {@code query}/{@code subject}
     *                       参数仍被门 4 拒绝（见 {@code KnowledgeQueryInputPolicyTest}）
     * @param factCutoffAt  本次运行的<strong>事实截止点</strong>（可为 {@code null}）：由
     *                       {@code AgentGraphExecutionService} 在运行开始时捕获一次，
     *                       {@code biz_ai_agent_run} 上的 AI 运行计数以它为上界，因此模型运行中途
     *                       读到的计数与运行开始预读进事实集的计数必然是同一批行
     *                       （线上 runs 353/357：冻结事实 344、工具输出 345，报告被判成编造数字）。
     *                       它是服务端字段：客户端与模型都无法提供，也不参与任何授权判定。
     */
    public record GraphToolContext(
            String graphId,
            String roleCode,
            AgentScope roleScope,
            StudentAgentScopeResolver.StudentScope studentScope,
            Set<String> cardWhitelist,
            AgentTrajectoryRecorder recorder,
            Integer serverSubject,
            String serverQuery,
            LocalDateTime factCutoffAt,
            Integer resolvedPeriodDays) {

        public GraphToolContext(
                String graphId,
                String roleCode,
                AgentScope roleScope,
                StudentAgentScopeResolver.StudentScope studentScope,
                Set<String> cardWhitelist,
                AgentTrajectoryRecorder recorder,
                Integer serverSubject,
                String serverQuery,
                LocalDateTime factCutoffAt) {
            this(graphId, roleCode, roleScope, studentScope, cardWhitelist, recorder,
                    serverSubject, serverQuery, factCutoffAt,
                    studentScope == null ? null : studentScope.periodDays());
        }

        public GraphToolContext {
            if (graphId == null || graphId.isBlank()) {
                throw new IllegalArgumentException("graphId 不能为空");
            }
            if (roleCode == null || roleCode.isBlank()) {
                throw new IllegalArgumentException("roleCode 不能为空");
            }
            if (roleScope == null && studentScope == null) {
                throw new IllegalArgumentException("图工具上下文必须携带服务端解析出的身份范围");
            }
            if (roleScope != null && studentScope != null) {
                throw new IllegalArgumentException("图工具上下文只能携带一种身份范围");
            }
            GraphToolScope scopeIdentity = roleScope != null
                    ? roleScope.toolScope()
                    : studentScope.toolScope();
            GraphToolScope codeIdentity;
            try {
                codeIdentity = GraphToolScope.forRoleCode(roleCode);
            }
            catch (SecurityException ex) {
                throw new SecurityException("图工具上下文的角色码与已解析身份不匹配: " + roleCode);
            }
            if (scopeIdentity != codeIdentity) {
                throw new SecurityException("图工具上下文的角色码与已解析身份不匹配: " + roleCode);
            }
            if (serverSubject != null && serverSubject != 1 && serverSubject != 4) {
                throw new IllegalArgumentException("服务端知识科目只能是 1 或 4");
            }
            serverQuery = serverQuery == null ? "" : serverQuery;
            cardWhitelist = cardWhitelist == null ? Set.of() : Set.copyOf(cardWhitelist);
        }

        public static GraphToolContext of(String graphId,
                                          String roleCode,
                                          AgentScope roleScope,
                                          StudentAgentScopeResolver.StudentScope studentScope,
                                          Collection<String> cardWhitelist) {
            return of(graphId, roleCode, roleScope, studentScope, cardWhitelist, null);
        }

        public static GraphToolContext of(String graphId,
                                          String roleCode,
                                          AgentScope roleScope,
                                          StudentAgentScopeResolver.StudentScope studentScope,
                                          Collection<String> cardWhitelist,
                                          AgentTrajectoryRecorder recorder) {
            return of(graphId, roleCode, roleScope, studentScope, cardWhitelist, recorder,
                    null, "", null);
        }

        /**
         * 完整工厂：额外携带<strong>服务端</strong>知识输入（subject + query）。
         *
         * <p>生产调用方只有一个：{@code AgentGraphRegistry} 把
         * {@code AgentGraphExecutionService} 算出的 {@link KnowledgeInputs} 原样带进来。
         * 其余（不含服务端知识输入的）装配走上面的重载，字段取 {@code null}/空串，
         * 行为与 Task 7 之前完全一致。</p>
         */
        public static GraphToolContext of(String graphId,
                                          String roleCode,
                                          AgentScope roleScope,
                                          StudentAgentScopeResolver.StudentScope studentScope,
                                          Collection<String> cardWhitelist,
                                          AgentTrajectoryRecorder recorder,
                                          Integer serverSubject,
                                          String serverQuery) {
            return of(graphId, roleCode, roleScope, studentScope, cardWhitelist, recorder,
                    serverSubject, serverQuery, null);
        }

        /**
         * 完整工厂，并带上<strong>本次运行的事实截止点</strong>（见 {@link #factCutoffAt()}）。
         *
         * <p>生产调用方只有一个：{@code AgentGraphRegistry#runTraced} 把执行服务在运行开始时
         * 捕获的那一个值原样搬进来；没有运行上下文的嵌入式调用走上面的重载（{@code null}，
         * 由工具适配器退化为"当时时刻"）。</p>
         */
        public static GraphToolContext of(String graphId,
                                          String roleCode,
                                          AgentScope roleScope,
                                          StudentAgentScopeResolver.StudentScope studentScope,
                                          Collection<String> cardWhitelist,
                                          AgentTrajectoryRecorder recorder,
                                          Integer serverSubject,
                                          String serverQuery,
                                          LocalDateTime factCutoffAt) {
            return of(graphId, roleCode, roleScope, studentScope, cardWhitelist, recorder,
                    serverSubject, serverQuery, factCutoffAt,
                    studentScope == null ? null : studentScope.periodDays());
        }

        /**
         * 完整工厂（SPEC-02A FR-2A-01）：额外携带服务端唯一解析出的统计窗口 {@code periodDays}，
         * 确保预读事实与运行中工具调用始终使用同一窗口。
         */
        public static GraphToolContext of(String graphId,
                                          String roleCode,
                                          AgentScope roleScope,
                                          StudentAgentScopeResolver.StudentScope studentScope,
                                          Collection<String> cardWhitelist,
                                          AgentTrajectoryRecorder recorder,
                                          Integer serverSubject,
                                          String serverQuery,
                                          LocalDateTime factCutoffAt,
                                          Integer periodDays) {
            Set<String> declared = new LinkedHashSet<>();
            if (cardWhitelist != null) {
                for (String tool : cardWhitelist) {
                    String name = tool == null ? "" : tool.trim();
                    if (name.isEmpty()) {
                        throw new SecurityException("角色卡声明了空工具名，图链路拒绝");
                    }
                    declared.add(name);
                }
            }
            Integer effectivePeriod = periodDays != null
                    ? Integer.valueOf(com.jiakao.ydt.agent.scope.AgentWindowResolver.resolve(periodDays))
                    : (studentScope == null ? null : studentScope.periodDays());
            return new GraphToolContext(graphId, roleCode, roleScope, studentScope,
                    Set.copyOf(declared), recorder, serverSubject, serverQuery, factCutoffAt, effectivePeriod);
        }

        /**
         * 本次工具授权的身份标签：<strong>取自已解析的 Scope</strong>，不是再按角色码查一次表。
         *
         * <p>门 3 判定与实际执行（门 5 用 {@link #roleScope()}/{@link #studentScope()} 取数）因此
         * 建立在同一个事实上；构造期的不变量保证 {@link #roleCode()} 与它一致。</p>
         */
        public GraphToolScope toolScope() {
            return roleScope != null ? roleScope.toolScope() : studentScope.toolScope();
        }

        /**
         * 绑定本卡片声明的工具集合作为生效白名单，其余运行级身份<strong>与服务端知识输入</strong>
         * 原样保留。
         *
         * <p>{@link GraphToolCallbackFactory#callbacks(GraphToolContext, Collection)} 用它实现
         * “门 1 = 工具在该卡片的 {@code tools} 里声明过”。</p>
         */
        public GraphToolContext withCardWhitelist(Collection<String> declaredTools) {
            return of(graphId, roleCode, roleScope, studentScope, declaredTools, recorder,
                    serverSubject, serverQuery, factCutoffAt, resolvedPeriodDays);
        }

        /** 该上下文对应的唯一统计窗口（SPEC-02A FR-2A-01）。 */
        public int periodDays() {
            if (resolvedPeriodDays != null) {
                return resolvedPeriodDays;
            }
            return studentScope == null ? DEFAULT_PERIOD_DAYS : studentScope.periodDays();
        }

        /** 学生工具需要的 {@link com.jiakao.ydt.security.SecurityUser}；服务端按本人 id 重建。 */
        public com.jiakao.ydt.security.SecurityUser drivingUser() {
            StudentAgentScopeResolver.StudentScope scope = studentScope;
            if (scope == null) {
                throw new SecurityException("非学生图上下文不得调用学生工具");
            }
            return new com.jiakao.ydt.security.SecurityUser(
                    scope.userId(), "student", "", StudentAgentScopeResolver.STUDENT_ROLE_CODE, null, true);
        }
    }

    /**
     * 暴露给专家的 {@link ToolCallback}：构造期已过前三道门，{@code call} 时过第四道门
     * 并调用原工具。
     */
    private record GraphToolCallback(GraphToolCallbackFactory factory,
                                     GraphToolContext context,
                                     String toolName) implements ToolCallback {

        private GraphToolCallback {
            Objects.requireNonNull(factory, "factory");
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(toolName, "toolName");
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return factory.requireDefinition(toolName);
        }

        @Override
        public String call(String toolInput) {
            return factory.call(toolInput, context, toolName);
        }
    }
}
