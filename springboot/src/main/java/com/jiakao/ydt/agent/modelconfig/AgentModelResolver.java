package com.jiakao.ydt.agent.modelconfig;

/**
 * Resolves the effective immutable model configuration for a role agent run (SPEC-01 §10 / §11).
 */
public interface AgentModelResolver {

    ResolvedAgentModelConfig resolve(String roleCode);

    ResolvedAgentModelConfig resolvePinned(Integer globalRevision, Integer roleRevision, String roleCode);
}
