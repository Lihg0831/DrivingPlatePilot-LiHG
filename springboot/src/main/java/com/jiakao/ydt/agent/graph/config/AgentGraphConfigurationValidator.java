package com.jiakao.ydt.agent.graph.config;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.config.AiAgentProperties;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动期 fail-fast 校验 YAML 图注册表；任何一条不满足都抛出带
 * {@code graphId} 与字段路径的 {@link IllegalStateException}，绝不运行时跳过坏图。
 *
 * <p>校验顺序固定为：identity → closed targets → final author → output keys → prompts →
 * tools → feature-flag mapping。</p>
 *
 * <p>两条规则由加载层承担，因为它们只能从原始 YAML 键名判断（record 里没有对应组件）：
 * camelCase 键（{@code isFinalAuthor}/{@code outputKey}、缺失的 {@code is_final_author}）
 * 与 supervisor 块里的 {@code tools}/{@code output_key} 都由
 * {@link AgentGraphConfigurationLoader} 的严格绑定拒绝。</p>
 */
public final class AgentGraphConfigurationValidator {

    private static final String REGISTRY_NAME = "agent-graphs.yml";
    private static final String FINISH_TARGET = "FINISH";
    private static final String STUDENT_ROLE = "STUDENT";
    private static final String ROLE_AGENT_TYPE_PATH = "graphs[].agentType";
    private static final String TARGETS_PATH = "graphs[].supervisor.allowed_targets";

    /** roleCode → agentType 的固定配对；只有这四对是合法身份。 */
    private static final Map<String, String> ROLE_AGENT_TYPES = Map.of(
            STUDENT_ROLE, "STUDENT_DRIVING",
            "COACH", "COACH_TEACHING",
            "SCHOOL", "SCHOOL_OPERATION",
            "ADMIN", "ADMIN_GOVERNANCE");

    /** 公开题库知识证据，不参与业务事实工具归属表（设计 §4.1）。 */
    private static final Set<String> PUBLIC_EVIDENCE_TOOLS = Set.of(DrivingKnowledgeTool.NAME);

    private static final Pattern CONTRACT_PLACEHOLDER = Pattern.compile("\\$\\{contract:[^}]*}");
    private static final Pattern PROMPT_PLACEHOLDER = Pattern.compile("\\{[^{}]+}");

    private final Set<String> drivingToolNames;
    private final Set<String> roleToolNames;
    private final Map<String, Boolean> featureFlagsByAgentType;

    public AgentGraphConfigurationValidator(Collection<String> drivingToolNames,
                                            Collection<String> roleToolNames,
                                            Map<String, Boolean> featureFlagsByAgentType) {
        this.drivingToolNames = immutableNames(drivingToolNames, "drivingToolNames");
        this.roleToolNames = immutableNames(roleToolNames, "roleToolNames");
        this.featureFlagsByAgentType = Map.copyOf(
                Objects.requireNonNull(featureFlagsByAgentType, "featureFlagsByAgentType"));
    }

    /**
     * 从既有 {@link AiAgentProperties} 开关派生图开关映射，不新增配置键：
     * {@code STUDENT_DRIVING} 用 {@code ai.agent.enabled}，三个角色图用
     * {@code ai.agent.role-agents.enabled} 与各自 coach/school/admin 开关。
     */
    public static Map<String, Boolean> featureFlags(AiAgentProperties properties) {
        Objects.requireNonNull(properties, "properties");
        AiAgentProperties.RoleAgents roleAgents = properties.getRoleAgents();
        Map<String, Boolean> flags = new LinkedHashMap<>();
        flags.put(ROLE_AGENT_TYPES.get(STUDENT_ROLE), properties.isEnabled());
        for (RoleAgentType roleAgentType : RoleAgentType.values()) {
            flags.put(roleAgentType.agentType(), roleAgents.enabledFor(roleAgentType));
        }
        return Map.copyOf(flags);
    }

    /** 校验整份注册表；空注册表也视为配置错误。 */
    public void validate(List<AgentGraphDefinition> definitions) {
        if (definitions == null || definitions.isEmpty()) {
            throw new IllegalStateException(REGISTRY_NAME + " 校验失败: 未注册任何图定义");
        }
        definitions.forEach(this::validate);
    }

    /** 按固定顺序校验单张图。 */
    public void validate(AgentGraphDefinition definition) {
        if (definition == null) {
            throw new IllegalStateException(REGISTRY_NAME + " 校验失败: 存在空图定义");
        }
        validateIdentity(definition);
        validateClosedTargets(definition);
        validateFinalAuthor(definition);
        validateDagDependencies(definition);
        validateOutputKeys(definition);
        validatePrompts(definition);
        validateTools(definition);
        validateFeatureFlagMapping(definition);
    }

    private void validateIdentity(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        if (isBlank(graphId)) {
            throw fail(graphId, "graphs[].graphId", "不能为空");
        }
        String roleCode = definition.roleCode();
        if (isBlank(roleCode)) {
            throw fail(graphId, "graphs[].roleCode", "不能为空");
        }
        String agentType = definition.agentType();
        if (isBlank(agentType)) {
            throw fail(graphId, ROLE_AGENT_TYPE_PATH, "不能为空");
        }
        String expectedAgentType = ROLE_AGENT_TYPES.get(roleCode);
        if (expectedAgentType == null) {
            throw fail(graphId, "graphs[].roleCode", "不是受支持的角色: " + roleCode);
        }
        if (!expectedAgentType.equals(agentType)) {
            throw fail(graphId, ROLE_AGENT_TYPE_PATH,
                    "与 roleCode " + roleCode + " 不匹配（应为 " + expectedAgentType + "，实际 " + agentType + "）");
        }
        if (definition.supervisor() == null) {
            throw fail(graphId, "graphs[].supervisor", "不能为空");
        }
        if (definition.experts() == null || definition.experts().isEmpty()) {
            throw fail(graphId, "graphs[].experts", "不能为空");
        }
        if (definition.guardrails() == null) {
            throw fail(graphId, "graphs[].guardrails", "不能为空");
        }
    }

    private void validateClosedTargets(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        AgentGraphDefinition.Supervisor supervisor = definition.supervisor();
        if (isBlank(supervisor.name())) {
            throw fail(graphId, "graphs[].supervisor.name", "不能为空");
        }

        Set<String> expertNames = new LinkedHashSet<>();
        for (int index = 0; index < definition.experts().size(); index++) {
            String name = definition.experts().get(index).name();
            if (isBlank(name)) {
                throw fail(graphId, expertPath(index, "name"), "不能为空");
            }
            if (FINISH_TARGET.equals(name)) {
                throw fail(graphId, expertPath(index, "name"), "不能与终止目标 FINISH 同名");
            }
            if (!expertNames.add(name)) {
                throw fail(graphId, expertPath(index, "name"), "重复: " + name);
            }
        }

        List<String> targets = supervisor.allowedTargets();
        if (targets == null || targets.isEmpty()) {
            throw fail(graphId, TARGETS_PATH, "不能为空（闭集必须显式列出专家与 FINISH）");
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String target : targets) {
            if (isBlank(target)) {
                throw fail(graphId, TARGETS_PATH, "存在空目标");
            }
            if (!seen.add(target)) {
                throw fail(graphId, TARGETS_PATH, "重复: " + target);
            }
            if (!FINISH_TARGET.equals(target) && !expertNames.contains(target)) {
                throw fail(graphId, TARGETS_PATH, "引用了不存在的专家: " + target);
            }
        }
        if (!seen.contains(FINISH_TARGET)) {
            throw fail(graphId, TARGETS_PATH, "缺少终止目标 " + FINISH_TARGET);
        }
    }

    private void validateFinalAuthor(AgentGraphDefinition definition) {
        long finalAuthors = definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .count();
        if (finalAuthors != 1) {
            throw fail(definition.graphId(), "graphs[].experts[].is_final_author",
                    "每张图必须恰好一个 true，当前为 " + finalAuthors + " 个");
        }
    }

    /**
     * SPEC-04 §7: 校验专家 DAG（execution_group / depends_on）：
     * 1) depends_on 只能引用本图内已声明专家，禁止空依赖、重复依赖与自依赖；
     * 2) 最终作者必须位于最后阶段，不能被任何其他专家依赖；
     * 3) 依赖图必须为无环 DAG（检测到环即启动期 fail-fast）。
     */
    private void validateDagDependencies(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        Map<String, AgentGraphDefinition.Expert> byName = new LinkedHashMap<>();
        String finalAuthorName = null;
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            byName.put(expert.name(), expert);
            if (expert.finalAuthor()) {
                finalAuthorName = expert.name();
            }
        }

        for (int index = 0; index < definition.experts().size(); index++) {
            AgentGraphDefinition.Expert expert = definition.experts().get(index);
            if (expert.executionGroup() != null && expert.executionGroup().isBlank()) {
                throw fail(graphId, expertPath(index, "execution_group"), "配置时不能为空白字符串");
            }
            List<String> deps = expert.effectiveDependsOn();
            Set<String> seen = new LinkedHashSet<>();
            for (String dep : deps) {
                if (isBlank(dep)) {
                    throw fail(graphId, expertPath(index, "depends_on"), "存在空依赖");
                }
                if (!seen.add(dep)) {
                    throw fail(graphId, expertPath(index, "depends_on"), "存在重复依赖: " + dep);
                }
                if (dep.equals(expert.name())) {
                    throw fail(graphId, expertPath(index, "depends_on"), "不能依赖自身: " + dep);
                }
                if (!byName.containsKey(dep)) {
                    throw fail(graphId, expertPath(index, "depends_on"), "引用了本图不存在的专家: " + dep);
                }
                if (dep.equals(finalAuthorName)) {
                    throw fail(graphId, expertPath(index, "depends_on"),
                            "不能依赖最终作者 " + finalAuthorName + "（最终作者必须位于最后阶段）");
                }
            }
        }

        // 3-color DFS cycle detection: 0=unvisited, 1=visiting, 2=visited
        Map<String, Integer> state = new LinkedHashMap<>();
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            state.put(expert.name(), 0);
        }
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            if (state.get(expert.name()) == 0) {
                detectCycle(graphId, expert.name(), byName, state);
            }
        }
    }

    private void detectCycle(String graphId,
                             String current,
                             Map<String, AgentGraphDefinition.Expert> byName,
                             Map<String, Integer> state) {
        state.put(current, 1);
        for (String dep : byName.get(current).effectiveDependsOn()) {
            Integer depState = state.get(dep);
            if (depState != null && depState == 1) {
                throw fail(graphId, "graphs[].experts[].depends_on",
                        "存在循环依赖: " + current + " -> " + dep);
            }
            if (depState != null && depState == 0) {
                detectCycle(graphId, dep, byName, state);
            }
        }
        state.put(current, 2);
    }

    private void validateOutputKeys(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int index = 0; index < definition.experts().size(); index++) {
            String outputKey = definition.experts().get(index).outputKey();
            if (isBlank(outputKey)) {
                throw fail(graphId, expertPath(index, "output_key"), "不能为空");
            }
            Integer previous = seen.putIfAbsent(outputKey, index);
            if (previous != null) {
                throw fail(graphId, expertPath(index, "output_key"),
                        "与 experts[" + previous + "] 重复: " + outputKey);
            }
        }
    }

    private void validatePrompts(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        AgentGraphDefinition.Supervisor supervisor = definition.supervisor();
        requirePrompt(graphId, "graphs[].supervisor.system_prompt", supervisor.systemPrompt());
        requirePrompt(graphId, "graphs[].supervisor.instruction", supervisor.instruction());
        for (int index = 0; index < definition.experts().size(); index++) {
            requirePrompt(graphId, expertPath(index, "system_prompt"),
                    definition.experts().get(index).systemPrompt());
        }
    }

    private void validateTools(AgentGraphDefinition definition) {
        String graphId = definition.graphId();
        for (int index = 0; index < definition.experts().size(); index++) {
            AgentGraphDefinition.Expert expert = definition.experts().get(index);
            String path = expertPath(index, "tools");
            if (expert.tools() == null) {
                throw fail(graphId, path, "不能为 null（无工具请写 tools: []）");
            }
            for (String tool : expert.tools()) {
                if (isBlank(tool)) {
                    throw fail(graphId, path, "存在空工具名");
                }
                if (!drivingToolNames.contains(tool) && !roleToolNames.contains(tool)) {
                    throw fail(graphId, path, "引用未注册工具: " + tool);
                }
                String owner = businessOwner(tool);
                if (owner != null && !owner.equals(definition.agentType())) {
                    throw fail(graphId, path, "工具 " + tool + " 归属 " + owner
                            + "，与图 agentType " + definition.agentType() + " 冲突");
                }
            }
        }
    }

    private void validateFeatureFlagMapping(AgentGraphDefinition definition) {
        if (!featureFlagsByAgentType.containsKey(definition.agentType())) {
            throw fail(definition.graphId(), "graphs[].featureFlags",
                    "缺少功能开关映射: " + definition.agentType());
        }
    }

    /**
     * 业务事实工具归属：公开题库证据不参与归属表；学生图事实工具归
     * {@code STUDENT_DRIVING}；角色事实工具归 {@link RoleAgentAnalysisType} 声明的角色。
     */
    private String businessOwner(String tool) {
        if (PUBLIC_EVIDENCE_TOOLS.contains(tool)) {
            return null;
        }
        if (drivingToolNames.contains(tool)) {
            return ROLE_AGENT_TYPES.get(STUDENT_ROLE);
        }
        RoleAgentType owner = RoleAgentAnalysisType.ownerOf(tool);
        return owner == null ? null : owner.agentType();
    }

    private void requirePrompt(String graphId, String path, String prompt) {
        if (isBlank(prompt)) {
            throw fail(graphId, path, "不能为空");
        }
        Matcher contractPlaceholder = CONTRACT_PLACEHOLDER.matcher(prompt);
        if (contractPlaceholder.find()) {
            throw fail(graphId, path, "存在未解析的共享契约占位符: " + contractPlaceholder.group());
        }
        Matcher placeholder = PROMPT_PLACEHOLDER.matcher(prompt);
        if (placeholder.find()) {
            throw fail(graphId, path, "不得包含占位符: " + placeholder.group());
        }
    }

    private static Set<String> immutableNames(Collection<String> names, String field) {
        Objects.requireNonNull(names, field);
        Set<String> copy = new LinkedHashSet<>(names);
        if (copy.contains(null)) {
            throw new IllegalArgumentException(field + " 不得包含 null");
        }
        return Set.copyOf(copy);
    }

    private static String expertPath(int index, String field) {
        return "graphs[].experts[" + index + "]." + field;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static IllegalStateException fail(String graphId, String path, String detail) {
        return new IllegalStateException(REGISTRY_NAME + " 校验失败: graphId=" + graphId
                + ", 字段 " + path + " " + detail);
    }
}
