package com.jiakao.ydt.agent.graph.tool;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 图链路工具元数据、schema 与注册表解析目录（从 {@link GraphToolCallbackFactory} 拆分）。
 */
public final class GraphToolDefinitions {

    private final DrivingAgentToolRegistry drivingTools;
    private final RoleAgentToolRegistry roleTools;
    private final Map<String, ToolDefinition> definitions;

    public GraphToolDefinitions(DrivingAgentToolRegistry drivingTools,
                                RoleAgentToolRegistry roleTools) {
        this.drivingTools = Objects.requireNonNull(drivingTools, "drivingTools");
        this.roleTools = Objects.requireNonNull(roleTools, "roleTools");
        this.definitions = buildDefinitions();
    }

    /**
     * 工具名 -> 该工具唯一所需的身份范围。
     *
     * <p>与 {@link GraphToolScope} 的集合声明保持一致：学生事实工具归学生范围，角色事实工具归
     * 对应角色范围，公开题库证据不参与业务事实归属表（但同样过四道门）。</p>
     */
    public static GraphToolScope requiredScope(String toolName) {
        if (toolName == null) {
            return null;
        }
        return switch (toolName) {
            case "STUDENT_PROFILE", "WRONG_BOOK", "MOCK_EXAM_STATS",
                 "STUDENT_QUESTION_ACTIONS", "STUDENT_PROGRESS" -> GraphToolScope.STUDENT_DRIVING;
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
     * 工具名 -> 该工具在图链路上使用的规范 {@code analysisType}。
     *
     * <p>只是 {@code RoleAgentToolContext} 的兼容字段，不参与授权判定。</p>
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

    /**
     * 当前上下文里该工具的服务端实现；未注册时抛 {@link BusinessException}。
     */
    public RegisteredTool requireRegistered(GraphToolCallbackFactory.GraphToolContext context, String toolName) {
        RegisteredTool registered = registered(context, toolName);
        if (registered == null) {
            throw new BusinessException("未注册的图工具: " + safeName(toolName));
        }
        return registered;
    }

    private RegisteredTool registered(GraphToolCallbackFactory.GraphToolContext context, String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return null;
        }
        if (GraphToolScope.requiresNoBusinessScope(toolName)) {
            return drivingTools.names().contains(toolName)
                    ? new RegisteredTool(ToolKind.DRIVING, drivingTools.require(toolName), null)
                    : null;
        }
        if (context.studentScope() != null) {
            return drivingTools.names().contains(toolName)
                    ? new RegisteredTool(ToolKind.DRIVING, drivingTools.require(toolName), null)
                    : null;
        }
        if (context.roleScope() != null) {
            return roleTools.names().contains(toolName)
                    ? new RegisteredTool(ToolKind.ROLE, null, roleTools.require(toolName))
                    : null;
        }
        return null;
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

    static String safeName(String toolName) {
        return toolName == null || toolName.isBlank() ? "<blank>" : toolName;
    }

    /** 已注册工具的运行时形状；不会进入任何日志或异常消息。 */
    public record RegisteredTool(ToolKind kind, DrivingAgentTool drivingTool, RoleAgentTool roleTool) {

        public RegisteredTool {
            Objects.requireNonNull(kind, "kind");
            if (kind == ToolKind.DRIVING) {
                Objects.requireNonNull(drivingTool, "drivingTool");
            }
            else {
                Objects.requireNonNull(roleTool, "roleTool");
            }
        }
    }

    public enum ToolKind {
        DRIVING, ROLE
    }
}
