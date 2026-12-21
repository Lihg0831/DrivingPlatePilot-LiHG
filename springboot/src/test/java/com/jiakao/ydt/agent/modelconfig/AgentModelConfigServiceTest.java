package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.agent.modelconfig.dto.AgentModelOverviewResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionPageResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.agent.modelconfig.dto.RoleConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.agent.modelconfig.dto.ScopeConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.TestAgentModelRequest;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T1-7 acceptance tests for {@link AgentModelConfigService}
 * (SPEC-01 FR-01-01..04, FR-01-06..08, §14, §16, §23).
 */
class AgentModelConfigServiceTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private SysAgentModelConfigMapper mapper;
    private SysUserMapper userMapper;
    private AgentModelConfigProperties properties;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;
    private AgentModelConfigRepository repository;
    private AgentModelClientCache clientCache;
    private AgentConnectionProbe connectionProbe;
    private AiRateLimitProperties rateLimitProperties;
    private AiRequestGuard requestGuard;
    private AgentModelConfigService service;
    private SecurityUser adminUser;

    @BeforeEach
    void setUp() {
        mapper = mock(SysAgentModelConfigMapper.class);
        userMapper = mock(SysUserMapper.class);
        properties = new AgentModelConfigProperties();
        properties.setConfigEnabled(false);
        properties.setMasterKey(TEST_MASTER_KEY);
        properties.setKeyVersion(1);
        properties.setAllowedHosts(List.of("api.deepseek.com", "openrouter.ai", "dashscope.aliyuncs.com"));
        properties.setProvider("DASHSCOPE_NATIVE");
        properties.setBaseUrl("https://dashscope.aliyuncs.com");
        properties.setApiKey("sk-env-dashscope");
        properties.setModel("qwen-plus");

        crypto = new AgentModelConfigCrypto(properties);
        validator = new AgentModelConfigValidator(properties, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        repository = new AgentModelConfigRepository(mapper);
        clientCache = mock(AgentModelClientCache.class);
        connectionProbe = mock(AgentConnectionProbe.class);
        rateLimitProperties = new AiRateLimitProperties();
        rateLimitProperties.setAdminModelTestRequestsPerWindow(5);
        requestGuard = new AiRequestGuard(rateLimitProperties);

        service = new AgentModelConfigService(
                properties, repository, crypto, validator, clientCache, connectionProbe, requestGuard, userMapper);

        adminUser = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        SysUser adminEntity = new SysUser();
        adminEntity.setId(1L);
        adminEntity.setUsername("admin");
        adminEntity.setNickname("平台管理员");
        when(userMapper.selectById(1L)).thenReturn(adminEntity);
    }

    @Test
    void overviewReturnsNonSensitiveDataAndAllowedHostsBannerFlagsWithoutCallingResolverEvenWhenMasterKeyMissing() {
        properties.setMasterKey("");
        properties.setAllowedHosts(List.of());
        AgentModelConfigCrypto noKeyCrypto = new AgentModelConfigCrypto(properties);
        AgentModelConfigService noKeyService = new AgentModelConfigService(
                properties, repository, noKeyCrypto, validator, clientCache, connectionProbe, requestGuard, userMapper);

        SysAgentModelConfig globalRow = new SysAgentModelConfig();
        globalRow.setScopeCode("GLOBAL");
        globalRow.setRevision(3);
        globalRow.setProviderType("OPENAI_COMPATIBLE");
        globalRow.setBaseUrl("https://api.deepseek.com/v1");
        globalRow.setModelName("deepseek-chat");
        globalRow.setApiKeyCiphertext("cipher");
        globalRow.setApiKeyNonce("nonce");
        globalRow.setApiKeyBoundOrigin("https://api.deepseek.com");
        globalRow.setUseConfig(true);
        globalRow.setCreatedBy(1L);
        globalRow.setCreateTime(LocalDateTime.of(2026, 11, 24, 21, 0, 0));

        SysAgentModelConfig coachRow = new SysAgentModelConfig();
        coachRow.setScopeCode("COACH");
        coachRow.setRevision(2);
        coachRow.setModelName("deepseek-reasoner");
        coachRow.setUseConfig(true);
        coachRow.setCreatedBy(99L);
        coachRow.setCreateTime(LocalDateTime.of(2026, 11, 24, 21, 30, 0));

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("COACH")).thenReturn(coachRow);
        when(mapper.selectLatestByScope("STUDENT")).thenReturn(null);
        when(mapper.selectLatestByScope("SCHOOL")).thenReturn(null);
        when(mapper.selectLatestByScope("ADMIN")).thenReturn(null);
        when(userMapper.selectById(99L)).thenReturn(null);

        AgentModelOverviewResponse overview = noKeyService.overview();

        assertThat(overview.enabled()).isFalse();
        assertThat(overview.masterKeyConfigured()).isFalse();
        assertThat(overview.allowedHostsConfigured()).isFalse();
        assertThat(overview.allowedHosts()).isEmpty();
        assertThat(overview.environmentFallback().configured()).isTrue();
        assertThat(overview.environmentFallback().apiKeyConfigured()).isTrue();

        assertThat(overview.global().revision()).isEqualTo(3);
        assertThat(overview.global().apiKeyConfigured()).isFalse();
        assertThat(overview.global().updatedBy()).isEqualTo("平台管理员");
        assertThat(overview.global().updatedAt()).isEqualTo("2026-11-24T21:00:00+08:00");

        RoleConfigView coach = overview.roles().get("COACH");
        assertThat(coach.source()).isEqualTo("ROLE");
        assertThat(coach.revision()).isEqualTo(2);
        assertThat(coach.overrides()).containsExactly("modelName");
        assertThat(coach.effectiveProviderType()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(coach.effectiveBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(coach.effectiveModelName()).isEqualTo("deepseek-reasoner");
        assertThat(coach.apiKeyConfigured()).isFalse();
        assertThat(coach.effectiveApiKeyConfigured()).isFalse();
        assertThat(coach.updatedBy()).isEqualTo("99");

        RoleConfigView student = overview.roles().get("STUDENT");
        assertThat(student.source()).isEqualTo("GLOBAL");
        assertThat(student.revision()).isEqualTo(0);
        assertThat(student.overrides()).isEmpty();
        assertThat(student.effectiveApiKeyConfigured()).isFalse();
    }

    @Test
    void saveGlobalAndKeepReEncryptsWithNewRevisionAadAndEnforcesOptimisticLocking() {
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        SaveAgentModelConfigRequest firstReq = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1/", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-global-secret", true, "初始化全局");

        ScopeConfigView saved1 = service.saveRevision("GLOBAL", firstReq, adminUser);

        assertThat(saved1.revision()).isEqualTo(1);
        assertThat(saved1.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(saved1.modelName()).isEqualTo("deepseek-chat");
        assertThat(saved1.apiKeyConfigured()).isTrue();

        ArgumentCaptor<SysAgentModelConfig> rowCaptor = ArgumentCaptor.forClass(SysAgentModelConfig.class);
        verify(mapper).insert(rowCaptor.capture());
        SysAgentModelConfig row1 = rowCaptor.getValue();
        assertThat(row1.getScopeCode()).isEqualTo("GLOBAL");
        assertThat(row1.getRevision()).isEqualTo(1);
        assertThat(row1.getApiKeyBoundOrigin()).isEqualTo("https://api.deepseek.com");
        assertThat(crypto.decrypt(row1.getApiKeyCiphertext(), row1.getApiKeyNonce(),
                AgentModelScope.GLOBAL, 1, 1)).isEqualTo("sk-global-secret");

        // Second save with KEEP re-encrypts with revision=2 AAD
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(row1);
        SaveAgentModelConfigRequest secondReq = new SaveAgentModelConfigRequest(
                1, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-reasoner",
                AgentModelApiKeyAction.KEEP, null, true, "切换推理模型");

        ScopeConfigView saved2 = service.saveRevision("GLOBAL", secondReq, adminUser);
        assertThat(saved2.revision()).isEqualTo(2);

        verify(mapper, org.mockito.Mockito.times(2)).insert(rowCaptor.capture());
        SysAgentModelConfig row2 = rowCaptor.getValue();
        assertThat(row2.getRevision()).isEqualTo(2);
        assertThat(row2.getApiKeyNonce()).isNotEqualTo(row1.getApiKeyNonce());
        assertThat(crypto.decrypt(row2.getApiKeyCiphertext(), row2.getApiKeyNonce(),
                AgentModelScope.GLOBAL, 2, 1)).isEqualTo("sk-global-secret");
        // Decryption using revision 1 AAD against row2 ciphertext must fail
        assertThatThrownBy(() -> crypto.decrypt(row2.getApiKeyCiphertext(), row2.getApiKeyNonce(),
                AgentModelScope.GLOBAL, 1, 1)).isInstanceOf(BusinessException.class);

        // Stale expectedRevision -> 409
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(row2);
        assertThatThrownBy(() -> service.saveRevision("GLOBAL", secondReq, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("配置已被其他管理员修改，请刷新")
                .extracting("code").isEqualTo(409);
    }

    @Test
    void saveRoleEnforcesInheritedProviderUrlConsistencyClearPolicyAndOriginBinding() {
        SysAgentModelConfig globalDashScope = encryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "sk-ds-global", true);
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalDashScope);
        when(mapper.selectLatestByScope("COACH")).thenReturn(null);

        // Role overrides baseUrl without overriding providerType -> inherits DASHSCOPE_NATIVE -> must reject non-DashScope URL
        SaveAgentModelConfigRequest badInheritedProvider = new SaveAgentModelConfigRequest(
                0, null, "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-ds", true, null);
        assertThatThrownBy(() -> service.saveRevision("COACH", badInheritedProvider, adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Role custom URL with CLEAR -> rejected 400
        SaveAgentModelConfigRequest clearWithCustomUrl = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.CLEAR, null, true, null);
        assertThatThrownBy(() -> service.saveRevision("COACH", clearWithCustomUrl, adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Role without custom URL + CLEAR -> allowed (clears role key override)
        SaveAgentModelConfigRequest clearInherited = new SaveAgentModelConfigRequest(
                0, null, null, "qwen-max",
                AgentModelApiKeyAction.CLEAR, null, true, "只覆盖模型名");
        ScopeConfigView coachSaved = service.saveRevision("COACH", clearInherited, adminUser);
        assertThat(coachSaved.revision()).isEqualTo(1);
        assertThat(coachSaved.apiKeyConfigured()).isFalse();
        assertThat(coachSaved.modelName()).isEqualTo("qwen-max");

        // Role previously saved with custom URL + key, now switches URL without replacing key -> rejected 400
        SysAgentModelConfig existingCoachWithDeepSeek = encryptedRow(
                AgentModelScope.COACH, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-coach-ds", true);
        when(mapper.selectLatestByScope("COACH")).thenReturn(existingCoachWithDeepSeek);
        SaveAgentModelConfigRequest changeOriginKeep = new SaveAgentModelConfigRequest(
                2, "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1", "qwen/qwen-plus",
                AgentModelApiKeyAction.KEEP, null, true, null);
        assertThatThrownBy(() -> service.saveRevision("COACH", changeOriginKeep, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("地址已更换，请重新输入该地址的 API Key")
                .extracting("code").isEqualTo(400);
    }

    @Test
    void testConnectionValidatesBeforeDecryptEnforcesKeepOriginBindingInheritanceAndRateLimit() {
        SysAgentModelConfig globalRow = encryptedRow(
                AgentModelScope.GLOBAL, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-ds", true);
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("STUDENT")).thenReturn(null);

        // 1. Disallowed/SSRF URL rejected before probe
        TestAgentModelRequest badUrlReq = new TestAgentModelRequest(
                "OPENAI_COMPATIBLE", "http://127.0.0.1:8080/v1", "m", AgentModelApiKeyAction.REPLACE, "sk-1");
        assertThatThrownBy(() -> service.testConnection("GLOBAL", badUrlReq, adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        verifyNoInteractions(connectionProbe);

        // 2. KEEP on changed URL origin rejected BEFORE probe or decryption
        TestAgentModelRequest changedOriginKeep = new TestAgentModelRequest(
                "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1", "qwen/qwen-plus",
                AgentModelApiKeyAction.KEEP, null);
        assertThatThrownBy(() -> service.testConnection("STUDENT", changedOriginKeep, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("地址已更换，请重新输入该地址的 API Key")
                .extracting("code").isEqualTo(400);
        verifyNoInteractions(connectionProbe);

        // 3. CLEAR with custom URL rejected BEFORE probe
        TestAgentModelRequest clearWithUrl = new TestAgentModelRequest(
                "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1", "qwen/qwen-plus",
                AgentModelApiKeyAction.CLEAR, null);
        assertThatThrownBy(() -> service.testConnection("STUDENT", clearWithUrl, adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        verifyNoInteractions(connectionProbe);

        // 4. KEEP on inherited same-origin GLOBAL URL succeeds and decrypts inherited GLOBAL key
        AgentModelTestResult okResult = new AgentModelTestResult(
                true, "OK", "OK", "OK", 120L, "deepseek-reasoner", "连接可用，工具调用已通过");
        when(connectionProbe.probe(AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-reasoner", "sk-global-ds"))
                .thenReturn(okResult);

        TestAgentModelRequest validInherited = new TestAgentModelRequest(
                null, null, "deepseek-reasoner", AgentModelApiKeyAction.KEEP, null);
        AgentModelTestResult actual = service.testConnection("STUDENT", validInherited, adminUser);
        assertThat(actual).isEqualTo(okResult);

        // 5. Rate limit exceeded on 6th call (limit=5, calls 1..4 consumed 4 tokens? Wait: checkAdminModelTest runs at start of testConnection!)
        // Calls 1..4 already ran (4 calls), 5th call passes, 6th throws 429
        service.testConnection("STUDENT", validInherited, adminUser);
        assertThatThrownBy(() -> service.testConnection("STUDENT", validInherited, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("模型连接测试过于频繁，请稍后重试")
                .extracting("code").isEqualTo(429);
    }

    @Test
    void saveAndTestFailWith500WhenMasterKeyIsMissing() {
        properties.setMasterKey("");
        AgentModelConfigCrypto noKeyCrypto = new AgentModelConfigCrypto(properties);
        AgentModelConfigService noKeyService = new AgentModelConfigService(
                properties, repository, noKeyCrypto, validator, clientCache, connectionProbe, requestGuard, userMapper);

        SaveAgentModelConfigRequest saveReq = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-1", true, null);
        assertThatThrownBy(() -> noKeyService.saveRevision("GLOBAL", saveReq, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("主密钥未配置，无法读取或保存密钥")
                .extracting("code").isEqualTo(500);

        TestAgentModelRequest testReq = new TestAgentModelRequest(
                "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-1");
        assertThatThrownBy(() -> noKeyService.testConnection("GLOBAL", testReq, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("主密钥未配置，无法读取或保存密钥")
                .extracting("code").isEqualTo(500);
        verifyNoInteractions(connectionProbe);
    }

    @Test
    void revisionsReturnsDescendingHistoryWithChangedFieldsAndNonSecretPayload() {
        SysAgentModelConfig rev2 = encryptedRow(
                AgentModelScope.GLOBAL, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-reasoner", "sk-1", true);
        rev2.setChangeNote("升级模型");
        rev2.setCreatedBy(1L);
        rev2.setCreateTime(LocalDateTime.of(2026, 11, 25, 10, 0, 0));

        SysAgentModelConfig rev1 = encryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-1", true);
        rev1.setChangeNote("初始版本");
        rev1.setCreatedBy(1L);
        rev1.setCreateTime(LocalDateTime.of(2026, 11, 24, 10, 0, 0));

        when(mapper.selectRevisionsByScope("GLOBAL", 0, 20)).thenReturn(List.of(rev2, rev1));
        when(mapper.countByScope("GLOBAL")).thenReturn(2L);

        AgentModelRevisionPageResponse page = service.revisions("GLOBAL", 1, 20);

        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.pageSize()).isEqualTo(20);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).revision()).isEqualTo(2);
        assertThat(page.items().get(0).changedFields()).containsExactly("modelName");
        assertThat(page.items().get(0).updatedBy()).isEqualTo("平台管理员");
        assertThat(page.items().get(0).updatedAt()).isEqualTo("2026-11-25T10:00:00+08:00");
        assertThat(page.items().get(1).revision()).isEqualTo(1);
        assertThat(page.items().get(1).changedFields())
                .contains("providerType", "baseUrl", "modelName", "apiKey", "useConfig");
    }

    @Test
    void overviewAndHomeChatOperationsUseOpenAiPropertiesFallbackAndKeepFourWorkspaceRoles() {
        OpenAiProperties openAiProperties = new OpenAiProperties();
        openAiProperties.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
        openAiProperties.setChatModel("qwen-plus");
        openAiProperties.setApiKey("sk-home-env-key");
        HomeChatAgentProperties homeProps = new HomeChatAgentProperties();
        homeProps.setAgentEnabled(true);

        AgentModelConfigService homeService = new AgentModelConfigService(
                properties, repository, crypto, validator, clientCache, connectionProbe, requestGuard,
                userMapper, openAiProperties, homeProps);

        when(mapper.selectLatestByScope(any())).thenReturn(null);

        AgentModelOverviewResponse overview = homeService.overview();
        assertThat(overview.roles().keySet()).containsExactly("STUDENT", "COACH", "SCHOOL", "ADMIN");
        assertThat(overview.homeChatAgentEnabled()).isTrue();
        assertThat(overview.homeChatEnvironmentFallback().configured()).isTrue();
        assertThat(overview.homeChatEnvironmentFallback().provider()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(overview.homeChatEnvironmentFallback().baseUrl())
                .isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(overview.homeChatEnvironmentFallback().modelName()).isEqualTo("qwen-plus");
        assertThat(overview.homeChatEnvironmentFallback().apiKeyConfigured()).isTrue();
        assertThat(overview.homeChat().source()).isEqualTo("ENV");
        assertThat(overview.homeChat().effectiveProviderType()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(overview.homeChat().effectiveBaseUrl())
                .isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(overview.homeChat().effectiveModelName()).isEqualTo("qwen-plus");
        assertThat(overview.homeChat().effectiveApiKeyConfigured()).isTrue();

        SaveAgentModelConfigRequest saveReq = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1/", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-home-ds", true, "首页独立模型");
        ScopeConfigView saved = homeService.saveRevision("HOME_CHAT", saveReq, adminUser);
        assertThat(saved.revision()).isEqualTo(1);
        assertThat(saved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(saved.modelName()).isEqualTo("deepseek-chat");
        assertThat(saved.apiKeyConfigured()).isTrue();
        verify(clientCache).evictAll();

        ArgumentCaptor<SysAgentModelConfig> captor = ArgumentCaptor.forClass(SysAgentModelConfig.class);
        verify(mapper).insert(captor.capture());
        SysAgentModelConfig inserted = captor.getValue();
        assertThat(inserted.getScopeCode()).isEqualTo("HOME_CHAT");
        assertThat(crypto.decrypt(
                inserted.getApiKeyCiphertext(), inserted.getApiKeyNonce(),
                AgentModelScope.HOME_CHAT, 1, 1)).isEqualTo("sk-home-ds");

        // Overview reflects HOME_CHAT override source when active
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(inserted);
        AgentModelOverviewResponse afterSave = homeService.overview();
        assertThat(afterSave.homeChat().source()).isEqualTo("HOME_CHAT");
        assertThat(afterSave.homeChat().overrides())
                .containsExactlyInAnyOrder("providerType", "baseUrl", "modelName", "apiKey");
        assertThat(afterSave.homeChat().effectiveModelName()).isEqualTo("deepseek-chat");

        // Test connection with HOME_CHAT stored key
        AgentModelTestResult okResult = new AgentModelTestResult(
                true, "OK", "OK", "OK", 95L, "deepseek-chat", "连接可用，工具调用已通过");
        when(connectionProbe.probe(AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-home-ds"))
                .thenReturn(okResult);
        AgentModelTestResult testRes = homeService.testConnection(
                "HOME_CHAT",
                new TestAgentModelRequest("OPENAI_COMPATIBLE", "https://api.deepseek.com/v1",
                        "deepseek-chat", AgentModelApiKeyAction.KEEP, null),
                adminUser);
        assertThat(testRes).isEqualTo(okResult);

        // When HOME_CHAT falls back to OpenAiProperties, allowedHosts validation is enforced uniformly
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(null);
        properties.setAllowedHosts(List.of("api.deepseek.com"));
        assertThatThrownBy(() -> homeService.testConnection(
                "HOME_CHAT",
                new TestAgentModelRequest(null, null, null, AgentModelApiKeyAction.KEEP, null),
                adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("模型地址不合法或不允许访问");
    }

    @Test
    void homeChatEnvFallbackDoesNotLeakWorkspacePropertiesWhenOpenAiPropertiesAbsent() {
        when(mapper.selectLatestByScope(any())).thenReturn(null);

        // `service` uses the 8-arg constructor where openAiProperties == null, while workspace `properties` IS configured
        AgentModelOverviewResponse overview = service.overview();
        assertThat(overview.environmentFallback().configured()).isTrue();
        assertThat(overview.homeChatEnvironmentFallback().configured()).isFalse();
        assertThat(overview.homeChatEnvironmentFallback().provider()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(overview.homeChatEnvironmentFallback().baseUrl()).isNull();
        assertThat(overview.homeChatEnvironmentFallback().modelName()).isNull();
        assertThat(overview.homeChatEnvironmentFallback().apiKeyConfigured()).isFalse();
        assertThat(overview.homeChat().effectiveApiKeyConfigured()).isFalse();
    }

    @Test
    void homeChatSupportsEnvFallbackHappyPathInheritanceOptimisticLockingOriginChecksAndRevisions() {
        OpenAiProperties openAiProperties = new OpenAiProperties();
        openAiProperties.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
        openAiProperties.setChatModel("qwen-plus");
        openAiProperties.setApiKey("sk-home-env-key");
        HomeChatAgentProperties homeProps = new HomeChatAgentProperties();
        homeProps.setAgentEnabled(true);

        AgentModelConfigService homeService = new AgentModelConfigService(
                properties, repository, crypto, validator, clientCache, connectionProbe, requestGuard,
                userMapper, openAiProperties, homeProps);

        // 1. Happy-path ENV fallback testConnection uses OpenAiProperties (NOT workspace properties)
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(null);
        AgentModelTestResult envOk = new AgentModelTestResult(
                true, "OK", "OK", "OK", 88L, "qwen-plus", "连接可用，工具调用已通过");
        when(connectionProbe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                "sk-home-env-key"))
                .thenReturn(envOk);
        assertThat(homeService.testConnection(
                "HOME_CHAT",
                new TestAgentModelRequest(null, null, null, AgentModelApiKeyAction.CLEAR, null),
                adminUser)).isEqualTo(envOk);

        // 2. Field-level inheritance from active GLOBAL + optimistic lock 409 + origin-change rejection for KEEP & CLEAR
        SysAgentModelConfig activeGlobal = encryptedRow(
                AgentModelScope.GLOBAL, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-ds", true);
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(activeGlobal);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(null);

        ScopeConfigView inheritedSave = homeService.saveRevision(
                "HOME_CHAT",
                new SaveAgentModelConfigRequest(0, null, null, "deepseek-reasoner",
                        AgentModelApiKeyAction.CLEAR, null, true, "仅覆写首页模型"),
                adminUser);
        assertThat(inheritedSave.revision()).isEqualTo(1);
        assertThat(inheritedSave.apiKeyConfigured()).isFalse();
        assertThat(inheritedSave.modelName()).isEqualTo("deepseek-reasoner");

        SysAgentModelConfig existingHome = encryptedRow(
                AgentModelScope.HOME_CHAT, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-home-ds", true);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(existingHome);

        // Optimistic lock 409
        assertThatThrownBy(() -> homeService.saveRevision(
                "HOME_CHAT",
                new SaveAgentModelConfigRequest(1, null, null, "deepseek-reasoner",
                        AgentModelApiKeyAction.KEEP, null, true, null),
                adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        // Changed origin rejects KEEP
        assertThatThrownBy(() -> homeService.saveRevision(
                "HOME_CHAT",
                new SaveAgentModelConfigRequest(2, "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1",
                        "qwen/qwen-plus", AgentModelApiKeyAction.KEEP, null, true, null),
                adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessage("地址已更换，请重新输入该地址的 API Key")
                .extracting("code").isEqualTo(400);

        // Changed origin with custom URL rejects CLEAR
        assertThatThrownBy(() -> homeService.saveRevision(
                "HOME_CHAT",
                new SaveAgentModelConfigRequest(2, "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1",
                        "qwen/qwen-plus", AgentModelApiKeyAction.CLEAR, null, true, null),
                adminUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // 3. Paged revisions for HOME_CHAT
        existingHome.setChangeNote("首页切换模型");
        existingHome.setCreatedBy(1L);
        existingHome.setCreateTime(LocalDateTime.of(2026, 12, 20, 12, 0, 0));
        SysAgentModelConfig rev1 = encryptedRow(
                AgentModelScope.HOME_CHAT, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-v3", "sk-home-ds", true);
        rev1.setCreatedBy(1L);
        rev1.setCreateTime(LocalDateTime.of(2026, 12, 20, 11, 0, 0));
        when(mapper.selectRevisionsByScope("HOME_CHAT", 0, 20)).thenReturn(List.of(existingHome, rev1));
        when(mapper.countByScope("HOME_CHAT")).thenReturn(2L);

        AgentModelRevisionPageResponse page = homeService.revisions("HOME_CHAT", 1, 20);
        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).revision()).isEqualTo(2);
        assertThat(page.items().get(0).changedFields()).containsExactly("modelName");
    }

    private SysAgentModelConfig encryptedRow(
            AgentModelScope scope,
            int revision,
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String plainKey,
            boolean useConfig) {
        AgentModelConfigCrypto.EncryptedKey enc = crypto.encrypt(plainKey, scope, revision);
        SysAgentModelConfig row = new SysAgentModelConfig();
        row.setScopeCode(scope.name());
        row.setRevision(revision);
        row.setProviderType(provider.name());
        row.setBaseUrl(baseUrl);
        row.setModelName(modelName);
        row.setApiKeyCiphertext(enc.ciphertext());
        row.setApiKeyNonce(enc.nonce());
        row.setApiKeyFingerprint(enc.fingerprint());
        row.setApiKeyBoundOrigin(validator.normalizeOrigin(baseUrl));
        row.setKeyVersion(enc.keyVersion());
        row.setUseConfig(useConfig);
        row.setCreatedBy(1L);
        row.setCreateTime(LocalDateTime.of(2026, 11, 24, 12, 0, 0));
        return row;
    }
}
