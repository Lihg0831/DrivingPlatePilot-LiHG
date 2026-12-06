package com.jiakao.ydt.agent.modelconfig.dto;

import com.jiakao.ydt.agent.modelconfig.AgentModelApiKeyAction;
import jakarta.validation.constraints.NotNull;

/**
 * Admin connection-probe request payload (SPEC-01 §14.3).
 */
public record TestAgentModelRequest(
        String providerType,
        String baseUrl,
        String modelName,
        @NotNull(message = "apiKeyAction 不能为空") AgentModelApiKeyAction apiKeyAction,
        String apiKey) {

    @Override
    public String toString() {
        return "TestAgentModelRequest{"
                + "providerType='" + providerType + '\''
                + ", baseUrl='" + baseUrl + '\''
                + ", modelName='" + modelName + '\''
                + ", apiKeyAction=" + apiKeyAction
                + ", apiKey=[REDACTED]"
                + '}';
    }
}
