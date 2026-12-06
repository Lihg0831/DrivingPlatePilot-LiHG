package com.jiakao.ydt.agent.modelconfig.dto;

import java.util.List;
import java.util.Map;

/**
 * Non-secret overview of four-role Agent model configuration (SPEC-01 §14.1).
 */
public record AgentModelOverviewResponse(
        boolean enabled,
        boolean masterKeyConfigured,
        boolean allowedHostsConfigured,
        List<String> allowedHosts,
        EnvironmentFallbackView environmentFallback,
        ScopeConfigView global,
        Map<String, RoleConfigView> roles) {
}
