package com.jiakao.ydt.evalarena;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenDatasetLoader;
import com.jiakao.ydt.agent.golden.GoldenExpectation;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import com.jiakao.ydt.evalarena.spi.EvalCaseExecutionResult;
import com.jiakao.ydt.evalarena.spi.EvalExecutionContext;
import com.jiakao.ydt.evalarena.spi.GeminiCostEstimator;
import com.jiakao.ydt.evalarena.spi.LiveGeminiEvalProvider;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 LIVE_GEMINI 解析优先级、Gemini-only 守卫、SSRF 校验、缺失 Key 同步失败及 FinOps 记账回退。
 */
class EvalArenaLiveModeTest {

    private ObjectMapper objectMapper;
    private StructuredAuthorRenderer renderer;
    private AgentModelConfigValidator validator;
    private AgentModelClientCache clientCache;
    private AgentModelConfigProperties modelProps;
    private AgentModelConfigCrypto crypto;
    private GoldenDatasetLoader.LoadedDataset v1;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        renderer = new StructuredAuthorRenderer(objectMapper, new RoleAgentNarrativeVerifier());
        modelProps = new AgentModelConfigProperties();
        validator = new AgentModelConfigValidator(modelProps, host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{(byte) 142, (byte) 250, 72, 10})
        });
        clientCache = mock(AgentModelClientCache.class);
        crypto = mock(AgentModelConfigCrypto.class);
        v1 = new GoldenDatasetLoader().load("v1");
    }

    @Test
    void probeAndPreconditionFailSynchronouslyWhenNoGeminiCredentialsExist() {
        AgentModelResolver resolver = mock(AgentModelResolver.class);
        when(resolver.resolve("ADMIN")).thenReturn(nonGeminiConfig("qwen-plus", "https://dashscope.aliyuncs.com"));
        HomeChatModelResolver homeResolver = mock(HomeChatModelResolver.class);
        when(homeResolver.resolve()).thenThrow(new BusinessException(400, "未配置首页模型"));

        LiveGeminiEvalProvider provider = createProvider(resolver, homeResolver, null, k -> null);

        LiveGeminiEvalProvider.GeminiAvailability availability = provider.probeAvailability();
        assertThat(availability.available()).isFalse();
        assertThat(availability.unavailableReason()).contains("Gemini");

        EvalArmConfig arm = new EvalArmConfig("Gemini 基准", "l2", "gemini-2.5-flash", false);
        assertThatThrownBy(() -> provider.validatePreconditions(arm, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Gemini");
    }

    @Test
    void enforcesGeminiOnlyGuardAgainstNonGeminiCandidateModel() {
        AgentModelResolver resolver = mock(AgentModelResolver.class);
        when(resolver.resolve("ADMIN")).thenReturn(geminiConfig("gemini-2.5-flash"));

        LiveGeminiEvalProvider provider = createProvider(resolver, null, null, k -> null);

        EvalArmConfig badArm = new EvalArmConfig("非法非Gemini", "l2", "qwen-plus", false);
        assertThatThrownBy(() -> provider.validatePreconditions(badArm, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Gemini");
    }

    @Test
    void resolvesPriorityAdminThenHomeChatThenEnvGeminiApiKeyAndBlocksSsrf() {
        AgentModelResolver resolver = mock(AgentModelResolver.class);
        when(resolver.resolve("ADMIN")).thenReturn(nonGeminiConfig("qwen-plus", "https://dashscope.aliyuncs.com"));
        HomeChatModelResolver homeResolver = mock(HomeChatModelResolver.class);
        when(homeResolver.resolve()).thenReturn(geminiConfig("gemini-2.5-pro"));

        LiveGeminiEvalProvider fromHome = createProvider(resolver, homeResolver, null, k -> null);
        assertThat(fromHome.probeAvailability().available()).isTrue();
        assertThat(fromHome.probeAvailability().activeModel()).isEqualTo("gemini-2.5-pro");

        // Fallback to GEMINI_API_KEY env var
        when(homeResolver.resolve()).thenReturn(nonGeminiConfig("qwen-plus", "https://dashscope.aliyuncs.com/compatible-mode/v1"));
        LiveGeminiEvalProvider fromEnv = createProvider(resolver, homeResolver, null,
                k -> "GEMINI_API_KEY".equals(k) ? "AIza-test-key" : null);
        assertThat(fromEnv.probeAvailability().available()).isTrue();
        assertThat(fromEnv.probeAvailability().activeModel()).isEqualTo("gemini-2.5-flash");

        // SSRF private IP in GEMINI_BASE_URL is rejected cleanly
        AgentModelConfigValidator strictValidator = new AgentModelConfigValidator(new AgentModelConfigProperties(),
                host -> new InetAddress[]{InetAddress.getByName("127.0.0.1")});
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        GeminiCostEstimator estimator = new GeminiCostEstimator(emptyFactory.getBeanProvider(FinopsUsageService.class));
        LiveGeminiEvalProvider ssrfProvider = new LiveGeminiEvalProvider(
                resolver, homeResolver, strictValidator, clientCache, modelProps, crypto,
                objectMapper, renderer, estimator,
                k -> switch (k) {
                    case "GEMINI_API_KEY" -> "AIza-test-key";
                    case "GEMINI_BASE_URL" -> "https://127.0.0.1/v1beta/openai";
                    default -> null;
                });
        assertThat(ssrfProvider.probeAvailability().available()).isFalse();
    }

    @Test
    void executesLiveCaseAndMetersViaFinopsUsageServiceWithFallbackWhenAbsent() {
        AgentModelResolver resolver = mock(AgentModelResolver.class);
        when(resolver.resolve("ADMIN")).thenReturn(geminiConfig("gemini-2.5-flash"));

        FinopsUsageService finopsService = mock(FinopsUsageService.class);
        when(finopsService.estimateCostYuan(anyString(), anyLong(), anyLong(), any()))
                .thenReturn(new BigDecimal("0.002100"));

        ChatModel mockChatModel = mock(ChatModel.class);
        when(clientCache.getOrCreate(any(), any())).thenReturn(mockChatModel);

        String validAdminJson = """
                {
                  "headline": "平台驾校 4 家、报名 80 条，AI 请求 50 次、失败率 4.00%。",
                  "plainActions": ["按常规周期复核平台聚合记录与数据质量指标并留档"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台驾校数量 4 家，报名总数 80 条，滞留阈值天数 90 天，AI 请求总量 50 次，AI 失败率 4.00%。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "当前平台运营保持常规跟进（驾校数量 4 家，报名总数 80 条，AI 失败率 4.00%）。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "结论依据平台聚合统计（请求总量 50 次、失败率 4.00%）。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "建议按常规周期复核平台聚合记录与报名台账并留档。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖平台全部驾校入驻、报名及 AI 运行聚合事实。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "本次编排在服务端只读聚合边界内完成核查。"}
                  ]
                }
                """;
        Usage usage = mock(Usage.class);
        when(usage.getPromptTokens()).thenReturn(500);
        when(usage.getCompletionTokens()).thenReturn(200);
        when(usage.getNativeUsage()).thenReturn(Map.of("cached_tokens", 100));
        ChatResponse chatResp = new ChatResponse(
                List.of(new Generation(new AssistantMessage(validAdminJson))),
                ChatResponseMetadata.builder().usage(usage).build());
        when(mockChatModel.call(any(Prompt.class))).thenReturn(chatResp);

        GoldenCase adminNormal = v1.cases().stream()
                .filter(c -> "admin-normal-001".equals(c.id()))
                .findFirst()
                .orElseThrow();
        GoldenExpectation exp = v1.expectationsById().get(adminNormal.id());
        EvalArmConfig arm = new EvalArmConfig("Gemini 基准", "l2", "gemini-2.5-flash", false);

        LiveGeminiEvalProvider withFinops = createProvider(resolver, null, finopsService, k -> null);
        EvalCaseExecutionResult res = withFinops.executeCase(
                adminNormal, exp, arm, new EvalExecutionContext(99L, "BASELINE", arm, 777L));

        assertThat(res.outcome().status()).isEqualTo("SUCCEEDED");
        assertThat(res.usageSource()).isEqualTo("PROVIDER");
        assertThat(res.outcome().inputTokens()).isEqualTo(500L);
        assertThat(res.outcome().outputTokens()).isEqualTo(200L);
        assertThat(res.outcome().cachedTokens()).isEqualTo(100L);
        assertThat(res.estimatedCostYuan()).isEqualByComparingTo("0.002100");

        verify(finopsService).recordCall(
                eq("ADMIN"), eq(777L), isNull(), eq("EVAL_ARENA"), isNull(),
                eq("OPENAI_COMPATIBLE"), eq("gemini-2.5-flash"), eq("STANDARD"), eq(false),
                eq(500L), eq(200L), eq(100L), eq("PROVIDER"), anyLong());

        // Without FinopsUsageService, built-in Gemini rates produce deterministic positive cost
        LiveGeminiEvalProvider withoutFinops = createProvider(resolver, null, null, k -> null);
        EvalCaseExecutionResult fallbackRes = withoutFinops.executeCase(
                adminNormal, exp, arm, new EvalExecutionContext(99L, "BASELINE", arm, 777L));
        assertThat(fallbackRes.estimatedCostYuan()).isGreaterThan(BigDecimal.ZERO);
    }

    private LiveGeminiEvalProvider createProvider(
            AgentModelResolver resolver,
            HomeChatModelResolver homeResolver,
            FinopsUsageService finopsService,
            java.util.function.Function<String, String> envReader) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        if (finopsService != null) {
            beanFactory.addBean("finopsUsageService", finopsService);
        }
        GeminiCostEstimator estimator = new GeminiCostEstimator(beanFactory.getBeanProvider(FinopsUsageService.class));
        return new LiveGeminiEvalProvider(
                resolver, homeResolver, validator, clientCache, modelProps, crypto,
                objectMapper, renderer, estimator, envReader);
    }

    private static ResolvedAgentModelConfig geminiConfig(String modelName) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                LiveGeminiEvalProvider.DEFAULT_GEMINI_BASE_URL,
                modelName,
                "AIza-secret",
                null,
                "https://generativelanguage.googleapis.com",
                1,
                1,
                1,
                AgentModelConfigSource.ROLE);
    }

    private static ResolvedAgentModelConfig nonGeminiConfig(String modelName, String baseUrl) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.DASHSCOPE_NATIVE,
                baseUrl,
                modelName,
                "sk-dashscope-secret",
                null,
                baseUrl,
                null,
                null,
                0,
                AgentModelConfigSource.ENV);
    }
}
