package com.jiakao.ydt.agent.modelconfig;

/**
 * Supported model provider protocols for role agents (SPEC-01 FR-01-10 / §11).
 */
public enum AgentModelProvider {
    OPENAI_COMPATIBLE,
    DASHSCOPE_NATIVE;

    public static AgentModelProvider parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("模型协议类型无效");
        }
        try {
            return AgentModelProvider.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("模型协议类型无效", ex);
        }
    }
}
