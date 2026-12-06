package com.jiakao.ydt.agent.modelconfig.dto;

/**
 * Non-secret view of environment fallback settings (SPEC-01 §14.1).
 */
public record EnvironmentFallbackView(
        boolean configured,
        String provider,
        String baseUrl,
        String modelName,
        boolean apiKeyConfigured) {
}
