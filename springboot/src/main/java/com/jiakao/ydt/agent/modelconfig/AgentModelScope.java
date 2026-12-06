package com.jiakao.ydt.agent.modelconfig;

/**
 * Configuration scope for role-agent model settings (SPEC-01 §11).
 */
public enum AgentModelScope {
    GLOBAL,
    STUDENT,
    COACH,
    SCHOOL,
    ADMIN;

    public boolean isRoleScope() {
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

    public static AgentModelScope parseRoleStrict(String roleCode) {
        AgentModelScope scope = parseStrict(roleCode);
        if (!scope.isRoleScope()) {
            throw new IllegalArgumentException("角色作用域无效");
        }
        return scope;
    }
}
