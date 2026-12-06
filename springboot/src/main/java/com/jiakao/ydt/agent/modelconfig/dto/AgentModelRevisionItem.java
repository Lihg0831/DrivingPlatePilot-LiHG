package com.jiakao.ydt.agent.modelconfig.dto;

import java.util.List;

/**
 * Single non-secret revision history entry (SPEC-01 §14.4).
 */
public record AgentModelRevisionItem(
        int revision,
        String providerType,
        String baseUrl,
        String modelName,
        boolean apiKeyConfigured,
        boolean useConfig,
        List<String> changedFields,
        String changeNote,
        String updatedBy,
        String updatedAt) {
}
