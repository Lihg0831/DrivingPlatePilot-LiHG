package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Whitelists fixed read-only role-Agent Tools. */
@Component
public final class RoleAgentToolRegistry {

    private static final Map<String, Set<Integer>> THEORY_SUBJECTS = Map.of(
            "COACH_THEORY_STATS", Set.of(1, 4),
            "COACH_THEORY_WEAKNESS", Set.of(1, 4),
            "COACH_READINESS", Set.of(1, 4),
            "SCHOOL_STUDENT_THEORY", Set.of(1, 4));
    private static final Set<String> IDENTITY_OVERRIDE_NAMES = Set.of(
            "id", "ids", "idlist", "user", "userid", "userids", "targetuserid",
            "studentid", "studentids", "studentidlist", "coachid", "coachids", "coachidlist",
            "schoolid", "schoolids", "schoolidlist");
    private static final Set<String> CLIENT_CONTROLLED_INPUT_NAMES = Set.of(
            "tool", "toolname", "subject", "subjects", "sql", "query",
            "action", "command", "operation", "write", "insert", "update", "delete",
            "retry", "retries", "retrycontrol", "retryflag");
    private static final Set<String> RETRY_CONTROL_INPUT_NAMES = Set.of(
            "retry", "retries", "retrycontrol", "retryflag");
    /**
     * 写操作动词前缀。{@code write}/{@code insert}/{@code update}/{@code delete} 已在
     * {@link #CLIENT_CONTROLLED_INPUT_NAMES} 里精确列出，这里补齐其余常见写动词的前缀族
     * （{@code notifyStudent}、{@code approveEnrollment} 等），供图链路与旧链路共用同一套规则。
     */
    private static final List<String> WRITE_MARKERS = List.of(
            "notify", "approve", "send", "assign", "create", "delete", "update", "write", "insert", "remove");
    private final Map<String, RoleAgentTool> tools;

    @Autowired
    public RoleAgentToolRegistry(RoleAgentFactReader reader) {
        this(catalogTools(Objects.requireNonNull(reader, "reader")));
    }

    public RoleAgentToolRegistry(List<RoleAgentTool> registeredTools) {
        Objects.requireNonNull(registeredTools, "registeredTools");
        Map<String, RoleAgentTool> collected = new HashMap<>();
        for (RoleAgentTool tool : registeredTools) {
            if (tool == null || tool.name() == null) {
                throw new BusinessException("不支持的角色 Agent Tool");
            }
            RoleAgentType expectedOwner = RoleAgentAnalysisType.ownerOf(tool.name());
            if (!RoleToolCatalog.contains(tool.name()) || expectedOwner == null) {
                throw new BusinessException("不支持的角色 Agent Tool");
            }
            if (tool.owner() != expectedOwner) {
                throw new BusinessException("角色 Agent Tool 归属不匹配");
            }
            if (collected.putIfAbsent(tool.name(), tool) != null) {
                throw new BusinessException("角色 Agent Tool 名称重复");
            }
        }
        tools = Map.copyOf(collected);
    }

    private static List<RoleAgentTool> catalogTools(RoleAgentFactReader reader) {
        return RoleToolCatalog.definitions().stream()
                .map(definition -> (RoleAgentTool) new CatalogRoleAgentTool(definition, reader))
                .toList();
    }

    /** 已注册的 Tool 名称只读视图（不可变），供启动期图注册表校验使用。 */
    public Set<String> names() {
        return tools.keySet();
    }

    /**
     * 取已注册的 Tool（只读查询，不执行，也不做 analysisType 门控）。
     *
     * <p>图链路的授权由 {@code GraphToolCallbackFactory} 的四道门负责；本方法只回答
     * “这个服务端工具是否已注册”，因此从不读取 {@code analysisType.fixedToolNames}。</p>
     *
     * @throws BusinessException 名称为空或未注册
     */
    public RoleAgentTool require(String name) {
        String normalized = name == null ? null : name.trim();
        RoleAgentTool tool = normalized == null || normalized.isEmpty() ? null : tools.get(normalized);
        if (tool == null) {
            throw new BusinessException("不支持的角色 Agent Tool");
        }
        return tool;
    }

    public RoleAgentFactBundle execute(String toolName, RoleAgentToolContext context) {
        if (toolName == null || context == null) {
            throw new BusinessException("不支持的角色 Agent Tool");
        }
        RoleAgentTool tool = tools.get(toolName);
        if (tool == null) {
            throw new BusinessException("不支持的角色 Agent Tool");
        }
        if (tool.owner() != context.scope().agentType()
                || context.analysisType().roleAgentType() != context.scope().agentType()
                || (!context.analysisType().factToolName().equals(toolName)
                && !context.analysisType().fixedToolNames().contains(toolName))) {
            throw new BusinessException(403, "当前角色不允许该 Tool");
        }
        return tool.execute(context);
    }

    public RoleAgentFactBundle execute(String toolName, RoleAgentToolContext context, Iterable<String> inputNames) {
        validateInputNames(inputNames);
        return execute(toolName, context);
    }

    /** Server-owned subject constraint for theory Tools until concrete fact adapters are added. */
    public static Set<Integer> serverOwnedTheorySubjects(String toolName) {
        Set<Integer> subjects = THEORY_SUBJECTS.get(toolName);
        if (subjects == null) {
            throw new BusinessException("不支持的理论 Tool");
        }
        return subjects;
    }

    /**
     * Validates an input schema without accepting arbitrary values into Tool execution.
     *
     * <p>这是工具输入字段名的<strong>唯一</strong>服务端规则：旧的 {@code RoleAgentExecutor} 链路与
     * Task 6 的图链路（{@code GraphToolCallbackFactory} 门 4）都调用它，两套入口因此不会漂移。</p>
     */
    public void validateInputNames(Iterable<String> inputNames) {
        if (inputNames == null) {
            throw new BusinessException("不支持的角色 Agent Tool 输入");
        }
        for (String inputName : inputNames) {
            String normalized = inputName == null ? "" : inputName
                    .replaceAll("[^A-Za-z0-9]", "")
                    .toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) {
                throw new BusinessException("不支持的角色 Agent Tool 输入");
            }
            if (RETRY_CONTROL_INPUT_NAMES.contains(normalized) || normalized.startsWith("retry")) {
                throw new BusinessException("不允许客户端控制重试");
            }
            if (IDENTITY_OVERRIDE_NAMES.contains(normalized)
                    || CLIENT_CONTROLLED_INPUT_NAMES.contains(normalized)
                    || isScopedIdentityName(normalized)) {
                throw new BusinessException("不允许指定人员或组织范围");
            }
            for (String marker : WRITE_MARKERS) {
                if (normalized.startsWith(marker)) {
                    throw new BusinessException("不允许写操作类输入");
                }
            }
        }
    }

    private boolean isScopedIdentityName(String normalized) {
        return normalized.matches("(target)?(user|student|coach|school|person)(id|ids|idlist)")
                || normalized.matches("(org|organization)(id|ids|idlist)");
    }

    private record CatalogRoleAgentTool(
            RoleToolDefinition definition,
            RoleAgentFactReader reader) implements RoleAgentTool {

        private CatalogRoleAgentTool {
            Objects.requireNonNull(definition, "definition");
            Objects.requireNonNull(reader, "reader");
        }

        @Override
        public String name() {
            return definition.name();
        }

        @Override
        public RoleAgentType owner() {
            return definition.owner();
        }

        @Override
        public RoleAgentFactBundle execute(RoleAgentToolContext context) {
            Objects.requireNonNull(context, "context");
            if (definition.legacyFact()) {
                return reader.read(context.scope(), context.analysisType(),
                        context.periodDays(), context.factCutoffAt());
            }
            return reader.read(definition.name(), context.scope(), context.analysisType(),
                    context.periodDays(), context.retry(), context.factCutoffAt());
        }
    }
}
