package com.jiakao.ydt.agent.modelconfig.dto;

import java.util.List;
import java.util.Map;

/**
 * Non-secret overview of workspace role-agent and homepage chat-agent model configuration
 * (SPEC-01 §14.1, Home Chat §5.1.3).
 */
public record AgentModelOverviewResponse(
        boolean enabled,
        boolean masterKeyConfigured,
        boolean allowedHostsConfigured,
        List<String> allowedHosts,
        EnvironmentFallbackView environmentFallback,
        ScopeConfigView global,
        Map<String, RoleConfigView> roles,
        RoleConfigView homeChat,
        EnvironmentFallbackView homeChatEnvironmentFallback,
        boolean homeChatAgentEnabled,
        RoleConfigView ragEmbedding,
        EnvironmentFallbackView ragEmbeddingEnvironmentFallback,
        boolean ragEnabled) {

    /**
     * Backward-compatible 10-argument constructor for existing callers and Home Chat unit tests.
     */
    public AgentModelOverviewResponse(
            boolean enabled,
            boolean masterKeyConfigured,
            boolean allowedHostsConfigured,
            List<String> allowedHosts,
            EnvironmentFallbackView environmentFallback,
            ScopeConfigView global,
            Map<String, RoleConfigView> roles,
            RoleConfigView homeChat,
            EnvironmentFallbackView homeChatEnvironmentFallback,
            boolean homeChatAgentEnabled) {
        this(enabled, masterKeyConfigured, allowedHostsConfigured, allowedHosts,
                environmentFallback, global, roles, homeChat, homeChatEnvironmentFallback,
                homeChatAgentEnabled, null, null, false);
    }

    /**
     * Backward-compatible 7-argument constructor for existing callers and Stage 1 unit tests.
     */
    public AgentModelOverviewResponse(
            boolean enabled,
            boolean masterKeyConfigured,
            boolean allowedHostsConfigured,
            List<String> allowedHosts,
            EnvironmentFallbackView environmentFallback,
            ScopeConfigView global,
            Map<String, RoleConfigView> roles) {
        this(enabled, masterKeyConfigured, allowedHostsConfigured, allowedHosts,
                environmentFallback, global, roles, null, null, false, null, null, false);
    }
}
