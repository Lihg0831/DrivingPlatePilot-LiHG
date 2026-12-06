package com.jiakao.ydt.agent.modelconfig.dto;

/**
 * Non-secret summary of a scope revision (SPEC-01 §14.1 / §14.2).
 */
public record ScopeConfigView(
        int revision,
        String providerType,
        String baseUrl,
        String modelName,
        boolean apiKeyConfigured,
        boolean useConfig,
        String updatedBy,
        String updatedAt,
        String changeNote) {
}
