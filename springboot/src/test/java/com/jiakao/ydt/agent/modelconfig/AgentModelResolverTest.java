package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T1-3 acceptance tests for Repository + Resolver field-level inheritance, ENV fallback,
 * switch gating, pinned revision resolution, and cross-origin key rejection
 * (SPEC-01 FR-01-01/02/03/09, §10, AC-01-02/03/09/10).
 */
class AgentModelResolverTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private SysAgentModelConfigMapper mapper;
    private AgentModelConfigProperties properties;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;
    private AgentModelConfigRepository repository;
    private DefaultAgentModelResolver resolver;

    @BeforeEach
    void setUp() {
        mapper = mock(SysAgentModelConfigMapper.class);
        properties = new AgentModelConfigProperties();
        properties.setConfigEnabled(true);
        properties.setMasterKey(TEST_MASTER_KEY);
        properties.setKeyVersion(1);
        properties.setProvider("DASHSCOPE_NATIVE");
        properties.setBaseUrl("https://dashscope.aliyuncs.com");
        properties.setApiKey("sk-env-dashscope-key");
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
        resolver = new DefaultAgentModelResolver(properties, repository, crypto, validator);
    }

    @Test
    void returnsEnvironmentFallbackWhenMasterSwitchIsDisabled() {
        properties.setConfigEnabled(false);

        ResolvedAgentModelConfig resolved = resolver.resolve("STUDENT");

        assertThat(resolved.scope()).isEqualTo(AgentModelScope.STUDENT);
        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.DASHSCOPE_NATIVE);
        assertThat(resolved.baseUrl()).isEqualTo("https://dashscope.aliyuncs.com");
        assertThat(resolved.modelName()).isEqualTo("qwen-plus");
        assertThat(resolved.apiKey()).isEqualTo("sk-env-dashscope-key");
        assertThat(resolved.globalRevision()).isNull();
        assertThat(resolved.roleRevision()).isNull();
        verifyNoInteractions(mapper);
    }

    @Test
    void returnsEnvironmentFallbackWhenSwitchEnabledButNoDbRevisionsExist() {
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(mapper.selectLatestByScope("ADMIN")).thenReturn(null);

        ResolvedAgentModelConfig resolved = resolver.resolve("ADMIN");

        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(resolved.modelName()).isEqualTo("qwen-plus");
        assertThat(resolved.apiKey()).isEqualTo("sk-env-dashscope-key");
    }

    @Test
    void resolvesGlobalConfigAndSupportsRoleFieldLevelOverrideWithKeyInheritanceOnSameOrigin() {
        SysAgentModelConfig globalRow = buildEncryptedRow(
                AgentModelScope.GLOBAL, 3, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-deepseek", true);
        SysAgentModelConfig coachRow = new SysAgentModelConfig();
        coachRow.setScopeCode("COACH");
        coachRow.setRevision(2);
        coachRow.setModelName("deepseek-reasoner");
        coachRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("COACH")).thenReturn(coachRow);
        when(mapper.selectLatestByScope("SCHOOL")).thenReturn(null);

        // COACH overrides only modelName; inherits provider, baseUrl, and API key from GLOBAL on the same origin
        ResolvedAgentModelConfig coach = resolver.resolve("COACH");
        assertThat(coach.source()).isEqualTo(AgentModelConfigSource.ROLE);
        assertThat(coach.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(coach.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(coach.modelName()).isEqualTo("deepseek-reasoner");
        assertThat(coach.apiKey()).isEqualTo("sk-global-deepseek");
        assertThat(coach.globalRevision()).isEqualTo(3);
        assertThat(coach.roleRevision()).isEqualTo(2);

        // SCHOOL has no override -> inherits GLOBAL
        ResolvedAgentModelConfig school = resolver.resolve("SCHOOL");
        assertThat(school.source()).isEqualTo(AgentModelConfigSource.GLOBAL);
        assertThat(school.modelName()).isEqualTo("deepseek-chat");
        assertThat(school.globalRevision()).isEqualTo(3);
        assertThat(school.roleRevision()).isNull();
    }

    @Test
    void rejectsRoleCustomUrlWithoutMatchingOriginKeyAndNeverLeaksGlobalOrEnvKey() {
        SysAgentModelConfig globalRow = buildEncryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-deepseek", true);

        // Role overrides baseUrl to a different origin without supplying a key bound to that origin
        SysAgentModelConfig studentRow = new SysAgentModelConfig();
        studentRow.setScopeCode("STUDENT");
        studentRow.setRevision(1);
        studentRow.setProviderType("OPENAI_COMPATIBLE");
        studentRow.setBaseUrl("https://openrouter.ai/api/v1");
        studentRow.setModelName("qwen/qwen-plus");
        studentRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("STUDENT")).thenReturn(studentRow);

        assertThatThrownBy(() -> resolver.resolve("STUDENT"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Even with no GLOBAL row, ENV DashScope key must NEVER be sent to a custom URL origin
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        assertThatThrownBy(() -> resolver.resolve("STUDENT"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void fallsBackToGlobalWhenRoleUseConfigIsFalse() {
        SysAgentModelConfig globalRow = buildEncryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-deepseek", true);
        SysAgentModelConfig disabledRole = buildEncryptedRow(
                AgentModelScope.ADMIN, 4, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://openrouter.ai/api/v1", "other-model", "sk-role-other", false);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("ADMIN")).thenReturn(disabledRole);

        ResolvedAgentModelConfig resolved = resolver.resolve("ADMIN");
        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.GLOBAL);
        assertThat(resolved.modelName()).isEqualTo("deepseek-chat");
        assertThat(resolved.roleRevision()).isNull();
    }

    @Test
    void rejectsBlankUnknownOrGlobalRoleCode() {
        for (String badRole : new String[]{null, "", "GLOBAL", "UNKNOWN"}) {
            assertThatThrownBy(() -> resolver.resolve(badRole))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void resolvesSpecificPinnedRevisionsWithoutReadingLatest() {
        SysAgentModelConfig pinnedGlobal = buildEncryptedRow(
                AgentModelScope.GLOBAL, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-rev2-key", true);
        SysAgentModelConfig pinnedRole = buildEncryptedRow(
                AgentModelScope.COACH, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-reasoner", "sk-coach-rev1-key", true);

        when(mapper.selectByScopeAndRevision("GLOBAL", 2)).thenReturn(pinnedGlobal);
        when(mapper.selectByScopeAndRevision("COACH", 1)).thenReturn(pinnedRole);

        ResolvedAgentModelConfig resolved = resolver.resolvePinned(2, 1, "COACH");
        assertThat(resolved.modelName()).isEqualTo("deepseek-reasoner");
        assertThat(resolved.apiKey()).isEqualTo("sk-coach-rev1-key");
        assertThat(resolved.globalRevision()).isEqualTo(2);
        assertThat(resolved.roleRevision()).isEqualTo(1);
    }

    @Test
    void repositoryTranslatesDuplicateKeyExceptionTo409Conflict() {
        when(mapper.insert(any(SysAgentModelConfig.class)))
                .thenThrow(new DuplicateKeyException("uk_agent_model_scope_revision"));

        SysAgentModelConfig row = new SysAgentModelConfig();
        row.setScopeCode("GLOBAL");
        row.setRevision(1);

        assertThatThrownBy(() -> repository.insertRevision(row))
                .isInstanceOf(BusinessException.class)
                .hasMessage("配置已被其他管理员修改，请刷新")
                .extracting("code").isEqualTo(409);
    }

    private SysAgentModelConfig buildEncryptedRow(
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
        return row;
    }
}
