package com.jiakao.ydt.rag;

import com.alibaba.dashscope.embeddings.TextEmbedding;
import com.alibaba.dashscope.embeddings.TextEmbeddingOutput;
import com.alibaba.dashscope.embeddings.TextEmbeddingParam;
import com.alibaba.dashscope.embeddings.TextEmbeddingResult;
import com.alibaba.dashscope.embeddings.TextEmbeddingResultItem;
import com.alibaba.dashscope.utils.Constants;
import com.jiakao.ydt.agent.modelconfig.AgentConnectionProbe;
import com.jiakao.ydt.agent.modelconfig.AgentModelApiKeyAction;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigService;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelOverviewResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.agent.modelconfig.dto.TestAgentModelRequest;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.rag.service.DashScopeEmbeddingClient;
import com.jiakao.ydt.rag.service.RagEmbeddingModelResolver;
import com.jiakao.ydt.security.SecurityUser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagEmbeddingGovernanceTest {

    private static final String MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private AgentModelConfigProperties modelConfigProps;
    private AiRagProperties ragProps;
    private SysAgentModelConfigMapper mapper;
    private AgentModelConfigRepository repository;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;

    @BeforeEach
    void setUp() {
        modelConfigProps = new AgentModelConfigProperties();
        modelConfigProps.setConfigEnabled(true);
        modelConfigProps.setMasterKey(MASTER_KEY);
        modelConfigProps.setKeyVersion(1);
        modelConfigProps.setAllowedHosts(List.of("dashscope.aliyuncs.com", "api.openai.com"));

        ragProps = new AiRagProperties();
        ragProps.setEnabled(true);
        ragProps.setVectorDimension(4);

        mapper = mock(SysAgentModelConfigMapper.class);
        repository = new AgentModelConfigRepository(mapper);
        crypto = new AgentModelConfigCrypto(modelConfigProps);
        validator = new AgentModelConfigValidator(modelConfigProps, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void dashScopeEmbeddingClientPassesPerRequestApiKeyAndDimensionWithoutMutatingGlobalConstants() throws Exception {
        String priorStaticKey = Constants.apiKey;
        Constants.apiKey = "sentinel-do-not-overwrite";
        try {
            TextEmbedding sdk = mock(TextEmbedding.class);
            TextEmbeddingResult result = mock(TextEmbeddingResult.class);
            TextEmbeddingOutput output = mock(TextEmbeddingOutput.class);
            TextEmbeddingResultItem item = mock(TextEmbeddingResultItem.class);
            when(item.getEmbedding()).thenReturn(List.of(0.1, 0.2, 0.3, 0.4));
            when(output.getEmbeddings()).thenReturn(List.of(item));
            when(result.getOutput()).thenReturn(output);
            when(sdk.call(any(TextEmbeddingParam.class))).thenReturn(result);

            DashScopeEmbeddingClient client = new DashScopeEmbeddingClient(
                    ragProps, "sk-embed-local", "text-embedding-v4", () -> sdk);

            List<List<Float>> vectors = client.embed(List.of("交通标志"));
            assertThat(vectors).hasSize(1);
            assertThat(vectors.get(0)).hasSize(4);

            ArgumentCaptor<TextEmbeddingParam> captor = ArgumentCaptor.forClass(TextEmbeddingParam.class);
            verify(sdk).call(captor.capture());
            TextEmbeddingParam param = captor.getValue();
            assertThat(param.getApiKey()).isEqualTo("sk-embed-local");
            assertThat(param.getParameters()).containsEntry("dimension", 4);
            assertThat(Constants.apiKey).isEqualTo("sentinel-do-not-overwrite");
        } finally {
            Constants.apiKey = priorStaticKey;
        }
    }

    @Test
    void resolverInheritsGlobalUrlAndKeyWithoutInheritingGlobalChatModelName() {
        AgentModelConfigCrypto.EncryptedKey globalKey = crypto.encrypt("sk-global-dash", AgentModelScope.GLOBAL, 1);
        SysAgentModelConfig globalRow = new SysAgentModelConfig();
        globalRow.setScopeCode("GLOBAL");
        globalRow.setRevision(1);
        globalRow.setProviderType("DASHSCOPE_NATIVE");
        globalRow.setBaseUrl("https://dashscope.aliyuncs.com");
        globalRow.setModelName("qwen-plus");
        globalRow.setApiKeyCiphertext(globalKey.ciphertext());
        globalRow.setApiKeyNonce(globalKey.nonce());
        globalRow.setApiKeyFingerprint(globalKey.fingerprint());
        globalRow.setApiKeyBoundOrigin("https://dashscope.aliyuncs.com");
        globalRow.setKeyVersion(1);
        globalRow.setUseConfig(true);

        when(mapper.selectList(any())).thenAnswer(inv -> {
            // Repository queries one scope at a time; return globalRow on first/GLOBAL lookup and empty for RAG_EMBEDDING
            return List.of();
        });

        AgentModelConfigRepository stubRepo = mock(AgentModelConfigRepository.class);
        when(stubRepo.findLatest(AgentModelScope.GLOBAL)).thenReturn(java.util.Optional.of(globalRow));
        when(stubRepo.findLatest(AgentModelScope.RAG_EMBEDDING)).thenReturn(java.util.Optional.empty());

        RagEmbeddingModelResolver resolver = new RagEmbeddingModelResolver(
                modelConfigProps, ragProps, stubRepo, crypto, validator, "sk-env-unused", "text-embedding-v4");

        RagEmbeddingModelResolver.ResolvedEmbeddingConfig resolved = resolver.resolve();

        assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.GLOBAL);
        assertThat(resolved.provider()).isEqualTo(AgentModelProvider.DASHSCOPE_NATIVE);
        assertThat(resolved.modelName()).isEqualTo("text-embedding-v4");
        assertThat(resolved.apiKey()).isEqualTo("sk-global-dash");
        assertThat(resolved.vectorDimension()).isEqualTo(4);
    }

    @Test
    void modelConfigServiceExposesRagEmbeddingInOverviewAndRoutesProbeToEmbeddingProbe() {
        AgentConnectionProbe probe = mock(AgentConnectionProbe.class);
        when(probe.probeEmbedding(
                eq(AgentModelProvider.OPENAI_COMPATIBLE),
                eq("https://api.openai.com/v1"),
                eq("text-embedding-3-small"),
                eq("sk-embed-test"),
                eq(4)))
                .thenReturn(new AgentModelTestResult(true, "OK", "OK", "SKIPPED", 42L, "text-embedding-3-small", "向量连接可用"));

        AgentModelConfigRepository stubRepo = mock(AgentModelConfigRepository.class);
        when(stubRepo.findLatest(any())).thenReturn(java.util.Optional.empty());

        AgentModelConfigService service = new AgentModelConfigService(
                modelConfigProps,
                stubRepo,
                crypto,
                validator,
                mock(AgentModelClientCache.class),
                probe,
                new AiRequestGuard(new AiRateLimitProperties()),
                mock(SysUserMapper.class),
                null,
                null,
                ragProps,
                "sk-env-dash",
                "text-embedding-v4");

        AgentModelOverviewResponse overview = service.overview();
        assertThat(overview.ragEnabled()).isTrue();
        assertThat(overview.ragEmbedding()).isNotNull();
        assertThat(overview.ragEmbedding().effectiveModelName()).isEqualTo("text-embedding-v4");

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        AgentModelTestResult res = service.testConnection(
                "RAG_EMBEDDING",
                new TestAgentModelRequest(
                        "OPENAI_COMPATIBLE",
                        "https://api.openai.com/v1",
                        "text-embedding-3-small",
                        AgentModelApiKeyAction.REPLACE,
                        "sk-embed-test"),
                admin);

        assertThat(res.success()).isTrue();
        verify(probe).probeEmbedding(
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.openai.com/v1",
                "text-embedding-3-small",
                "sk-embed-test",
                4);
    }

    @Test
    void probeEmbeddingVerifiesOpenAiCompatibleVectorDimensionAgainstConfiguredDimension() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        try {
            server.createContext("/v1/embeddings", exchange -> {
                byte[] resp = "{\"data\":[{\"index\":0,\"embedding\":[0.1,0.2,0.3,0.4]}]}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            server.start();

            AgentModelConfigProperties localProps = new AgentModelConfigProperties();
            localProps.setAllowHttp(true);
            localProps.setAllowPrivateAddresses(true);
            localProps.setAllowedHosts(List.of("127.0.0.1"));
            AgentModelConfigValidator localValidator = new AgentModelConfigValidator(localProps, host -> {
                try {
                    return new InetAddress[]{InetAddress.getByName("127.0.0.1")};
                } catch (UnknownHostException e) {
                    throw new RuntimeException(e);
                }
            });
            AgentConnectionProbe realProbe = new AgentConnectionProbe(localValidator);
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";

            AgentModelTestResult ok = realProbe.probeEmbedding(
                    AgentModelProvider.OPENAI_COMPATIBLE, baseUrl, "text-embedding-v4", "sk-test", 4);
            assertThat(ok.success()).isTrue();
            assertThat(ok.message()).contains("4");

            AgentModelTestResult mismatch = realProbe.probeEmbedding(
                    AgentModelProvider.OPENAI_COMPATIBLE, baseUrl, "text-embedding-v4", "sk-test", 1024);
            assertThat(mismatch.success()).isFalse();
            assertThat(mismatch.message()).contains("1024").contains("4");
        } finally {
            server.stop(0);
        }
    }
}
