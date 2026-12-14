package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.common.exception.BusinessException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 14 个角色只读事实工具的唯一静态目录（取代 14 个同形 {@code *Tool} Bean 类）。
 */
public final class RoleToolCatalog {

    private static final List<RoleToolDefinition> DEFINITIONS = List.of(
            new RoleToolDefinition("COACH_FACTS", RoleAgentType.COACH_TEACHING, true),
            new RoleToolDefinition("COACH_THEORY_STATS", RoleAgentType.COACH_TEACHING),
            new RoleToolDefinition("COACH_THEORY_WEAKNESS", RoleAgentType.COACH_TEACHING),
            new RoleToolDefinition("COACH_READINESS", RoleAgentType.COACH_TEACHING),
            new RoleToolDefinition("SCHOOL_FACTS", RoleAgentType.SCHOOL_OPERATION, true),
            new RoleToolDefinition("SCHOOL_COACH_REVIEWS", RoleAgentType.SCHOOL_OPERATION),
            new RoleToolDefinition("SCHOOL_STUDENT_THEORY", RoleAgentType.SCHOOL_OPERATION),
            new RoleToolDefinition("SCHOOL_ENROLLMENT_FUNNEL", RoleAgentType.SCHOOL_OPERATION),
            new RoleToolDefinition("SCHOOL_COACH_LOAD", RoleAgentType.SCHOOL_OPERATION),
            new RoleToolDefinition("ADMIN_FACTS", RoleAgentType.ADMIN_GOVERNANCE, true),
            new RoleToolDefinition("ADMIN_ONBOARDING", RoleAgentType.ADMIN_GOVERNANCE),
            new RoleToolDefinition("ADMIN_ENROLLMENT", RoleAgentType.ADMIN_GOVERNANCE),
            new RoleToolDefinition("ADMIN_DATA_QUALITY", RoleAgentType.ADMIN_GOVERNANCE),
            new RoleToolDefinition("ADMIN_AI_GOVERNANCE", RoleAgentType.ADMIN_GOVERNANCE));

    private static final Map<String, RoleToolDefinition> BY_NAME;
    private static final Set<String> NAMES;

    static {
        Map<String, RoleToolDefinition> indexed = new LinkedHashMap<>(DEFINITIONS.size());
        for (RoleToolDefinition definition : DEFINITIONS) {
            if (indexed.putIfAbsent(definition.name(), definition) != null) {
                throw new IllegalStateException("角色 Agent Tool 目录存在重复名称: " + definition.name());
            }
        }
        BY_NAME = Collections.unmodifiableMap(indexed);
        NAMES = Collections.unmodifiableSet(indexed.keySet());
    }

    private RoleToolCatalog() {
    }

    public static List<RoleToolDefinition> definitions() {
        return DEFINITIONS;
    }

    public static Set<String> names() {
        return NAMES;
    }

    public static boolean contains(String name) {
        if (name == null) {
            return false;
        }
        return BY_NAME.containsKey(name.trim());
    }

    public static Optional<RoleToolDefinition> find(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String normalized = name.trim();
        return normalized.isEmpty() ? Optional.empty() : Optional.ofNullable(BY_NAME.get(normalized));
    }

    public static RoleToolDefinition require(String name) {
        return find(name).orElseThrow(() -> new BusinessException("不支持的角色 Agent Tool"));
    }
}
