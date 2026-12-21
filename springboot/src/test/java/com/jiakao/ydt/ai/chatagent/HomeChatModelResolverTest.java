package com.jiakao.ydt.ai.chatagent;

import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.DefaultAgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HomeChatModelResolverTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private SysAgentModelConfigMapper mapper;
    private AgentModelConfigProperties modelConfigProperties;
    private OpenAiProperties openAiProperties;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;
    private AgentModelConfigRepository repository;
    private AgentModelClientCache clientCache;
    private HomeChatModelResolver resolver;

    @BeforeEach
    void setUp() {
        mapper = mock(SysAgentModelConfigMapper.class);
        modelConfigProperties = new AgentModelConfigProperties();
        modelConfigProperties.setConfigEnabled(true);
        modelConfigProperties.setMasterKey(TEST_MASTER_KEY);
        modelConfigProperties.setKeyVersion(1);
        modelConfigProperties.setAllowedHosts(List.of("api.deepseek.com", "dashscope.aliyuncs.com", "openrouter.ai"));
        modelConfigProperties.setProvider("DASHSCOPE_NATIVE");
        modelConfigProperties.setBaseUrl("https://dashscope.aliyuncs.com");
        modelConfigProperties.setApiKey("sk-role-env");
        modelConfigProperties.setModel("qwen-plus");

        openAiProperties = new OpenAiProperties();
        openAiProperties.setApiKey("sk-home-env");
        openAiProperties.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
        openAiProperties.setChatModel("qwen-plus");

        crypto = new AgentModelConfigCrypto(modelConfigProperties);
        validator = new AgentModelConfigValidator(modelConfigProperties, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        repository = new AgentModelConfigRepository(mapper);
        clientCache = mock(AgentModelClientCache.class);
        resolver = new HomeChatModelResolver(
                modelConfigProperties, openAiProperties, repository, crypto, validator, clientCache);
    }

    @Test
    void resolvesIndependentHomeChatConfigBeforeGlobalAndEnv() {
        AgentModelConfigCrypto.EncryptedKey globalKey = crypto.encrypt("sk-global-key", AgentModelScope.GLOBAL, 1);
        SysAgentModelConfig globalRow = row("GLOBAL", 1, "DASHSCOPE_NATIVE",
                "https://dashscope.aliyuncs.com", "qwen-max", globalKey, "https://dashscope.aliyuncs.com", true);

        AgentModelConfigCrypto.EncryptedKey homeKey = crypto.encrypt("sk-home-deepseek", AgentModelScope.HOME_CHAT, 2);
        SysAgentModelConfig homeRow = row("HOME_CHAT", 2, "OPENAI_COMPATIBLE",
                "https://api.deepseek.com/v1", "deepseek-chat", homeKey, "https://api.deepseek.com", true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);
        ChatModel expectedModel = mock(ChatModel.class);
        when(clientCache.getOrCreate(any(ResolvedAgentModelConfig.class), eq(Duration.ofSeconds(60))))
                .thenReturn(expectedModel);

        HomeChatModelResolver.ResolvedHomeChatClient client = resolver.resolveChatModel(Duration.ofSeconds(60));
        ResolvedAgentModelConfig resolved = client.config();

        assertThat(client.chatModel()).isSameAs(expectedModel);
        assertThat(resolved.scope()).isEqualTo(AgentModelScope.HOME_CHAT);
        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.HOME_CHAT);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(resolved.modelName()).isEqualTo("deepseek-chat");
        assertThat(resolved.apiKey()).isEqualTo("sk-home-deepseek");
        assertThat(resolved.globalRevision()).isEqualTo(1);
        assertThat(resolved.roleRevision()).isEqualTo(2);
    }

    @Test
    void inheritsGlobalProviderBaseUrlAndKeyWhenHomeChatOverridesOnlyModelName() {
        AgentModelConfigCrypto.EncryptedKey globalKey = crypto.encrypt("sk-global-deepseek", AgentModelScope.GLOBAL, 3);
        SysAgentModelConfig globalRow = row("GLOBAL", 3, "OPENAI_COMPATIBLE",
                "https://api.deepseek.com/v1", "deepseek-chat", globalKey, "https://api.deepseek.com", true);

        SysAgentModelConfig homeRow = new SysAgentModelConfig();
        homeRow.setScopeCode("HOME_CHAT");
        homeRow.setRevision(1);
        homeRow.setModelName("deepseek-reasoner");
        homeRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);

        ResolvedAgentModelConfig resolved = resolver.resolve();

        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.HOME_CHAT);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(resolved.modelName()).isEqualTo("deepseek-reasoner");
        assertThat(resolved.apiKey()).isEqualTo("sk-global-deepseek");
    }

    @Test
    void fallsBackToHomeOpenAiEnvWhenConfigDisabledOrBothInactive() {
        modelConfigProperties.setConfigEnabled(false);

        ResolvedAgentModelConfig resolvedWhenDisabled = resolver.resolve();
        assertThat(resolvedWhenDisabled.scope()).isEqualTo(AgentModelScope.HOME_CHAT);
        assertThat(resolvedWhenDisabled.source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(resolvedWhenDisabled.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolvedWhenDisabled.baseUrl()).isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(resolvedWhenDisabled.modelName()).isEqualTo("qwen-plus");
        assertThat(resolvedWhenDisabled.apiKey()).isEqualTo("sk-home-env");

        modelConfigProperties.setConfigEnabled(true);
        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(null);

        ResolvedAgentModelConfig resolvedWhenEmpty = resolver.resolve();
        assertThat(resolvedWhenEmpty.source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(resolvedWhenEmpty.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolvedWhenEmpty.apiKey()).isEqualTo("sk-home-env");
    }

    @Test
    void enforcesAllowedHostsValidatorUniformlyOnHomeEnvFallback() {
        modelConfigProperties.setConfigEnabled(false);
        modelConfigProperties.setAllowedHosts(List.of("api.deepseek.com"));

        assertThatThrownBy(() -> resolver.resolve())
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("模型地址不合法或不允许访问");
    }

    @Test
    void rejectsOriginMismatchWhenHomeChatChangesBaseUrlWithoutOwnKey() {
        AgentModelConfigCrypto.EncryptedKey globalKey = crypto.encrypt("sk-global-dash", AgentModelScope.GLOBAL, 1);
        SysAgentModelConfig globalRow = row("GLOBAL", 1, "DASHSCOPE_NATIVE",
                "https://dashscope.aliyuncs.com", "qwen-plus", globalKey, "https://dashscope.aliyuncs.com", true);

        SysAgentModelConfig homeRow = new SysAgentModelConfig();
        homeRow.setScopeCode("HOME_CHAT");
        homeRow.setRevision(1);
        homeRow.setProviderType("OPENAI_COMPATIBLE");
        homeRow.setBaseUrl("https://api.deepseek.com/v1");
        homeRow.setModelName("deepseek-chat");
        homeRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);

        assertThatThrownBy(() -> resolver.resolve())
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("地址已更换，请重新输入该地址的 API Key");
    }

    @Test
    void inheritsHomeEnvUrlAndKeyWhenGlobalInactiveAndHomeChatOverridesOnlyModelName() {
        SysAgentModelConfig homeRow = new SysAgentModelConfig();
        homeRow.setScopeCode("HOME_CHAT");
        homeRow.setRevision(2);
        homeRow.setModelName("qwen-turbo");
        homeRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);

        ResolvedAgentModelConfig resolved = resolver.resolve();

        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.HOME_CHAT);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolved.baseUrl()).isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(resolved.modelName()).isEqualTo("qwen-turbo");
        assertThat(resolved.apiKey()).isEqualTo("sk-home-env");
        assertThat(resolved.roleRevision()).isEqualTo(2);
    }

    @Test
    void rejectsDifferentOriginCustomUrlWithoutOwnKeyWhenGlobalInactive() {
        SysAgentModelConfig homeRow = new SysAgentModelConfig();
        homeRow.setScopeCode("HOME_CHAT");
        homeRow.setRevision(1);
        homeRow.setProviderType("OPENAI_COMPATIBLE");
        homeRow.setBaseUrl("https://api.deepseek.com/v1");
        homeRow.setModelName("deepseek-chat");
        homeRow.setUseConfig(true);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);

        assertThatThrownBy(() -> resolver.resolve())
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("地址已更换，请重新输入该地址的 API Key");
    }

    @Test
    void fallsBackToActiveGlobalWhenHomeChatUseConfigIsFalse() {
        AgentModelConfigCrypto.EncryptedKey globalKey = crypto.encrypt("sk-global-ds", AgentModelScope.GLOBAL, 4);
        SysAgentModelConfig globalRow = row("GLOBAL", 4, "OPENAI_COMPATIBLE",
                "https://api.deepseek.com/v1", "deepseek-chat", globalKey, "https://api.deepseek.com", true);

        AgentModelConfigCrypto.EncryptedKey homeKey = crypto.encrypt("sk-home-old", AgentModelScope.HOME_CHAT, 2);
        SysAgentModelConfig homeRow = row("HOME_CHAT", 2, "OPENAI_COMPATIBLE",
                "https://openrouter.ai/api/v1", "qwen/qwen-plus", homeKey, "https://openrouter.ai", false);

        when(mapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(mapper.selectLatestByScope("HOME_CHAT")).thenReturn(homeRow);

        ResolvedAgentModelConfig resolved = resolver.resolve();

        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.GLOBAL);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
        assertThat(resolved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(resolved.modelName()).isEqualTo("deepseek-chat");
        assertThat(resolved.apiKey()).isEqualTo("sk-global-ds");
        assertThat(resolved.globalRevision()).isEqualTo(4);
        assertThat(resolved.roleRevision()).isNull();
    }

    @Test
    void defaultWorkspaceResolverRejectsHomeChatScope() {
        DefaultAgentModelResolver workspaceResolver = new DefaultAgentModelResolver(
                modelConfigProperties, repository, crypto, validator);

        assertThatThrownBy(() -> workspaceResolver.resolve("HOME_CHAT"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("角色作用域无效");
    }

    @Test
    void homeChatAgentPropertiesDefaultsToSafeDisabledState() {
        HomeChatAgentProperties props = new HomeChatAgentProperties();

        assertThat(props.isAgentEnabled()).isFalse();
        assertThat(props.isSuggestionsEnabled()).isTrue();
        assertThat(props.getMaxToolRounds()).isEqualTo(2);
        assertThat(props.getMaxTotalToolCalls()).isEqualTo(4);
        assertThat(props.getToolConcurrency()).isEqualTo(2);
        assertThat(props.getToolTimeoutMillis()).isEqualTo(3000L);
        assertThat(props.getMaxTokens()).isEqualTo(1500);
        assertThat(props.getRequestTimeoutSeconds()).isEqualTo(60);
        assertThat(props.getSuggestionTimeoutMillis()).isEqualTo(3000L);
        assertThat(props.getSuggestionMaxTokens()).isEqualTo(180);
    }

    private static SysAgentModelConfig row(
            String scopeCode,
            int revision,
            String providerType,
            String baseUrl,
            String modelName,
            AgentModelConfigCrypto.EncryptedKey key,
            String boundOrigin,
            boolean useConfig) {
        SysAgentModelConfig row = new SysAgentModelConfig();
        row.setScopeCode(scopeCode);
        row.setRevision(revision);
        row.setProviderType(providerType);
        row.setBaseUrl(baseUrl);
        row.setModelName(modelName);
        row.setApiKeyCiphertext(key.ciphertext());
        row.setApiKeyNonce(key.nonce());
        row.setApiKeyFingerprint(key.fingerprint());
        row.setApiKeyBoundOrigin(boundOrigin);
        row.setKeyVersion(key.keyVersion());
        row.setUseConfig(useConfig);
        return row;
    }
}
