package com.jiakao.ydt.agent.modelconfig;

import java.util.Objects;

/**
 * Immutable per-run resolved model configuration snapshot (SPEC-01 §11 / §13.1).
 *
 * <p>Holds the in-memory API key required to construct or retrieve a model client for a single
 * submitted run. {@link #toString()} strictly redacts the API key, and this type must never be
 * serialized to HTTP responses, trajectories, logs, or disk queues.</p>
 */
public final class ResolvedAgentModelConfig {

    private final AgentModelScope scope;
    private final AgentModelProvider provider;
    private final String baseUrl;
    private final String modelName;
    private final String apiKey;
    private final String apiKeyFingerprint;
    private final String apiKeyBoundOrigin;
    private final Integer globalRevision;
    private final Integer roleRevision;
    private final int keyVersion;
    private final AgentModelConfigSource source;

    public ResolvedAgentModelConfig(
            AgentModelScope scope,
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String apiKey,
            String apiKeyFingerprint,
            String apiKeyBoundOrigin,
            Integer globalRevision,
            Integer roleRevision,
            int keyVersion,
            AgentModelConfigSource source) {
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.provider = Objects.requireNonNull(provider, "provider must not be null");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        this.modelName = Objects.requireNonNull(modelName, "modelName must not be null");
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey must not be null");
        this.apiKeyFingerprint = apiKeyFingerprint;
        this.apiKeyBoundOrigin = Objects.requireNonNull(apiKeyBoundOrigin, "apiKeyBoundOrigin must not be null");
        this.globalRevision = globalRevision;
        this.roleRevision = roleRevision;
        this.keyVersion = keyVersion;
        this.source = Objects.requireNonNull(source, "source must not be null");
    }

    public AgentModelScope scope() {
        return scope;
    }

    public AgentModelProvider provider() {
        return provider;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String modelName() {
        return modelName;
    }

    public String apiKey() {
        return apiKey;
    }

    public String apiKeyFingerprint() {
        return apiKeyFingerprint;
    }

    public String apiKeyBoundOrigin() {
        return apiKeyBoundOrigin;
    }

    public Integer globalRevision() {
        return globalRevision;
    }

    public Integer roleRevision() {
        return roleRevision;
    }

    public int keyVersion() {
        return keyVersion;
    }

    public AgentModelConfigSource source() {
        return source;
    }

    @Override
    public String toString() {
        return "ResolvedAgentModelConfig{"
                + "scope=" + scope
                + ", provider=" + provider
                + ", baseUrl='" + baseUrl + '\''
                + ", modelName='" + modelName + '\''
                + ", apiKey=[REDACTED]"
                + ", apiKeyBoundOrigin='" + apiKeyBoundOrigin + '\''
                + ", globalRevision=" + globalRevision
                + ", roleRevision=" + roleRevision
                + ", keyVersion=" + keyVersion
                + ", source=" + source
                + '}';
    }
}
