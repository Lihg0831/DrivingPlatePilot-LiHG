package com.jiakao.ydt.ai.chatagent;

import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Objects;

/**
 * Resolves the effective model configuration and cached {@link ChatModel} for the homepage
 * read-only chat agent ({@link AgentModelScope#HOME_CHAT}).
 *
 * <p>Precedence: active {@code HOME_CHAT} revision &gt; active {@code GLOBAL} revision &gt;
 * homepage {@code dashscope.chat.*} ({@link OpenAiProperties}, always {@code OPENAI_COMPATIBLE}).
 * URL validation ({@link AgentModelConfigValidator}) is enforced uniformly across DB and ENV
 * configurations to keep runtime and admin connection probes 100% consistent.</p>
 */
@Service
public class HomeChatModelResolver {

    private static final String DEFAULT_HOME_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private static final String NO_AVAILABLE_MODEL_MSG = "未配置可用的首页对话 Agent 模型";
    private static final String ORIGIN_MISMATCH_MSG = "地址已更换，请重新输入该地址的 API Key";

    private final AgentModelConfigProperties modelConfigProperties;
    private final OpenAiProperties openAiProperties;
    private final AgentModelConfigRepository repository;
    private final AgentModelConfigCrypto crypto;
    private final AgentModelConfigValidator validator;
    private final AgentModelClientCache clientCache;

    public HomeChatModelResolver(
            AgentModelConfigProperties modelConfigProperties,
            OpenAiProperties openAiProperties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache) {
        this.modelConfigProperties = Objects.requireNonNull(modelConfigProperties, "modelConfigProperties");
        this.openAiProperties = Objects.requireNonNull(openAiProperties, "openAiProperties");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.crypto = Objects.requireNonNull(crypto, "crypto");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.clientCache = Objects.requireNonNull(clientCache, "clientCache");
    }

    public ResolvedAgentModelConfig resolve() {
        if (!modelConfigProperties.isConfigEnabled()) {
            return resolveHomeEnvironmentFallback();
        }
        SysAgentModelConfig globalRow = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
        SysAgentModelConfig homeRow = repository.findLatest(AgentModelScope.HOME_CHAT).orElse(null);

        SysAgentModelConfig activeGlobal = isActive(globalRow) ? globalRow : null;
        SysAgentModelConfig activeHome = isActive(homeRow) ? homeRow : null;
        if (activeGlobal == null && activeHome == null) {
            return resolveHomeEnvironmentFallback();
        }

        AgentModelConfigSource source = activeHome != null
                ? AgentModelConfigSource.HOME_CHAT
                : AgentModelConfigSource.GLOBAL;
        Integer globalRevision = activeGlobal != null ? activeGlobal.getRevision() : null;
        Integer homeRevision = activeHome != null ? activeHome.getRevision() : null;

        String providerRaw = firstNonBlank(
                activeHome != null ? activeHome.getProviderType() : null,
                activeGlobal != null ? activeGlobal.getProviderType() : null,
                AgentModelProvider.OPENAI_COMPATIBLE.name());
        AgentModelProvider provider = parseProviderOrThrow(providerRaw);

        String baseUrlRaw = firstNonBlank(
                activeHome != null ? activeHome.getBaseUrl() : null,
                activeGlobal != null ? activeGlobal.getBaseUrl() : null,
                homeEnvBaseUrl());
        if (baseUrlRaw == null) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }
        String baseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, baseUrl);
        String targetOrigin = validator.normalizeOrigin(baseUrl);

        String modelNameRaw = firstNonBlank(
                activeHome != null ? activeHome.getModelName() : null,
                activeGlobal != null ? activeGlobal.getModelName() : null,
                openAiProperties.getChatModel());
        if (modelNameRaw == null) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }
        String modelName = validator.validateAndNormalizeModelName(modelNameRaw);

        ResolvedKey resolvedKey = resolveBoundKey(activeHome, activeGlobal, targetOrigin);

        return new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                provider,
                baseUrl,
                modelName,
                resolvedKey.plainKey(),
                resolvedKey.fingerprint(),
                targetOrigin,
                globalRevision,
                homeRevision,
                resolvedKey.keyVersion(),
                source);
    }

    public ResolvedHomeChatClient resolveChatModel(Duration timeout) {
        ResolvedAgentModelConfig config = resolve();
        ChatModel chatModel = clientCache.getOrCreate(config, timeout);
        return new ResolvedHomeChatClient(config, chatModel);
    }

    private ResolvedAgentModelConfig resolveHomeEnvironmentFallback() {
        String baseUrlRaw = homeEnvBaseUrl();
        String modelNameRaw = openAiProperties.getChatModel();
        String apiKeyRaw = openAiProperties.getApiKey();
        if (isBlank(baseUrlRaw) || isBlank(modelNameRaw) || isBlank(apiKeyRaw)) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }
        AgentModelProvider provider = AgentModelProvider.OPENAI_COMPATIBLE;
        String baseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, baseUrl);
        String origin = validator.normalizeOrigin(baseUrl);
        String modelName = validator.validateAndNormalizeModelName(modelNameRaw);
        String trimmedKey = apiKeyRaw.trim();
        String fp = crypto.isMasterKeyConfigured() ? crypto.fingerprint(trimmedKey) : null;

        return new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                provider,
                baseUrl,
                modelName,
                trimmedKey,
                fp,
                origin,
                null,
                null,
                0,
                AgentModelConfigSource.ENV);
    }

    private ResolvedKey resolveBoundKey(
            SysAgentModelConfig activeHome,
            SysAgentModelConfig activeGlobal,
            String targetOrigin) {
        if (activeHome != null && hasStoredKey(activeHome)) {
            verifyOriginMatch(activeHome.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeHome.getKeyVersion() != null && activeHome.getKeyVersion() > 0
                    ? activeHome.getKeyVersion()
                    : 1;
            String plain = crypto.decrypt(
                    activeHome.getApiKeyCiphertext(),
                    activeHome.getApiKeyNonce(),
                    AgentModelScope.HOME_CHAT,
                    activeHome.getRevision(),
                    kv);
            return new ResolvedKey(plain, activeHome.getApiKeyFingerprint(), kv);
        }

        if (activeGlobal != null && hasStoredKey(activeGlobal)) {
            verifyOriginMatch(activeGlobal.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeGlobal.getKeyVersion() != null && activeGlobal.getKeyVersion() > 0
                    ? activeGlobal.getKeyVersion()
                    : 1;
            String plain = crypto.decrypt(
                    activeGlobal.getApiKeyCiphertext(),
                    activeGlobal.getApiKeyNonce(),
                    AgentModelScope.GLOBAL,
                    activeGlobal.getRevision(),
                    kv);
            return new ResolvedKey(plain, activeGlobal.getApiKeyFingerprint(), kv);
        }

        String envBaseUrl = homeEnvBaseUrl();
        String envApiKey = openAiProperties.getApiKey();
        if (!isBlank(envBaseUrl) && !isBlank(envApiKey)) {
            String envOrigin = validator.normalizeOrigin(envBaseUrl);
            if (!envOrigin.equals(targetOrigin)) {
                throw badRequest(ORIGIN_MISMATCH_MSG);
            }
            String trimmed = envApiKey.trim();
            String fp = crypto.isMasterKeyConfigured() ? crypto.fingerprint(trimmed) : null;
            return new ResolvedKey(trimmed, fp, 0);
        }

        throw badRequest(NO_AVAILABLE_MODEL_MSG);
    }

    private String homeEnvBaseUrl() {
        String configured = openAiProperties.getBaseUrl();
        return isBlank(configured) ? DEFAULT_HOME_BASE_URL : configured.trim();
    }

    private static void verifyOriginMatch(String boundOrigin, String targetOrigin) {
        if (boundOrigin == null || !boundOrigin.equals(targetOrigin)) {
            throw badRequest(ORIGIN_MISMATCH_MSG);
        }
    }

    private static boolean isActive(SysAgentModelConfig row) {
        return row != null && Boolean.TRUE.equals(row.getUseConfig());
    }

    private static boolean hasStoredKey(SysAgentModelConfig row) {
        return !isBlank(row.getApiKeyCiphertext()) && !isBlank(row.getApiKeyNonce());
    }

    private static AgentModelProvider parseProviderOrThrow(String raw) {
        try {
            return AgentModelProvider.parseStrict(raw);
        } catch (IllegalArgumentException ex) {
            throw badRequest(ex.getMessage());
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (!isBlank(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException badRequest(String message) {
        return new BusinessException(ResultCode.BAD_REQUEST.getCode(), message);
    }

    public record ResolvedHomeChatClient(ResolvedAgentModelConfig config, ChatModel chatModel) {
    }

    private record ResolvedKey(String plainKey, String fingerprint, int keyVersion) {
    }
}
