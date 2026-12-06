package com.jiakao.ydt.agent.modelconfig.dto;

import java.util.List;

/**
 * Non-secret effective and override view for a role scope (SPEC-01 §14.1).
 */
public record RoleConfigView(
        String source,
        int revision,
        List<String> overrides,
        String providerType,
        String baseUrl,
        String modelName,
        boolean apiKeyConfigured,
        boolean useConfig,
        String effectiveProviderType,
        String effectiveBaseUrl,
        String effectiveModelName,
        boolean effectiveApiKeyConfigured,
        String updatedBy,
        String updatedAt,
        String changeNote) {
}
