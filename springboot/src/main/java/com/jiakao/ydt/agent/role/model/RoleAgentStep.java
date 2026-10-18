package com.jiakao.ydt.agent.role.model;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** One server-created step in a role-Agent plan. */
public record RoleAgentStep(String toolName, Map<String, Object> input) {

    private static final Set<String> SERVER_INPUT_NAMES = Set.of("periodDays", "retry");

    public RoleAgentStep {
        Objects.requireNonNull(toolName, "toolName");
        if (RoleAgentPlan.ownerOf(toolName) == null) {
            throw new IllegalArgumentException("unsupported role-Agent Tool");
        }
        input = Map.copyOf(input == null ? Map.of() : input);
        if (!SERVER_INPUT_NAMES.containsAll(input.keySet())) {
            throw new IllegalArgumentException("unsupported role-Agent step input");
        }
        Object periodDays = input.get("periodDays");
        if (periodDays != null
                && (!(periodDays instanceof Integer) || (Integer) periodDays < 1 || (Integer) periodDays > 365)) {
            throw new IllegalArgumentException("periodDays must be in 1..365");
        }
        Object retry = input.get("retry");
        if (retry != null && !(retry instanceof Boolean)) {
            throw new IllegalArgumentException("retry must be boolean");
        }
    }

    public boolean retry() {
        return Boolean.TRUE.equals(input.get("retry"));
    }

    static RoleAgentType ownerOf(String toolName) {
        return RoleAgentAnalysisType.ownerOf(toolName);
    }
}
