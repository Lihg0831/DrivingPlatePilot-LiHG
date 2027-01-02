package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.agent.modelconfig.dto.AgentModelOverviewResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionItem;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionPageResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.agent.modelconfig.dto.EnvironmentFallbackView;
import com.jiakao.ydt.agent.modelconfig.dto.RoleConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.agent.modelconfig.dto.ScopeConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.TestAgentModelRequest;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.rag.service.RagEmbeddingModelResolver;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Administrative service for four-role Agent model configuration revisions, overview,
 * history, and connection probing (SPEC-01 FR-01-01..08, §14, §16, §17).
 */
@Service
public class AgentModelConfigService {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<AgentModelScope> ROLE_SCOPES = List.of(
            AgentModelScope.STUDENT,
            AgentModelScope.COACH,
            AgentModelScope.SCHOOL,
            AgentModelScope.ADMIN);

    private static final String DEFAULT_HOME_CHAT_BASE_URL =
            "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private static final String MASTER_KEY_MISSING_MSG = "主密钥未配置，无法读取或保存密钥";
    private static final String ORIGIN_CHANGED_MSG = "地址已更换，请重新输入该地址的 API Key";
    private static final String NO_AVAILABLE_MODEL_MSG = "未配置可用的 Agent 模型";
    private static final String MISSING_SAVED_KEY_MSG = "当前没有已保存的 API Key，请重新输入";

    private final AgentModelConfigProperties properties;
    private final AgentModelConfigRepository repository;
    private final AgentModelConfigCrypto crypto;
    private final AgentModelConfigValidator validator;
    private final AgentModelClientCache clientCache;
    private final AgentConnectionProbe connectionProbe;
    private final AiRequestGuard requestGuard;
    private final SysUserMapper sysUserMapper;
    private final OpenAiProperties openAiProperties;
    private final HomeChatAgentProperties homeChatAgentProperties;
    private final AiRagProperties aiRagProperties;
    private final String ragEmbeddingEnvApiKey;
    private final String ragEmbeddingEnvModel;
    private final AgentModelCacheInvalidator cacheInvalidator;

    @Autowired
    public AgentModelConfigService(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentConnectionProbe connectionProbe,
            AiRequestGuard requestGuard,
            ObjectProvider<SysUserMapper> sysUserMapperProvider,
            ObjectProvider<OpenAiProperties> openAiPropertiesProvider,
            ObjectProvider<HomeChatAgentProperties> homeChatAgentPropertiesProvider,
            ObjectProvider<AiRagProperties> aiRagPropertiesProvider,
            @Value("${dashscope.api.key:}") String ragEmbeddingEnvApiKey,
            @Value("${dashscope.embedding.model:text-embedding-v4}") String ragEmbeddingEnvModel,
            ObjectProvider<AgentModelCacheInvalidator> cacheInvalidatorProvider) {
        this(
                properties,
                repository,
                crypto,
                validator,
                clientCache,
                connectionProbe,
                requestGuard,
                sysUserMapperProvider != null ? sysUserMapperProvider.getIfAvailable() : null,
                openAiPropertiesProvider != null ? openAiPropertiesProvider.getIfAvailable() : null,
                homeChatAgentPropertiesProvider != null ? homeChatAgentPropertiesProvider.getIfAvailable() : null,
                aiRagPropertiesProvider != null ? aiRagPropertiesProvider.getIfAvailable() : null,
                ragEmbeddingEnvApiKey,
                ragEmbeddingEnvModel,
                cacheInvalidatorProvider != null ? cacheInvalidatorProvider.getIfAvailable() : null);
    }

    public AgentModelConfigService(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentConnectionProbe connectionProbe,
            AiRequestGuard requestGuard,
            SysUserMapper sysUserMapper) {
        this(properties, repository, crypto, validator, clientCache, connectionProbe,
                requestGuard, sysUserMapper, null, null, null, "",
                RagEmbeddingModelResolver.DEFAULT_EMBEDDING_MODEL, (AgentModelCacheInvalidator) null);
    }

    public AgentModelConfigService(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentConnectionProbe connectionProbe,
            AiRequestGuard requestGuard,
            SysUserMapper sysUserMapper,
            OpenAiProperties openAiProperties,
            HomeChatAgentProperties homeChatAgentProperties) {
        this(properties, repository, crypto, validator, clientCache, connectionProbe,
                requestGuard, sysUserMapper, openAiProperties, homeChatAgentProperties,
                null, "", RagEmbeddingModelResolver.DEFAULT_EMBEDDING_MODEL, (AgentModelCacheInvalidator) null);
    }

    public AgentModelConfigService(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentConnectionProbe connectionProbe,
            AiRequestGuard requestGuard,
            SysUserMapper sysUserMapper,
            OpenAiProperties openAiProperties,
            HomeChatAgentProperties homeChatAgentProperties,
            AiRagProperties aiRagProperties,
            String ragEmbeddingEnvApiKey,
            String ragEmbeddingEnvModel) {
        this(properties, repository, crypto, validator, clientCache, connectionProbe,
                requestGuard, sysUserMapper, openAiProperties, homeChatAgentProperties,
                aiRagProperties, ragEmbeddingEnvApiKey, ragEmbeddingEnvModel, (AgentModelCacheInvalidator) null);
    }

    public AgentModelConfigService(
            AgentModelConfigProperties properties,
            AgentModelConfigRepository repository,
            AgentModelConfigCrypto crypto,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentConnectionProbe connectionProbe,
            AiRequestGuard requestGuard,
            SysUserMapper sysUserMapper,
            OpenAiProperties openAiProperties,
            HomeChatAgentProperties homeChatAgentProperties,
            AiRagProperties aiRagProperties,
            String ragEmbeddingEnvApiKey,
            String ragEmbeddingEnvModel,
            AgentModelCacheInvalidator cacheInvalidator) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.crypto = Objects.requireNonNull(crypto, "crypto must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.clientCache = Objects.requireNonNull(clientCache, "clientCache must not be null");
        this.connectionProbe = Objects.requireNonNull(connectionProbe, "connectionProbe must not be null");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard must not be null");
        this.sysUserMapper = sysUserMapper;
        this.openAiProperties = openAiProperties;
        this.homeChatAgentProperties = homeChatAgentProperties;
        this.aiRagProperties = aiRagProperties;
        this.ragEmbeddingEnvApiKey = ragEmbeddingEnvApiKey == null ? "" : ragEmbeddingEnvApiKey.trim();
        this.ragEmbeddingEnvModel = isBlank(ragEmbeddingEnvModel)
                ? RagEmbeddingModelResolver.DEFAULT_EMBEDDING_MODEL
                : ragEmbeddingEnvModel.trim();
        this.cacheInvalidator = cacheInvalidator;
    }

    public AgentModelOverviewResponse overview() {
        boolean masterKeyConfigured = crypto.isMasterKeyConfigured();
        List<String> allowedHosts = sanitizeAllowedHosts(properties.getAllowedHosts());
        boolean allowedHostsConfigured = !allowedHosts.isEmpty();

        boolean envKeyConfigured = !isBlank(properties.getApiKey());
        boolean envConfigured = !isBlank(properties.getBaseUrl())
                && !isBlank(properties.getModel())
                && envKeyConfigured;
        EnvironmentFallbackView envView = new EnvironmentFallbackView(
                envConfigured,
                trimToNull(properties.getProvider()),
                trimToNull(properties.getBaseUrl()),
                trimToNull(properties.getModel()),
                envKeyConfigured);

        SysAgentModelConfig globalRow = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
        ScopeConfigView globalView = toScopeConfigView(globalRow, masterKeyConfigured);
        boolean globalActive = isActive(globalRow);

        Map<String, RoleConfigView> roleViews = new LinkedHashMap<>();
        for (AgentModelScope roleScope : ROLE_SCOPES) {
            SysAgentModelConfig roleRow = repository.findLatest(roleScope).orElse(null);
            roleViews.put(roleScope.name(), buildRoleView(
                    roleScope,
                    roleRow,
                    globalActive ? globalRow : null,
                    masterKeyConfigured));
        }

        SysAgentModelConfig homeChatRow = repository.findLatest(AgentModelScope.HOME_CHAT).orElse(null);
        RoleConfigView homeChatView = buildRoleView(
                AgentModelScope.HOME_CHAT,
                homeChatRow,
                globalActive ? globalRow : null,
                masterKeyConfigured);
        EnvironmentFallbackView homeChatEnvView = buildHomeChatEnvFallbackView();
        boolean homeChatAgentEnabled = homeChatAgentProperties != null && homeChatAgentProperties.isAgentEnabled();

        SysAgentModelConfig ragEmbeddingRow = repository.findLatest(AgentModelScope.RAG_EMBEDDING).orElse(null);
        RoleConfigView ragEmbeddingView = buildRoleView(
                AgentModelScope.RAG_EMBEDDING,
                ragEmbeddingRow,
                globalActive ? globalRow : null,
                masterKeyConfigured);
        EnvironmentFallbackView ragEmbeddingEnvView = buildRagEmbeddingEnvFallbackView();
        boolean ragEnabled = aiRagProperties != null && aiRagProperties.isEnabled();

        return new AgentModelOverviewResponse(
                properties.isConfigEnabled(),
                masterKeyConfigured,
                allowedHostsConfigured,
                allowedHosts,
                envView,
                globalView,
                Collections.unmodifiableMap(roleViews),
                homeChatView,
                homeChatEnvView,
                homeChatAgentEnabled,
                ragEmbeddingView,
                ragEmbeddingEnvView,
                ragEnabled);
    }

    @AuditLog(
            module = "MODEL_CONFIG",
            action = "MODEL_CONFIG_SAVE",
            resourceType = "AGENT_MODEL",
            resourceIdSpel = "#scopeRaw",
            summarySpel = "'变更模型配置 scope=' + #scopeRaw + ', apiKeyAction=' + (#req != null ? #req.apiKeyAction : 'UNKNOWN')")
    @Transactional
    public ScopeConfigView saveRevision(
            String scopeRaw,
            SaveAgentModelConfigRequest req,
            SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "未登录");
        }
        AgentModelScope scope = parseScopeOrThrow(scopeRaw);
        if (!crypto.isMasterKeyConfigured()) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), MASTER_KEY_MISSING_MSG);
        }
        if (req == null || req.expectedRevision() == null || req.apiKeyAction() == null) {
            throw badRequest("请求参数不完整");
        }

        SysAgentModelConfig latest = repository.findLatest(scope).orElse(null);
        int latestRevision = latest == null ? 0 : latest.getRevision();
        if (!Objects.equals(req.expectedRevision(), latestRevision)) {
            throw new BusinessException(ResultCode.CONFLICT.getCode(),
                    AgentModelConfigRepository.REVISION_CONFLICT_MSG);
        }

        int nextRevision = latestRevision + 1;
        boolean useConfig = req.useConfig() == null || Boolean.TRUE.equals(req.useConfig());
        String providerType = isBlank(req.providerType()) ? null : parseProviderOrThrow(req.providerType()).name();
        String baseUrl = isBlank(req.baseUrl()) ? null : validator.validateAndNormalizeBaseUrl(req.baseUrl());
        String modelName = isBlank(req.modelName()) ? null : validator.validateAndNormalizeModelName(req.modelName());
        String changeNote = validator.validateChangeNote(req.changeNote());

        SysAgentModelConfig activeGlobal = null;
        if (scope.isOverrideScope()) {
            SysAgentModelConfig g = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
            if (isActive(g)) {
                activeGlobal = g;
            }
        }

        String effectiveTargetUrl;
        if (scope == AgentModelScope.GLOBAL) {
            if (useConfig) {
                if (providerType == null || baseUrl == null || modelName == null) {
                    throw badRequest("全局启用配置必须填写协议类型、模型地址和模型名称");
                }
                validator.validateProviderAndUrlConsistency(AgentModelProvider.valueOf(providerType), baseUrl);
                if (req.apiKeyAction() == AgentModelApiKeyAction.CLEAR) {
                    throw badRequest("全局启用配置必须配置 API Key");
                }
            } else if (providerType != null && baseUrl != null) {
                validator.validateProviderAndUrlConsistency(AgentModelProvider.valueOf(providerType), baseUrl);
            }
            effectiveTargetUrl = baseUrl != null ? baseUrl : trimToNull(properties.getBaseUrl());
            validator.validateKeyActionPolicy(
                    req.apiKeyAction(),
                    req.apiKey(),
                    effectiveTargetUrl,
                    latest != null ? latest.getApiKeyBoundOrigin() : null,
                    latest != null && hasStoredKey(latest),
                    baseUrl != null);
        } else {
            String effectiveProviderRaw = firstNonBlank(
                    providerType,
                    activeGlobal != null ? activeGlobal.getProviderType() : null,
                    envProviderFor(scope));
            effectiveTargetUrl = firstNonBlank(
                    baseUrl,
                    activeGlobal != null ? activeGlobal.getBaseUrl() : null,
                    envBaseUrlFor(scope));

            if (effectiveProviderRaw != null && effectiveTargetUrl != null) {
                AgentModelProvider effectiveProvider = parseProviderOrThrow(effectiveProviderRaw);
                String normalizedEffectiveUrl = validator.validateAndNormalizeBaseUrl(effectiveTargetUrl);
                validator.validateProviderAndUrlConsistency(effectiveProvider, normalizedEffectiveUrl);
            }

            validator.validateKeyActionPolicy(
                    req.apiKeyAction(),
                    req.apiKey(),
                    effectiveTargetUrl,
                    latest != null ? latest.getApiKeyBoundOrigin() : null,
                    latest != null && hasStoredKey(latest),
                    baseUrl != null);
        }

        String ciphertext = null;
        String nonce = null;
        String fingerprint = null;
        String boundOrigin = null;
        int keyVersion = crypto.currentKeyVersion();

        switch (req.apiKeyAction()) {
            case REPLACE -> {
                if (isBlank(effectiveTargetUrl)) {
                    throw badRequest("请先配置模型地址再保存 API Key");
                }
                boundOrigin = validator.normalizeOrigin(effectiveTargetUrl);
                AgentModelConfigCrypto.EncryptedKey encrypted = crypto.encrypt(
                        req.apiKey().trim(), scope, nextRevision);
                ciphertext = encrypted.ciphertext();
                nonce = encrypted.nonce();
                fingerprint = encrypted.fingerprint();
                keyVersion = encrypted.keyVersion();
            }
            case KEEP -> {
                int oldKeyVersion = (latest.getKeyVersion() != null && latest.getKeyVersion() > 0)
                        ? latest.getKeyVersion()
                        : 1;
                String plainKey = crypto.decrypt(
                        latest.getApiKeyCiphertext(),
                        latest.getApiKeyNonce(),
                        scope,
                        latest.getRevision(),
                        oldKeyVersion);
                boundOrigin = !isBlank(effectiveTargetUrl)
                        ? validator.normalizeOrigin(effectiveTargetUrl)
                        : latest.getApiKeyBoundOrigin();
                AgentModelConfigCrypto.EncryptedKey reEncrypted = crypto.encrypt(plainKey, scope, nextRevision);
                ciphertext = reEncrypted.ciphertext();
                nonce = reEncrypted.nonce();
                fingerprint = reEncrypted.fingerprint();
                keyVersion = reEncrypted.keyVersion();
            }
            case CLEAR -> {
                // Cleared fields remain null
            }
        }

        SysAgentModelConfig row = new SysAgentModelConfig();
        row.setScopeCode(scope.name());
        row.setRevision(nextRevision);
        row.setProviderType(providerType);
        row.setBaseUrl(baseUrl);
        row.setModelName(modelName);
        row.setApiKeyCiphertext(ciphertext);
        row.setApiKeyNonce(nonce);
        row.setApiKeyFingerprint(fingerprint);
        row.setApiKeyBoundOrigin(boundOrigin);
        row.setKeyVersion(keyVersion);
        row.setUseConfig(useConfig);
        row.setChangeNote(changeNote);
        row.setCreatedBy(user.getId());
        row.setCreateTime(LocalDateTime.now(SHANGHAI_ZONE));

        repository.insertRevision(row);

        clientCache.evictAll();
        if (cacheInvalidator != null) {
            Runnable broadcast = cacheInvalidator::publishEvictAll;
            if (TransactionSynchronizationManager.isActualTransactionActive()
                    && TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        broadcast.run();
                    }
                });
            } else {
                broadcast.run();
            }
        }

        return toScopeConfigView(row, true);
    }

    public AgentModelRevisionPageResponse revisions(String scopeRaw, int page, int pageSize) {
        AgentModelScope scope = parseScopeOrThrow(scopeRaw);
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(100, pageSize));
        List<SysAgentModelConfig> rows = repository.findRevisions(scope, safePage, safeSize);
        long total = repository.countRevisions(scope);
        boolean masterKeyConfigured = crypto.isMasterKeyConfigured();

        List<AgentModelRevisionItem> items = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            SysAgentModelConfig current = rows.get(i);
            SysAgentModelConfig previous = null;
            if (current.getRevision() != null && current.getRevision() > 1) {
                if (i + 1 < rows.size()
                        && Objects.equals(rows.get(i + 1).getRevision(), current.getRevision() - 1)) {
                    previous = rows.get(i + 1);
                } else {
                    previous = repository.findRevision(scope, current.getRevision() - 1).orElse(null);
                }
            }
            items.add(new AgentModelRevisionItem(
                    current.getRevision(),
                    current.getProviderType(),
                    current.getBaseUrl(),
                    current.getModelName(),
                    masterKeyConfigured && hasStoredKey(current),
                    Boolean.TRUE.equals(current.getUseConfig()),
                    computeChangedFields(previous, current),
                    current.getChangeNote(),
                    resolveDisplayName(current.getCreatedBy()),
                    formatTime(current.getCreateTime())));
        }

        return new AgentModelRevisionPageResponse(List.copyOf(items), total, safePage, safeSize);
    }

    public AgentModelTestResult testConnection(
            String scopeRaw,
            TestAgentModelRequest req,
            SecurityUser user) {
        AgentModelScope scope = parseScopeOrThrow(scopeRaw);
        if (!crypto.isMasterKeyConfigured()) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), MASTER_KEY_MISSING_MSG);
        }
        requestGuard.checkAdminModelTest(user);
        if (req == null || req.apiKeyAction() == null) {
            throw badRequest("请求参数不完整");
        }

        SysAgentModelConfig scopeLatest = repository.findLatest(scope).orElse(null);
        SysAgentModelConfig activeGlobal = null;
        if (scope.isOverrideScope()) {
            SysAgentModelConfig g = repository.findLatest(AgentModelScope.GLOBAL).orElse(null);
            if (isActive(g)) {
                activeGlobal = g;
            }
        }

        String providerRaw = firstNonBlank(
                req.providerType(),
                activeGlobal != null ? activeGlobal.getProviderType() : null,
                envProviderFor(scope));
        String baseUrlRaw = firstNonBlank(
                req.baseUrl(),
                activeGlobal != null ? activeGlobal.getBaseUrl() : null,
                envBaseUrlFor(scope));
        String modelNameRaw = scope == AgentModelScope.RAG_EMBEDDING
                ? firstNonBlank(req.modelName(), envModelFor(scope))
                : firstNonBlank(
                        req.modelName(),
                        activeGlobal != null ? activeGlobal.getModelName() : null,
                        envModelFor(scope));

        if (isBlank(baseUrlRaw) || isBlank(modelNameRaw)) {
            throw badRequest(NO_AVAILABLE_MODEL_MSG);
        }

        AgentModelProvider provider = parseProviderOrThrow(providerRaw);
        String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(baseUrlRaw);
        validator.validateProviderAndUrlConsistency(provider, normalizedBaseUrl);
        String normalizedModel = validator.validateAndNormalizeModelName(modelNameRaw);
        String targetOrigin = validator.normalizeOrigin(normalizedBaseUrl);

        String plainKey = resolveTestApiKey(
                scope, req, scopeLatest, activeGlobal, targetOrigin);

        if (scope == AgentModelScope.RAG_EMBEDDING) {
            int expectedDim = aiRagProperties != null ? aiRagProperties.getVectorDimension() : 1024;
            return connectionProbe.probeEmbedding(
                    provider, normalizedBaseUrl, normalizedModel, plainKey, expectedDim);
        }

        return connectionProbe.probe(provider, normalizedBaseUrl, normalizedModel, plainKey);
    }

    private String resolveTestApiKey(
            AgentModelScope scope,
            TestAgentModelRequest req,
            SysAgentModelConfig scopeLatest,
            SysAgentModelConfig activeGlobal,
            String targetOrigin) {
        return switch (req.apiKeyAction()) {
            case REPLACE -> {
                if (isBlank(req.apiKey())) {
                    throw badRequest("请输入新的 API Key");
                }
                yield req.apiKey().trim();
            }
            case KEEP -> {
                if (scopeLatest != null && hasStoredKey(scopeLatest)) {
                    verifyOriginMatch(scopeLatest.getApiKeyBoundOrigin(), targetOrigin);
                    yield decryptStoredRow(scope, scopeLatest);
                }
                if (scope.isOverrideScope() && activeGlobal != null && hasStoredKey(activeGlobal)) {
                    verifyOriginMatch(activeGlobal.getApiKeyBoundOrigin(), targetOrigin);
                    yield decryptStoredRow(AgentModelScope.GLOBAL, activeGlobal);
                }
                yield resolveEnvKeyForOrigin(scope, targetOrigin, MISSING_SAVED_KEY_MSG);
            }
            case CLEAR -> {
                if (!scope.isOverrideScope()) {
                    throw badRequest("全局配置不能清空 API Key");
                }
                if (!isBlank(req.baseUrl())) {
                    throw badRequest("保留自定义模型地址时不能清空 API Key");
                }
                if (activeGlobal != null && hasStoredKey(activeGlobal)) {
                    verifyOriginMatch(activeGlobal.getApiKeyBoundOrigin(), targetOrigin);
                    yield decryptStoredRow(AgentModelScope.GLOBAL, activeGlobal);
                }
                yield resolveEnvKeyForOrigin(scope, targetOrigin, MISSING_SAVED_KEY_MSG);
            }
        };
    }

    private String resolveEnvKeyForOrigin(AgentModelScope scope, String targetOrigin, String missingMsg) {
        String envKey = envApiKeyFor(scope);
        String envBaseUrl = envBaseUrlFor(scope);
        if (isBlank(envKey) || isBlank(envBaseUrl)) {
            throw badRequest(missingMsg);
        }
        String envOrigin = validator.normalizeOrigin(envBaseUrl);
        if (!envOrigin.equals(targetOrigin)) {
            throw badRequest(ORIGIN_CHANGED_MSG);
        }
        return envKey.trim();
    }

    private String decryptStoredRow(AgentModelScope rowScope, SysAgentModelConfig row) {
        int keyVersion = (row.getKeyVersion() != null && row.getKeyVersion() > 0)
                ? row.getKeyVersion()
                : 1;
        return crypto.decrypt(
                row.getApiKeyCiphertext(),
                row.getApiKeyNonce(),
                rowScope,
                row.getRevision(),
                keyVersion);
    }

    private RoleConfigView buildRoleView(
            AgentModelScope scope,
            SysAgentModelConfig roleRow,
            SysAgentModelConfig activeGlobal,
            boolean masterKeyConfigured) {
        boolean roleActive = isActive(roleRow);
        boolean globalActive = isActive(activeGlobal);
        String activeSource = switch (scope) {
            case HOME_CHAT -> "HOME_CHAT";
            case RAG_EMBEDDING -> "RAG_EMBEDDING";
            default -> "ROLE";
        };
        String source = roleActive ? activeSource : (globalActive ? "GLOBAL" : "ENV");
        int revision = roleRow != null && roleRow.getRevision() != null ? roleRow.getRevision() : 0;

        List<String> overrides = new ArrayList<>();
        if (roleActive) {
            if (!isBlank(roleRow.getProviderType())) {
                overrides.add("providerType");
            }
            if (!isBlank(roleRow.getBaseUrl())) {
                overrides.add("baseUrl");
            }
            if (!isBlank(roleRow.getModelName())) {
                overrides.add("modelName");
            }
            if (hasStoredKey(roleRow)) {
                overrides.add("apiKey");
            }
        }

        String effectiveProviderType = firstNonBlank(
                roleActive ? roleRow.getProviderType() : null,
                globalActive ? activeGlobal.getProviderType() : null,
                envProviderFor(scope));
        String effectiveBaseUrl = firstNonBlank(
                roleActive ? roleRow.getBaseUrl() : null,
                globalActive ? activeGlobal.getBaseUrl() : null,
                envBaseUrlFor(scope));
        String effectiveModelName = scope == AgentModelScope.RAG_EMBEDDING
                ? firstNonBlank(
                        roleActive ? roleRow.getModelName() : null,
                        envModelFor(scope))
                : firstNonBlank(
                        roleActive ? roleRow.getModelName() : null,
                        globalActive ? activeGlobal.getModelName() : null,
                        envModelFor(scope));

        boolean effectiveApiKeyConfigured = computeEffectiveApiKeyConfigured(
                scope, masterKeyConfigured, roleActive ? roleRow : null, globalActive ? activeGlobal : null, effectiveBaseUrl);

        boolean roleKeyConfigured = masterKeyConfigured && roleRow != null && hasStoredKey(roleRow);
        boolean roleUseConfig = roleRow != null && Boolean.TRUE.equals(roleRow.getUseConfig());

        return new RoleConfigView(
                source,
                revision,
                List.copyOf(overrides),
                roleRow != null ? roleRow.getProviderType() : null,
                roleRow != null ? roleRow.getBaseUrl() : null,
                roleRow != null ? roleRow.getModelName() : null,
                roleKeyConfigured,
                roleUseConfig,
                effectiveProviderType,
                effectiveBaseUrl,
                effectiveModelName,
                effectiveApiKeyConfigured,
                roleRow != null ? resolveDisplayName(roleRow.getCreatedBy()) : null,
                roleRow != null ? formatTime(roleRow.getCreateTime()) : null,
                roleRow != null ? roleRow.getChangeNote() : null);
    }

    private EnvironmentFallbackView buildHomeChatEnvFallbackView() {
        String baseUrl = trimToNull(envBaseUrlFor(AgentModelScope.HOME_CHAT));
        String modelName = trimToNull(envModelFor(AgentModelScope.HOME_CHAT));
        boolean apiKeyConfigured = !isBlank(envApiKeyFor(AgentModelScope.HOME_CHAT));
        boolean configured = baseUrl != null && modelName != null && apiKeyConfigured;
        return new EnvironmentFallbackView(
                configured,
                envProviderFor(AgentModelScope.HOME_CHAT),
                baseUrl,
                modelName,
                apiKeyConfigured);
    }

    private EnvironmentFallbackView buildRagEmbeddingEnvFallbackView() {
        String baseUrl = trimToNull(envBaseUrlFor(AgentModelScope.RAG_EMBEDDING));
        String modelName = trimToNull(envModelFor(AgentModelScope.RAG_EMBEDDING));
        boolean apiKeyConfigured = !isBlank(envApiKeyFor(AgentModelScope.RAG_EMBEDDING));
        boolean configured = baseUrl != null && modelName != null && apiKeyConfigured;
        return new EnvironmentFallbackView(
                configured,
                envProviderFor(AgentModelScope.RAG_EMBEDDING),
                baseUrl,
                modelName,
                apiKeyConfigured);
    }

    private String envProviderFor(AgentModelScope scope) {
        if (scope == AgentModelScope.HOME_CHAT) {
            return AgentModelProvider.OPENAI_COMPATIBLE.name();
        }
        if (scope == AgentModelScope.RAG_EMBEDDING) {
            return AgentModelProvider.DASHSCOPE_NATIVE.name();
        }
        return properties.getProvider();
    }

    private String envBaseUrlFor(AgentModelScope scope) {
        if (scope == AgentModelScope.HOME_CHAT) {
            if (openAiProperties == null) {
                return null;
            }
            return isBlank(openAiProperties.getBaseUrl()) ? DEFAULT_HOME_CHAT_BASE_URL : openAiProperties.getBaseUrl().trim();
        }
        if (scope == AgentModelScope.RAG_EMBEDDING) {
            return RagEmbeddingModelResolver.DEFAULT_DASHSCOPE_BASE_URL;
        }
        return properties.getBaseUrl();
    }

    private String envModelFor(AgentModelScope scope) {
        if (scope == AgentModelScope.HOME_CHAT) {
            return openAiProperties != null ? openAiProperties.getChatModel() : null;
        }
        if (scope == AgentModelScope.RAG_EMBEDDING) {
            return ragEmbeddingEnvModel;
        }
        return properties.getModel();
    }

    private String envApiKeyFor(AgentModelScope scope) {
        if (scope == AgentModelScope.HOME_CHAT) {
            return openAiProperties != null ? openAiProperties.getApiKey() : null;
        }
        if (scope == AgentModelScope.RAG_EMBEDDING) {
            return ragEmbeddingEnvApiKey;
        }
        return properties.getApiKey();
    }

    private boolean computeEffectiveApiKeyConfigured(
            AgentModelScope scope,
            boolean masterKeyConfigured,
            SysAgentModelConfig activeRole,
            SysAgentModelConfig activeGlobal,
            String effectiveBaseUrl) {
        if (!masterKeyConfigured) {
            return false;
        }
        String effectiveOrigin = safeOrigin(effectiveBaseUrl);
        if (effectiveOrigin == null) {
            return false;
        }
        if (activeRole != null && hasStoredKey(activeRole)) {
            return effectiveOrigin.equals(activeRole.getApiKeyBoundOrigin());
        }
        if (activeGlobal != null && hasStoredKey(activeGlobal)) {
            return effectiveOrigin.equals(activeGlobal.getApiKeyBoundOrigin());
        }
        String envApiKey = envApiKeyFor(scope);
        String envBaseUrl = envBaseUrlFor(scope);
        if (!isBlank(envApiKey) && !isBlank(envBaseUrl)) {
            return effectiveOrigin.equals(safeOrigin(envBaseUrl));
        }
        return false;
    }

    private ScopeConfigView toScopeConfigView(SysAgentModelConfig row, boolean masterKeyConfigured) {
        if (row == null) {
            return new ScopeConfigView(0, null, null, null, false, false, null, null, null);
        }
        return new ScopeConfigView(
                row.getRevision() != null ? row.getRevision() : 0,
                row.getProviderType(),
                row.getBaseUrl(),
                row.getModelName(),
                masterKeyConfigured && hasStoredKey(row),
                Boolean.TRUE.equals(row.getUseConfig()),
                resolveDisplayName(row.getCreatedBy()),
                formatTime(row.getCreateTime()),
                row.getChangeNote());
    }

    private String resolveDisplayName(Long userId) {
        if (userId == null) {
            return null;
        }
        if (sysUserMapper != null) {
            SysUser user = sysUserMapper.selectById(userId);
            if (user != null) {
                if (!isBlank(user.getNickname())) {
                    return user.getNickname().trim();
                }
                if (!isBlank(user.getUsername())) {
                    return user.getUsername().trim();
                }
            }
        }
        return String.valueOf(userId);
    }

    private String safeOrigin(String rawUrl) {
        if (isBlank(rawUrl)) {
            return null;
        }
        try {
            return validator.normalizeOrigin(rawUrl);
        } catch (BusinessException ex) {
            return null;
        }
    }

    private static List<String> computeChangedFields(SysAgentModelConfig prev, SysAgentModelConfig curr) {
        if (prev == null) {
            List<String> fields = new ArrayList<>();
            if (!isBlank(curr.getProviderType())) {
                fields.add("providerType");
            }
            if (!isBlank(curr.getBaseUrl())) {
                fields.add("baseUrl");
            }
            if (!isBlank(curr.getModelName())) {
                fields.add("modelName");
            }
            if (hasStoredKey(curr)) {
                fields.add("apiKey");
            }
            fields.add("useConfig");
            return List.copyOf(fields);
        }
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(prev.getProviderType(), curr.getProviderType())) {
            changed.add("providerType");
        }
        if (!Objects.equals(prev.getBaseUrl(), curr.getBaseUrl())) {
            changed.add("baseUrl");
        }
        if (!Objects.equals(prev.getModelName(), curr.getModelName())) {
            changed.add("modelName");
        }
        boolean prevHasKey = hasStoredKey(prev);
        boolean currHasKey = hasStoredKey(curr);
        if (prevHasKey != currHasKey
                || (currHasKey && !Objects.equals(prev.getApiKeyFingerprint(), curr.getApiKeyFingerprint()))) {
            changed.add("apiKey");
        }
        if (!Objects.equals(Boolean.TRUE.equals(prev.getUseConfig()), Boolean.TRUE.equals(curr.getUseConfig()))) {
            changed.add("useConfig");
        }
        return List.copyOf(changed);
    }

    private static List<String> sanitizeAllowedHosts(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String formatTime(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        return time.atZone(SHANGHAI_ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static void verifyOriginMatch(String boundOrigin, String targetOrigin) {
        if (boundOrigin == null || !boundOrigin.equals(targetOrigin)) {
            throw badRequest(ORIGIN_CHANGED_MSG);
        }
    }

    private static boolean isActive(SysAgentModelConfig row) {
        return row != null && Boolean.TRUE.equals(row.getUseConfig());
    }

    private static boolean hasStoredKey(SysAgentModelConfig row) {
        return row != null && !isBlank(row.getApiKeyCiphertext()) && !isBlank(row.getApiKeyNonce());
    }

    private static AgentModelScope parseScopeOrThrow(String raw) {
        try {
            return AgentModelScope.parseStrict(raw);
        } catch (IllegalArgumentException ex) {
            throw badRequest(ex.getMessage());
        }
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

    private static String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException badRequest(String message) {
        return new BusinessException(ResultCode.BAD_REQUEST.getCode(), message);
    }
}
