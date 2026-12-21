package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * Default resolver implementing role > global > env field inheritance with strict origin-bound
 * API key protection and master switch gating (SPEC-01 FR-01-01/02/03/09, §10).
 */
@Service
public class DefaultAgentModelResolver implements AgentModelResolver {

    private static final String NO_AVAILABLE_MODEL_MSG = "未配置可用的 Agent 模型";
    private static final String ORIGIN_MISMATCH_MSG = "地址已更换，请重新输入该地址的 API Key";

    private final AgentModelConfigProperties properties;
    private final AgentModelConfigRepository repository;
    private final AgentModelConfigCrypto crypto;
    private final AgentModelConfigValidator validator;

    public DefaultAgentModelResolver(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.crypto = Objects.requireNonNull(crypto, "crypto must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
    }

    @Override
    public ResolvedAgentModelConfig resolve(String roleCode) {
        AgentModelScope roleScope = parseRoleScopeOrThrow(roleCode);
        if (!properties.isConfigEnabled()) {
            return resolveEnvironmentFallback(roleScope);
        }
        SysAgentModelConfig globalRow = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
        SysAgentModelConfig roleRow = repository.findLatest(roleScope).orElse(null);
        return mergeAndValidate(roleScope, globalRow, roleRow);
    }

    @Override
    public ResolvedAgentModelConfig resolvePinned(
            Integer globalRevision,
            Integer roleRevision,
            String roleCode) {
        AgentModelScope roleScope = parseRoleScopeOrThrow(roleCode);
        if (globalRevision == null && roleRevision == null) {
            return resolveEnvironmentFallback(roleScope);
        }
        SysAgentModelConfig globalRow = null;
        if (globalRevision != null) {
            globalRow = repository.findRevision(AgentModelScope.GLOBAL, globalRevision)
                    .orElseThrow(() -> badRequest("指定的全局模型配置修订不存在"));
        }
        SysAgentModelConfig roleRow = null;
        if (roleRevision != null) {
            roleRow = repository.findRevision(roleScope, roleRevision)
                    .orElseThrow(() -> badRequest("指定的角色模型配置修订不存在"));
        }
        return mergeAndValidate(roleScope, globalRow, roleRow);
    }

    private ResolvedAgentModelConfig mergeAndValidate(
            AgentModelScope roleScope,
            SysAgentModelConfig globalRow,
            SysAgentModelConfig roleRow) {
        SysAgentModelConfig activeGlobal = isActive(globalRow) ? globalRow : null;
        SysAgentModelConfig activeRole = isActive(roleRow) ? roleRow : null;

        if (activeGlobal == null && activeRole == null) {
            return resolveEnvironmentFallback(roleScope);
        }

        AgentModelConfigSource source = activeRole != null
                ? AgentModelConfigSource.ROLE
                : AgentModelConfigSource.GLOBAL;
        Integer globalRevision = activeGlobal != null ? activeGlobal.getRevision() : null;
        Integer roleRevision = activeRole != null ? activeRole.getRevision() : null;

        String providerRaw = firstNonBlank(
                activeRole != null ? activeRole.getProviderType() : null,
                activeGlobal != null ? activeGlobal.getProviderType() : null,
                properties.getProvider());
        AgentModelProvider provider = parseProviderOrThrow(providerRaw);

        String baseUrlRaw = firstNonBlank(
                activeRole != null ? activeRole.getBaseUrl() : null,
                activeGlobal != null ? activeGlobal.getBaseUrl() : null,
                properties.getBaseUrl());
        if (baseUrlRaw == null) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }
        String baseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, baseUrl);
        String targetOrigin = validator.normalizeOrigin(baseUrl);

        String modelNameRaw = firstNonBlank(
                activeRole != null ? activeRole.getModelName() : null,
                activeGlobal != null ? activeGlobal.getModelName() : null,
                properties.getModel());
        if (modelNameRaw == null) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }
        String modelName = validator.validateAndNormalizeModelName(modelNameRaw);

        ResolvedKey resolvedKey = resolveBoundKey(roleScope, activeRole, activeGlobal, targetOrigin);

        return new ResolvedAgentModelConfig(
                roleScope,
                provider,
                baseUrl,
                modelName,
                resolvedKey.plainKey(),
                resolvedKey.fingerprint(),
                targetOrigin,
                globalRevision,
                roleRevision,
                resolvedKey.keyVersion(),
                source);
    }

    private ResolvedKey resolveBoundKey(
            AgentModelScope roleScope,
            SysAgentModelConfig activeRole,
            SysAgentModelConfig activeGlobal,
            String targetOrigin) {
        // 1. Role-level stored key
        if (activeRole != null && hasStoredKey(activeRole)) {
            verifyOriginMatch(activeRole.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeRole.getKeyVersion() != null ? activeRole.getKeyVersion() : 1;
            String plain = crypto.decrypt(
                    activeRole.getApiKeyCiphertext(),
                    activeRole.getApiKeyNonce(),
                    roleScope,
                    activeRole.getRevision(),
                    kv);
            return new ResolvedKey(plain, activeRole.getApiKeyFingerprint(), kv);
        }

        // 2. Global-level stored key (only if bound origin matches target origin)
        if (activeGlobal != null && hasStoredKey(activeGlobal)) {
            verifyOriginMatch(activeGlobal.getApiKeyBoundOrigin(), targetOrigin);
            int kv = activeGlobal.getKeyVersion() != null ? activeGlobal.getKeyVersion() : 1;
            String plain = crypto.decrypt(
                    activeGlobal.getApiKeyCiphertext(),
                    activeGlobal.getApiKeyNonce(),
                    AgentModelScope.GLOBAL,
                    activeGlobal.getRevision(),
                    kv);
            return new ResolvedKey(plain, activeGlobal.getApiKeyFingerprint(), kv);
        }

        // 3. Environment fallback key (strictly bound to environment baseUrl origin)
        String envBaseUrl = properties.getBaseUrl();
        String envApiKey = properties.getApiKey();
        if (envBaseUrl != null && !envBaseUrl.isBlank() && envApiKey != null && !envApiKey.isBlank()) {
            String envOrigin = validator.normalizeOrigin(envBaseUrl);
            if (!envOrigin.equals(targetOrigin)) {
                throw badRequest(ORIGIN_MISMATCH_MSG);
            }
            String fp = crypto.isMasterKeyConfigured() ? crypto.fingerprint(envApiKey) : null;
            return new ResolvedKey(envApiKey.trim(), fp, 0);
        }

        throw badRequest(NO_AVAILABLE_MODEL_MSG);
    }

    private ResolvedAgentModelConfig resolveEnvironmentFallback(AgentModelScope roleScope) {
        String providerRaw = properties.getProvider();
        String baseUrlRaw = properties.getBaseUrl();
        String modelNameRaw = properties.getModel();
        String apiKeyRaw = properties.getApiKey();

        if (isBlank(baseUrlRaw) || isBlank(modelNameRaw) || isBlank(apiKeyRaw)) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }

        AgentModelProvider provider = parseProviderOrThrow(providerRaw);
        String baseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, baseUrl);
        String origin = validator.normalizeOrigin(baseUrl);
        String modelName = validator.validateAndNormalizeModelName(modelNameRaw);
        String trimmedKey = apiKeyRaw.trim();
        String fp = crypto.isMasterKeyConfigured() ? crypto.fingerprint(trimmedKey) : null;

        return new ResolvedAgentModelConfig(
                roleScope,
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

    private static AgentModelScope parseRoleScopeOrThrow(String roleCode) {
        try {
            return AgentModelScope.parseWorkspaceRoleStrict(roleCode);
        } catch (IllegalArgumentException ex) {
            throw badRequest(ex.getMessage());
        }
    }

    private static AgentModelProvider parseProviderOrThrow(String providerRaw) {
        try {
            return AgentModelProvider.parseStrict(providerRaw);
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

    private record ResolvedKey(String plainKey, String fingerprint, int keyVersion) {
    }
}
