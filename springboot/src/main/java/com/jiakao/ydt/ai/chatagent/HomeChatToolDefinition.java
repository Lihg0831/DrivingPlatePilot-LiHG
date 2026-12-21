package com.jiakao.ydt.ai.chatagent;

import java.util.Objects;
import java.util.Set;

/**
 * Immutable metadata for one controlled read-only tool exposed to the homepage chat agent.
 *
 * <p>Tool names are strictly backend-internal; only {@link #dataSourceLabel()} and
 * {@link #statusLabel()} are ever surfaced to end users.</p>
 */
public record HomeChatToolDefinition(
        String name,
        Set<String> allowedRoles,
        String dataSourceLabel,
        String statusLabel,
        String description,
        String inputSchema
) {
    public HomeChatToolDefinition {
        name = Objects.requireNonNull(name, "name").trim();
        allowedRoles = Set.copyOf(Objects.requireNonNull(allowedRoles, "allowedRoles"));
        dataSourceLabel = Objects.requireNonNull(dataSourceLabel, "dataSourceLabel").trim();
        statusLabel = Objects.requireNonNull(statusLabel, "statusLabel").trim();
        description = Objects.requireNonNull(description, "description").trim();
        inputSchema = Objects.requireNonNull(inputSchema, "inputSchema").trim();
    }

    public boolean isAllowedForRole(String roleCode) {
        return roleCode != null && allowedRoles.contains(roleCode);
    }
}
