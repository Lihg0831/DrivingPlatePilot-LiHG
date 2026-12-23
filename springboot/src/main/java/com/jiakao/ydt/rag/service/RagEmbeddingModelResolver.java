package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.rag.dto.RagEmbeddingInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * Resolves the effective Embedding model configuration for RAG indexing & retrieval.
 *
 * <p>Precedence: active {@code RAG_EMBEDDING} DB revision &gt; active {@code GLOBAL} DB revision
 * (inherits provider/baseUrl/apiKey only — NEVER inherits GLOBAL's chat model name) &gt;
 * environment {@code DASHSCOPE_API_KEY} + {@code dashscope.embedding.model}.</p>
 */
@Service
public class RagEmbeddingModelResolver implements RagIndexService.RagEmbeddingInfoProvider {

    public static final String DEFAULT_DASHSCOPE_BASE_URL = "https://dashscope.aliyuncs.com";
    public static final String DEFAULT_EMBEDDING_MODEL = "text-embedding-v4";
    private static final String ORIGIN_MISMATCH_MSG = "地址已更换，请重新输入该地址的 API Key";

    private final AgentModelConfigProperties modelConfigProperties;
    private final AiRagProperties aiRagProperties;
    private final AgentModelConfigRepository repository;
    private final AgentModelConfigCrypto crypto;
    private final AgentModelConfigValidator validator;
    private final String envApiKey;
    private final String envModel;

    @Autowired
    public RagEmbeddingModelResolver(
            AgentModelConfigProperties modelConfigProperties,
            AiRagProperties aiRagProperties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            @Value("${dashscope.api.key:}") String envApiKey,
            @Value("${dashscope.embedding.model:text-embedding-v4}") String envModel) {
        this.modelConfigProperties = Objects.requireNonNull(modelConfigProperties, "modelConfigProperties");
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.crypto = Objects.requireNonNull(crypto, "crypto");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.envApiKey = envApiKey == null ? "" : envApiKey.trim();
        this.envModel = (envModel == null || envModel.isBlank()) ? DEFAULT_EMBEDDING_MODEL : envModel.trim();
    }

    public ResolvedEmbeddingConfig resolve() {
        if (!modelConfigProperties.isConfigEnabled()) {
            return resolveEnvFallback();
        }
        SysAgentModelConfig globalRow = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
        SysAgentModelConfig ragRow = repository.findLatest(AgentModelScope.RAG_EMBEDDING).orElse(null);

        SysAgentModelConfig activeGlobal = isActive(globalRow) ? globalRow : null;
        SysAgentModelConfig activeRag = isActive(ragRow) ? ragRow : null;
        if (activeGlobal == null && activeRag == null) {
            return resolveEnvFallback();
        }

        AgentModelConfigSource source = activeRag != null
                ? AgentModelConfigSource.RAG_EMBEDDING
                : AgentModelConfigSource.GLOBAL;

        String providerRaw = firstNonBlank(
                activeRag != null ? activeRag.getProviderType() : null,
                activeGlobal != null ? activeGlobal.getProviderType() : null,
                AgentModelProvider.DASHSCOPE_NATIVE.name());
        AgentModelProvider provider = parseProviderOrThrow(providerRaw);

        String baseUrlRaw = firstNonBlank(
                activeRag != null ? activeRag.getBaseUrl() : null,
                activeGlobal != null ? activeGlobal.getBaseUrl() : null,
                DEFAULT_DASHSCOPE_BASE_URL);
        String baseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, baseUrl);
        String targetOrigin = validator.normalizeOrigin(baseUrl);

        // Embedding NEVER inherits GLOBAL's chat model name (e.g. qwen-plus).
        String modelNameRaw = firstNonBlank(
                activeRag != null ? activeRag.getModelName() : null,
                envModel);
        String modelName = validator.validateAndNormalizeModelName(modelNameRaw);

        String apiKey = resolveBoundKey(activeRag, activeGlobal, targetOrigin);

        return new ResolvedEmbeddingConfig(
                provider,
                baseUrl,
                modelName,
                apiKey,
                aiRagProperties.getVectorDimension(),
                source);
    }

    @Override
    public RagEmbeddingInfo describeActive() {
        try {
            ResolvedEmbeddingConfig resolved = resolve();
            return new RagEmbeddingInfo(
                    resolved.source().name(),
                    resolved.provider().name(),
                    resolved.modelName(),
                    resolved.vectorDimension(),
                    resolved.apiKey() != null && !resolved.apiKey().isBlank());
        } catch (RuntimeException ex) {
            return new RagEmbeddingInfo(
                    AgentModelConfigSource.ENV.name(),
                    AgentModelProvider.DASHSCOPE_NATIVE.name(),
                    envModel,
                    aiRagProperties.getVectorDimension(),
                    !envApiKey.isBlank());
        }
    }

    private ResolvedEmbeddingConfig resolveEnvFallback() {
        if (envApiKey.isBlank()) {
            throw new BusinessException("DASHSCOPE_API_KEY 未配置");
        }
        return new ResolvedEmbeddingConfig(
                AgentModelProvider.DASHSCOPE_NATIVE,
                DEFAULT_DASHSCOPE_BASE_URL,
                envModel,
                envApiKey,
                aiRagProperties.getVectorDimension(),
                AgentModelConfigSource.ENV);
    }

    private String resolveBoundKey(
            SysAgentModelConfig activeRag,
            SysAgentModelConfig activeGlobal,
            String targetOrigin) {
        if (activeRag != null && hasStoredKey(activeRag)) {
            verifyOriginMatch(activeRag.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeRag.getKeyVersion() != null && activeRag.getKeyVersion() > 0 ? activeRag.getKeyVersion() : 1;
            return crypto.decrypt(
                    activeRag.getApiKeyCiphertext(),
                    activeRag.getApiKeyNonce(),
                    AgentModelScope.RAG_EMBEDDING,
                    activeRag.getRevision(),
                    kv);
        }
        if (activeGlobal != null && hasStoredKey(activeGlobal)) {
            verifyOriginMatch(activeGlobal.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeGlobal.getKeyVersion() != null && activeGlobal.getKeyVersion() > 0 ? activeGlobal.getKeyVersion() : 1;
            return crypto.decrypt(
                    activeGlobal.getApiKeyCiphertext(),
                    activeGlobal.getApiKeyNonce(),
                    AgentModelScope.GLOBAL,
                    activeGlobal.getRevision(),
                    kv);
        }
        if (!envApiKey.isBlank()) {
            String envOrigin = validator.normalizeOrigin(DEFAULT_DASHSCOPE_BASE_URL);
            if (!envOrigin.equals(targetOrigin)) {
                throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), ORIGIN_MISMATCH_MSG);
            }
            return envApiKey;
        }
        throw new BusinessException("DASHSCOPE_API_KEY 未配置");
    }

    private static void verifyOriginMatch(String boundOrigin, String targetOrigin) {
        if (boundOrigin == null || !boundOrigin.equals(targetOrigin)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), ORIGIN_MISMATCH_MSG);
        }
    }

    private static AgentModelProvider parseProviderOrThrow(String raw) {
        try {
            return AgentModelProvider.parseStrict(raw);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), ex.getMessage());
        }
    }

    private static boolean isActive(SysAgentModelConfig row) {
        return row != null && Boolean.TRUE.equals(row.getUseConfig());
    }

    private static boolean hasStoredKey(SysAgentModelConfig row) {
        return row != null && !isBlank(row.getApiKeyCiphertext()) && !isBlank(row.getApiKeyNonce());
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (!isBlank(c)) {
                return c.trim();
            }
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record ResolvedEmbeddingConfig(
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String apiKey,
            int vectorDimension,
            AgentModelConfigSource source
    ) {
    }
}
