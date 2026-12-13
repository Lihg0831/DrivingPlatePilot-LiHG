package com.jiakao.ydt.agent.modelconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 阶段 5（AC-05-06）双协议真实模型联通与工具往返验收（默认离线，仅在
 * {@code RUN_REAL_DASHSCOPE_TESTS=true} 且 {@code DASHSCOPE_API_KEY} 非空时启用）。
 *
 * <p>同时验证 {@link AgentModelProvider#DASHSCOPE_NATIVE}（默认 {@code qwen-plus}）与
 * {@link AgentModelProvider#OPENAI_COMPATIBLE}（读取 {@code DASHSCOPE_CHAT_BASE_URL} 与
 * {@code AI_CHAT_MODEL}，默认 {@code qwen3.8-flash}）在 Boot 3.5.16 + Spring AI 1.1.2 +
 * SAA 1.1.2.4 下的真实对话与 {@code ReactAgent} 工具调用往返。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_REAL_DASHSCOPE_TESTS", matches = "true",
        disabledReason = "真实双协议验收默认离线；需要 RUN_REAL_DASHSCOPE_TESTS=true")
@EnabledIfEnvironmentVariable(named = "DASHSCOPE_API_KEY", matches = ".+",
        disabledReason = "真实双协议验收需要 DASHSCOPE_API_KEY")
class RealDualProtocolModelAcceptanceTest {

    private DefaultAgentChatModelFactory factory;
    private AgentModelConfigValidator validator;
    private String apiKey;
    private String compatBaseUrl;
    private String compatModel;

    @BeforeEach
    void setUp() {
        apiKey = System.getenv("DASHSCOPE_API_KEY").trim();
        String configuredBaseUrl = System.getenv("DASHSCOPE_CHAT_BASE_URL");
        compatBaseUrl = (configuredBaseUrl != null && !configuredBaseUrl.isBlank())
                ? configuredBaseUrl.trim()
                : "https://dashscope.aliyuncs.com/compatible-mode/v1";
        String configuredModel = System.getenv("AI_CHAT_MODEL");
        compatModel = (configuredModel != null && !configuredModel.isBlank())
                ? configuredModel.trim()
                : "qwen3.8-flash";

        AgentModelConfigProperties properties = new AgentModelConfigProperties();
        validator = new AgentModelConfigValidator(properties);
        factory = new DefaultAgentChatModelFactory(validator);
    }

    @Test
    void dashScopeNativeChatReturnsTextAndProviderUsage() {
        String baseUrl = "https://dashscope.aliyuncs.com";
        ResolvedAgentModelConfig config = new ResolvedAgentModelConfig(
                AgentModelScope.GLOBAL,
                AgentModelProvider.DASHSCOPE_NATIVE,
                baseUrl,
                "qwen-plus",
                apiKey,
                "fp-live-native",
                validator.normalizeOrigin(baseUrl),
                1,
                null,
                1,
                AgentModelConfigSource.ENV);

        ChatModel model = factory.create(config, Duration.ofSeconds(30));
        ChatResponse response = model.call(new Prompt("请只回复两个字母 OK"));

        assertThat(response).isNotNull();
        assertThat(response.getResult()).isNotNull();
        String content = response.getResult().getOutput().getText();
        assertThat(content).isNotBlank().doesNotContain(apiKey);
        Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        assertThat(usage).isNotNull();
        assertThat(usage.getPromptTokens()).isNotNull().isPositive();
        assertThat(usage.getTotalTokens()).isNotNull().isPositive();
    }

    @Test
    void openAiCompatibleChatAndReactAgentToolRoundTripSucceedWithConfiguredModel() {
        String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(compatBaseUrl);
        ResolvedAgentModelConfig config = new ResolvedAgentModelConfig(
                AgentModelScope.STUDENT,
                AgentModelProvider.OPENAI_COMPATIBLE,
                normalizedBaseUrl,
                compatModel,
                apiKey,
                "fp-live-openai",
                validator.normalizeOrigin(normalizedBaseUrl),
                1,
                1,
                1,
                AgentModelConfigSource.ENV);

        ChatModel rawModel = factory.create(config, Duration.ofSeconds(45));
        ChatResponse chatResp = rawModel.call(new Prompt("请只回复两个字母 OK"));
        assertThat(chatResp).isNotNull();
        assertThat(chatResp.getResult().getOutput().getText()).isNotBlank().doesNotContain(apiKey);
        Usage usage = chatResp.getMetadata() == null ? null : chatResp.getMetadata().getUsage();
        assertThat(usage).isNotNull();
        assertThat(usage.getPromptTokens()).isNotNull().isPositive();

        // 同步验证 OpenAI 兼容协议 + ReactAgent 四门工具往返
        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        when(mockExamMapper.selectList(any())).thenReturn(List.of());
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of());

        MockExamStatsTool mockExamStatsTool = new MockExamStatsTool(mockExamMapper, questionQueryService);
        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of(mockExamStatsTool));
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of());
        GraphToolCallbackFactory toolCallbackFactory = new GraphToolCallbackFactory(
                drivingTools, roleTools, new ObjectMapper());

        AgentGraphConfigurationLoader loader = new AgentGraphConfigurationLoader(
                new ClassPathResource("agent-graphs-test.yml"));
        AiAgentProperties aiProps = new AiAgentProperties();
        AgentGraphConfigurationValidator graphValidator = new AgentGraphConfigurationValidator(
                drivingTools.names(),
                roleTools.names(),
                AgentGraphConfigurationValidator.featureFlags(aiProps));
        TracedChatModel traced = new TracedChatModel(
                rawModel, compatModel, AgentModelProvider.OPENAI_COMPATIBLE, null);

        AgentGraphRegistry registry = new AgentGraphRegistry(
                loader,
                graphValidator,
                traced,
                new StudentAgentScopeResolver(),
                null,
                toolCallbackFactory,
                aiProps.getGraph());

        AgentGraphRegistry.TracedRun run = registry.runTraced(
                AgentGraphRequest.forStudent(
                        "STUDY_PLAN",
                        "编排验收任务：请直接调用 MOCK_EXAM_STATS 工具（不传任何参数）查询模拟考试统计，然后输出简短占位回复。",
                        null,
                        1,
                        3).withGraphId("placeholder_graph"),
                new SecurityUser(42L, "student", "", "STUDENT", null, true),
                Duration.ofSeconds(90),
                new GraphToolCallbackFactory.KnowledgeInputs(1, ""),
                0L,
                "req-live-openai-compat");

        AgentGraphResult result = run.result();
        assertThat(result.status()).isIn(
                AgentGraphResult.STATUS_COMPLETED,
                AgentGraphResult.STATUS_INCOMPLETE,
                AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.delivery()).isNotBlank().doesNotContain(apiKey);
        assertThat(result.trajectory()).isNotEmpty();
        assertThat(result.trajectory().get(0).event()).isEqualTo(AgentTrajectoryEvent.ROUTE);
        assertThat(result.trajectory().get(result.trajectory().size() - 1).event())
                .isEqualTo(AgentTrajectoryEvent.FINALIZE);
        assertThat(result.trajectory()).anySatisfy(event -> {
            assertThat(event.event()).isEqualTo(AgentTrajectoryEvent.TOOL);
            assertThat(event.toolCalls()).anySatisfy(tc -> {
                assertThat(tc.name()).isEqualTo(MockExamStatsTool.NAME);
                assertThat(tc.ok()).isTrue();
            });
        });
        assertThat(result.trajectory()).anySatisfy(event -> {
            assertThat(event.event()).isIn(AgentTrajectoryEvent.ROUTE, AgentTrajectoryEvent.MODEL);
            assertThat(event.model()).isEqualTo(compatModel);
            assertThat(event.usageSource()).isEqualTo(AgentTrajectoryEvent.USAGE_PROVIDER);
            assertThat(event.promptTokens()).isPositive();
        });
    }
}
