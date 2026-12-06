package com.jiakao.ydt.agent.modelconfig.dto;

import com.jiakao.ydt.agent.modelconfig.AgentModelApiKeyAction;
import jakarta.validation.constraints.NotNull;

/**
 * Admin request to create a new immutable model configuration revision (SPEC-01 §14.2).
 */
public record SaveAgentModelConfigRequest(
        @NotNull(message = "expectedRevision 不能为空") Integer expectedRevision,
        String providerType,
        String baseUrl,
        String modelName,
        @NotNull(message = "apiKeyAction 不能为空") AgentModelApiKeyAction apiKeyAction,
        String apiKey,
        Boolean useConfig,
        String changeNote) {

    @Override
    public String toString() {
        return "SaveAgentModelConfigRequest{"
                + "expectedRevision=" + expectedRevision
                + ", providerType='" + providerType + '\''
                + ", baseUrl='" + baseUrl + '\''
                + ", modelName='" + modelName + '\''
                + ", apiKeyAction=" + apiKeyAction
                + ", apiKey=[REDACTED]"
                + ", useConfig=" + useConfig
                + ", changeNote='" + changeNote + '\''
                + '}';
    }
}
