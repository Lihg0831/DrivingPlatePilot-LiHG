package com.jiakao.ydt.agent.role.model;

import java.util.Locale;

public enum RoleAgentType {
    COACH_TEACHING("COACH"),
    SCHOOL_OPERATION("SCHOOL"),
    ADMIN_GOVERNANCE("ADMIN");

    private final String role;

    RoleAgentType(String role) {
        this.role = role;
    }

    public String agentType() {
        return name();
    }

    public static RoleAgentType forRole(String role) {
        if (role == null) {
            throw new IllegalArgumentException("Role must not be null");
        }
        String normalizedRole = role.trim().toUpperCase(Locale.ROOT);
        for (RoleAgentType type : values()) {
            if (type.role.equals(normalizedRole)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unsupported role: " + role);
    }
}
