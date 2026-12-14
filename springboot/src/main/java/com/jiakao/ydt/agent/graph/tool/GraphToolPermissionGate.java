package com.jiakao.ydt.agent.graph.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 图链路工具统一权限门（门 1–4 + 门 4.5）。
 */
public final class GraphToolPermissionGate {

    private static final String REJECTED_INPUT_MESSAGE = "Tool 输入包含客户端可控字段";

    /** 角色图缺少服务端科目时，知识检索的<strong>诚实</strong>结果（裁定 P46，绝不是异常）。 */
    public static final String KNOWLEDGE_WITHOUT_SUBJECT =
            "题库检索不可用：本次运行没有服务端科目（当前角色图不提供科目语义），"
                    + "因此没有可引用的题库证据，请明确写出证据缺失。";

    private final GraphToolDefinitions definitions;
    private final RoleAgentToolRegistry roleTools;
    private final ObjectMapper objectMapper;

    public GraphToolPermissionGate(GraphToolDefinitions definitions,
                                   RoleAgentToolRegistry roleTools,
                                   ObjectMapper objectMapper) {
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.roleTools = Objects.requireNonNull(roleTools, "roleTools");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /**
     * 构造期校验（门 1–3）：验证卡片声明的所有工具名是否都在白名单、Scope 与本图注册表内。
     */
    public List<String> authorizeConstruction(GraphToolCallbackFactory.GraphToolContext context,
                                              Collection<String> toolNames) {
        Objects.requireNonNull(context, "context");
        if (toolNames == null) {
            throw new IllegalArgumentException("toolNames 不能为空");
        }
        List<String> validated = new ArrayList<>(toolNames.size());
        for (String requested : toolNames) {
            String name = requested == null ? "" : requested.trim();
            cardWhitelistCheck(context, name);
            scopeCheck(context, name);
            GraphToolDefinitions.RegisteredTool registered = definitions.requireRegistered(context, name);
            graphOwnershipCheck(name, registered);
            validated.add(name);
        }
        return validated;
    }

    /**
     * 调用期校验（门 1–4 + 门 4.5）：任一道门失败立即抛出异常，确保下游原工具调用次数为 0。
     */
    public AuthorizedToolCall authorizeInvocation(GraphToolCallbackFactory.GraphToolContext context,
                                                  String toolName,
                                                  String argsJson) {
        Objects.requireNonNull(context, "context");
        String name = toolName == null ? "" : toolName.trim();
        // 门 1：角色卡声明白名单。
        cardWhitelistCheck(context, name);
        // 门 2/3：当前身份 Scope 与工具归属当前图（Scope 先于注册表查表）。
        scopeCheck(context, name);
        GraphToolDefinitions.RegisteredTool registered = definitions.requireRegistered(context, name);
        graphOwnershipCheck(name, registered);
        // 门 4：输入 schema / 客户端可控字段拒绝。
        Map<String, Object> inputs = inputSchemaCheck(context, argsJson);
        // 门 4.5（裁定 P46）：角色图没有服务端科目语义时给出诚实降级结果。
        if (isKnowledgeToolWithoutServerSubject(context, name)) {
            return new AuthorizedToolCall(registered, inputs, true, KNOWLEDGE_WITHOUT_SUBJECT);
        }
        return new AuthorizedToolCall(registered, inputs, false, null);
    }

    private static boolean isKnowledgeToolWithoutServerSubject(GraphToolCallbackFactory.GraphToolContext context,
                                                               String toolName) {
        return DrivingKnowledgeTool.NAME.equals(toolName)
                && context.studentScope() == null
                && context.serverSubject() == null;
    }

    /** 门 1：工具名必须由当前角色卡声明。 */
    private static void cardWhitelistCheck(GraphToolCallbackFactory.GraphToolContext context, String toolName) {
        if (toolName.isEmpty() || !context.cardWhitelist().contains(toolName)) {
            throw new SecurityException(
                    "角色卡未声明该工具，图链路拒绝执行: " + GraphToolDefinitions.safeName(toolName));
        }
    }

    /** 门 2：当前已解析身份必须满足工具范围要求。 */
    private static void scopeCheck(GraphToolCallbackFactory.GraphToolContext context, String toolName) {
        GraphToolScope required = GraphToolDefinitions.requiredScope(toolName);
        if (required == null) {
            return;
        }
        if (!context.toolScope().matches(required)) {
            throw new SecurityException(
                    "当前身份范围不允许该工具，拒绝执行: " + GraphToolDefinitions.safeName(toolName));
        }
    }

    /** 门 3：工具归属必须与当前图身份一致。 */
    private static void graphOwnershipCheck(String toolName, GraphToolDefinitions.RegisteredTool registered) {
        GraphToolScope required = GraphToolDefinitions.requiredScope(toolName);
        if (required == null) {
            return;
        }
        if (registered.kind() == GraphToolDefinitions.ToolKind.ROLE
                && registered.roleTool().owner() != GraphToolScope.agentTypeOf(required)) {
            throw new SecurityException(
                    "工具归属与图身份不一致，拒绝执行: " + GraphToolDefinitions.safeName(toolName));
        }
    }

    /** 门 4：参数只允许 JSON 对象，字段名必须通过服务端唯一的输入名规则。 */
    private Map<String, Object> inputSchemaCheck(GraphToolCallbackFactory.GraphToolContext context, String argsJson) {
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

    public record AuthorizedToolCall(
            GraphToolDefinitions.RegisteredTool tool,
            Map<String, Object> inputs,
            boolean skippedWithoutServerSubject,
            String skipMessage) {

        public AuthorizedToolCall {
            Objects.requireNonNull(tool, "tool");
            inputs = inputs == null ? Map.of() : Map.copyOf(inputs);
        }
    }
}
