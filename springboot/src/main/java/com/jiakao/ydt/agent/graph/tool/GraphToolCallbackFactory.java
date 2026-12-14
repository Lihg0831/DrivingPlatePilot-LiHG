package com.jiakao.ydt.agent.graph.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 图链路工具适配器：门 1–4 与门 4.5 委托给 {@link GraphToolPermissionGate}，
 * 元数据与 schema 查找委托给 {@link GraphToolDefinitions}，本类负责执行（门 5）、脱敏（门 6）与轨迹记录（门 7）。
 */
@Slf4j
@Component
public class GraphToolCallbackFactory {

    /** 角色图没有客户端窗口时的后端缺省天数（与学生图缺省一致）。 */
    public static final int DEFAULT_PERIOD_DAYS = StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS;

    /** 学生图工具上下文里 {@code topK} 的服务端缺省值（与 DrivingAdviceAgentService 一致）。 */
    private static final int DEFAULT_TOP_K = 3;

    public static GraphToolScope requiredScope(String toolName) {
        return GraphToolDefinitions.requiredScope(toolName);
    }

    /**
     * <strong>服务端</strong>知识输入（Task 11 裁定）：科目 + 检索词。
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

    private final ObjectMapper objectMapper;
    private final GraphToolDefinitions definitions;
    private final GraphToolPermissionGate permissionGate;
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
        Objects.requireNonNull(drivingTools, "drivingTools");
        Objects.requireNonNull(roleTools, "roleTools");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.definitions = new GraphToolDefinitions(drivingTools, roleTools);
        this.permissionGate = new GraphToolPermissionGate(this.definitions, roleTools, this.objectMapper);
        this.structuredLogger = structuredLogger;
    }

    // ------------------------------------------------------------------
    // 公开入口
    // ------------------------------------------------------------------

    public String executeForGraph(GraphToolContext context, String toolName) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, null);
    }

    public String executeForGraph(GraphToolContext context, String toolName, String argsJson) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, argsJson);
    }

    public String executeForGraph(String toolName, AgentScope scope, Set<String> cardWhitelist) {
        return executeForGraph(toolName, scope, cardWhitelist, null);
    }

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

    public String executeForGraph(String toolName,
                                  StudentAgentScopeResolver.StudentScope studentScope,
                                  Set<String> cardWhitelist) {
        return executeForGraph(toolName, studentScope, cardWhitelist, null);
    }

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

    public List<ToolCallback> callbacks(GraphToolContext context, Collection<String> toolNames) {
        Objects.requireNonNull(context, "context");
        if (toolNames == null) {
            throw new IllegalArgumentException("toolNames 不能为空");
        }
        GraphToolContext effective = context.withCardWhitelist(toolNames);
        List<String> names = permissionGate.authorizeConstruction(effective, toolNames);
        List<ToolCallback> callbacks = new ArrayList<>(names.size());
        for (String name : names) {
            callbacks.add(new GraphToolCallback(this, effective, name));
        }
        return List.copyOf(callbacks);
    }

    public String call(String argsJson, GraphToolContext context, String toolName) {
        Objects.requireNonNull(context, "context");
        return invoke(context, toolName, argsJson);
    }

    public boolean supports(String toolName) {
        return definitions.supports(toolName);
    }

    public ToolDefinition requireDefinition(String toolName) {
        return definitions.requireDefinition(toolName);
    }

    public static RoleAgentAnalysisType canonicalAnalysisType(String toolName) {
        return GraphToolDefinitions.canonicalAnalysisType(toolName);
    }

    // ------------------------------------------------------------------
    // 授权委托 + 执行 + 脱敏 + 轨迹
    // ------------------------------------------------------------------

    private String invoke(GraphToolContext context, String toolName, String argsJson) {
        String name = toolName == null ? "" : toolName.trim();
        try {
            return invokeGated(context, name, argsJson);
        }
        catch (SecurityException rejected) {
            log.warn("ai_agent_tool_rejected graph={} role={} tool={} reason={}",
                    context.graphId(), context.roleScope(), name, rejected.getMessage());
            throw rejected;
        }
    }

    private String invokeGated(GraphToolContext context, String name, String argsJson) {
        GraphToolPermissionGate.AuthorizedToolCall authorized =
                permissionGate.authorizeInvocation(context, name, argsJson);
        if (authorized.skippedWithoutServerSubject()) {
            AgentTrajectoryRecorder recorder = context.recorder();
            if (recorder != null) {
                var handle = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, name,
                        recorder.currentSpanId(), "跳过工具 " + name);
                recorder.endSpan(handle, AgentTrajectoryEvent.SPAN_SKIPPED, "", "角色图无科目语义");
            }
            recordToolEvent(context, name, argsJson, false, authorized.skipMessage());
            return authorized.skipMessage();
        }
        AgentTrajectoryRecorder recorder = context.recorder();
        AgentTrajectoryRecorder.SpanHandle spanHandle = recorder == null ? null
                : recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, name,
                        recorder.currentSpanId(), "调用工具 " + name);
        String spanStatus = AgentTrajectoryEvent.SPAN_SUCCEEDED;
        String spanErrorCategory = "";
        Object raw;
        try {
            raw = dispatch(context, name, authorized.tool(), authorized.inputs());
        }
        catch (RuntimeException failure) {
            spanStatus = AgentTrajectoryEvent.SPAN_FAILED;
            String classified = DegradedReasonCodeMapper.classifySpanError(failure);
            spanErrorCategory = "UNKNOWN".equals(classified) ? "TOOL_ERROR" : classified;
            recordToolEvent(context, name, argsJson, false, "");
            throw failure;
        }
        finally {
            if (recorder != null && spanHandle != null) {
                recorder.endSpan(spanHandle, spanStatus, spanErrorCategory, "工具调用 " + name);
            }
        }
        String redacted = redact(raw);
        recordToolEvent(context, name, argsJson, true, redacted);
        return redacted;
    }

    private Object dispatch(GraphToolContext context, String toolName,
                            GraphToolDefinitions.RegisteredTool registered,
                            Map<String, Object> inputs) {
        if (registered.kind() == GraphToolDefinitions.ToolKind.DRIVING) {
            return registered.drivingTool().execute(new DrivingAgentToolContext(
                    drivingUser(context), studentRequest(context), inputs));
        }
        return registered.roleTool().execute(roleToolContext(context, toolName));
    }

    private static SecurityUser drivingUser(GraphToolContext context) {
        if (context.studentScope() != null) {
            return context.drivingUser();
        }
        AgentScope roleScope = context.roleScope();
        Long serviceId = roleScope.coachId() != null ? roleScope.coachId() : roleScope.schoolId();
        return new SecurityUser(serviceId == null ? 0L : serviceId, "agent", "",
                context.roleCode(), roleScope.schoolId(), true);
    }

    private String redact(Object raw) {
        if (raw == null) {
            return "";
        }
        String text = raw instanceof String string ? string : serialize(raw);
        return RoleAgentSensitiveDataPolicy.redactModelText(text);
    }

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

    private RoleAgentToolContext roleToolContext(GraphToolContext context, String toolName) {
        AgentScope scope = context.roleScope() != null
                ? context.roleScope()
                : GraphToolScope.agentTypeOf(GraphToolScope.forRoleCode(context.roleCode())) == null
                ? null
                : new AgentScope(GraphToolScope.agentTypeOf(GraphToolScope.forRoleCode(context.roleCode())),
                        null, null, context.roleCode());
        if (scope == null) {
            throw new SecurityException("角色工具缺少服务端角色范围，拒绝执行: " + GraphToolDefinitions.safeName(toolName));
        }
        RoleAgentAnalysisType analysisType = canonicalAnalysisType(toolName);
        int periodDays = context.periodDays();
        LocalDateTime factCutoffAt = context.factCutoffAt() == null
                ? LocalDateTime.now() : context.factCutoffAt();
        return new RoleAgentToolContext(scope, analysisType, periodDays, false, factCutoffAt);
    }

    private DrivingAgentRequest studentRequest(GraphToolContext context) {
        Integer windowDays = context.studentScope() == null
                ? context.periodDays()
                : context.studentScope().periodDays();
        return new DrivingAgentRequest(context.serverSubject(), windowDays,
                context.serverQuery(), DEFAULT_TOP_K);
    }

    private String serialize(Object raw) {
        try {
            return objectMapper.writeValueAsString(raw);
        }
        catch (JsonProcessingException ex) {
            throw new BusinessException("工具结果无法安全序列化，已拒绝返回");
        }
    }

    /**
     * 一次已授权图工具调用的服务端上下文。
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

        public GraphToolScope toolScope() {
            return roleScope != null ? roleScope.toolScope() : studentScope.toolScope();
        }

        public GraphToolContext withCardWhitelist(Collection<String> declaredTools) {
            return of(graphId, roleCode, roleScope, studentScope, declaredTools, recorder,
                    serverSubject, serverQuery, factCutoffAt, resolvedPeriodDays);
        }

        public int periodDays() {
            if (resolvedPeriodDays != null) {
                return resolvedPeriodDays;
            }
            return studentScope == null ? DEFAULT_PERIOD_DAYS : studentScope.periodDays();
        }

        public SecurityUser drivingUser() {
            StudentAgentScopeResolver.StudentScope scope = studentScope;
            if (scope == null) {
                throw new SecurityException("非学生图上下文不得调用学生工具");
            }
            return new SecurityUser(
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
