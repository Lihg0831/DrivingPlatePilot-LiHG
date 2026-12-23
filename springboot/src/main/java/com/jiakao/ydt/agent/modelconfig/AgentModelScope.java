package com.jiakao.ydt.agent.modelconfig;

/**
 * Configuration scope for workspace role agents and homepage chat agent (SPEC-01 §11, Home Chat §5.1).
 */
public enum AgentModelScope {
    GLOBAL,
    STUDENT,
    COACH,
    SCHOOL,
    ADMIN,
    HOME_CHAT,
    RAG_EMBEDDING;

    /**
     * Returns true for the four workspace role-agent scopes ({@code STUDENT/COACH/SCHOOL/ADMIN}).
     */
    public boolean isWorkspaceRoleScope() {
        return this != GLOBAL && this != HOME_CHAT && this != RAG_EMBEDDING;
    }

    /**
     * Backward-compatible alias for {@link #isWorkspaceRoleScope()}.
     */
    public boolean isRoleScope() {
        return isWorkspaceRoleScope();
    }

    /**
     * Returns true for any non-global scope that can override {@link #GLOBAL} fields,
     * including the four workspace role scopes and {@link #HOME_CHAT}.
     */
    public boolean isOverrideScope() {
        return this != GLOBAL;
    }

    public static AgentModelScope parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("配置作用域无效");
        }
        try {
            return AgentModelScope.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("配置作用域无效", ex);
        }
    }

    public static AgentModelScope parseWorkspaceRoleStrict(String roleCode) {
        AgentModelScope scope = parseStrict(roleCode);
        if (!scope.isWorkspaceRoleScope()) {
            throw new IllegalArgumentException("角色作用域无效");
        }
        return scope;
    }

    public static AgentModelScope parseRoleStrict(String roleCode) {
        return parseWorkspaceRoleStrict(roleCode);
    }
}
