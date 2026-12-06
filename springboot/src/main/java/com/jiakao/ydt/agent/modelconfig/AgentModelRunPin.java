package com.jiakao.ydt.agent.modelconfig;

import java.util.Objects;

/**
 * Non-secret model pinning metadata persisted on {@code biz_ai_agent_run} when a run starts
 * (SPEC-01 §9.2 / §13.2). Never carries API keys or ciphertexts.
 */
public record AgentModelRunPin(
        AgentModelScope scope,
        Integer globalRevision,
        Integer roleRevision,
        String modelName,
        String baseUrl,
        AgentModelConfigSource source) {

    public static AgentModelRunPin from(ResolvedAgentModelConfig resolved) {
        Objects.requireNonNull(resolved, "resolved must not be null");
        return new AgentModelRunPin(
                resolved.scope(),
                resolved.globalRevision(),
                resolved.roleRevision(),
                resolved.modelName(),
                resolved.baseUrl(),
                resolved.source());
    }
}
