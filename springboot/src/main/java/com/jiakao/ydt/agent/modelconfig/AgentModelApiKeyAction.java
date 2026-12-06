package com.jiakao.ydt.agent.modelconfig;

/**
 * Explicit API key mutation intent when saving or testing a model configuration (SPEC-01 §14.2).
 */
public enum AgentModelApiKeyAction {
    KEEP,
    REPLACE,
    CLEAR;

    public static AgentModelApiKeyAction parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("API Key 操作类型无效");
        }
        try {
            return AgentModelApiKeyAction.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("API Key 操作类型无效", ex);
        }
    }
}
