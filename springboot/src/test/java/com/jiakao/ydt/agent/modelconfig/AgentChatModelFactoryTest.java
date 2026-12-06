package com.jiakao.ydt.agent.modelconfig;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.fasterxml.jackson.databind.JsonNode;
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
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T1-5 acceptance tests for {@link AgentRawChatModelFactory}, {@link DefaultAgentChatModelFactory},
 * {@link AgentModelClientCache}, and real JDK {@link HttpServer} OpenAI-Compatible chat &
 * {@code ReactAgent} tool-calling round-trip (SPEC-01 FR-01-03/10, §11, §12, §17.1/17.3, AC-01-07).
 */
class AgentChatModelFactoryTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private HttpServer server;
    private String serverOrigin;
    private AgentModelConfigProperties properties;
    private AgentModelConfigValidator validator;
    private DefaultAgentChatModelFactory factory;
    private AgentModelClientCache cache;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        serverOrigin = "http://127.0.0.1:" + server.getAddress().getPort();

        properties = new AgentModelConfigProperties();
        properties.setAllowHttp(true);
        properties.setAllowPrivateAddresses(true);
        properties.setAllowedHosts(List.of("127.0.0.1", "dashscope.aliyuncs.com"));

        validator = new AgentModelConfigValidator(properties, host -> {
            try {
                if ("127.0.0.1".equals(host)) {
                    return new InetAddress[]{InetAddress.getByName("127.0.0.1")};
                }
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        factory = new DefaultAgentChatModelFactory(validator);
        cache = new AgentModelClientCache(factory);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void splitsBaseUrlPathCleanlyWithoutDoubleV1AndExecutesBasicChat() {
        List<String> paths = Collections.synchronizedList(new ArrayList<>());
        List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
        List<String> requestedModels = Collections.synchronizedList(new ArrayList<>());

        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode reqJson = OBJECT_MAPPER.readTree(reqBody);
            requestedModels.add(reqJson.path("model").asText());
            writeJson(exchange, 200, """
                    {
                      "id": "chatcmpl-1",
                      "object": "chat.completion",
                      "created": 1700000000,
                      "model": "%s",
                      "choices": [{
                        "index": 0,
                        "message": {"role": "assistant", "content": "模拟回答正常"},
                        "finish_reason": "stop"
                      }],
                      "usage": {"prompt_tokens": 11, "completion_tokens": 7, "total_tokens": 18}
                    }
                    """.formatted(reqJson.path("model").asText()));
        });

        for (String suffixAndExpectedPath : List.of(
                "/v1|/v1/chat/completions",
                "/compatible-mode/v1|/compatible-mode/v1/chat/completions",
                "|/v1/chat/completions")) {
            String[] parts = suffixAndExpectedPath.split("\\|", -1);
            String baseUrl = serverOrigin + parts[0];
            String expectedPath = parts[1];

            ResolvedAgentModelConfig config = openAiConfig(baseUrl, "deepseek-chat", "sk-openai-1", "fp-1", 1);
            ChatModel raw = factory.create(config, Duration.ofSeconds(15));
            assertThat(raw).isInstanceOf(OpenAiChatModel.class);

            ChatResponse response = raw.call(new Prompt("你好"));
            assertThat(response.getResult().getOutput().getText()).isEqualTo("模拟回答正常");
            assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(11);
            assertThat(response.getMetadata().getUsage().getCompletionTokens()).isEqualTo(7);
            assertThat(paths.get(paths.size() - 1)).isEqualTo(expectedPath);
            assertThat(authHeaders.get(authHeaders.size() - 1)).isEqualTo("Bearer sk-openai-1");
            assertThat(requestedModels.get(requestedModels.size() - 1)).isEqualTo("deepseek-chat");
        }
    }

    @Test
    void executesOpenAiCompatibleToolCallingRoundTripThroughAgentGraphBuilderAndReactAgent() {
        List<String> requestBodies = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger routeStep = new AtomicInteger();
        AtomicInteger expertStep = new AtomicInteger();

        server.createContext("/v1/chat/completions", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requestBodies.add(reqBody);
            JsonNode root = OBJECT_MAPPER.readTree(reqBody);
            assertThat(root.path("model").asText()).isEqualTo("gpt-4o-mini");

            String allMessages = root.path("messages").toString();
            if (allMessages.contains("Allowed targets:")) {
                int step = routeStep.getAndIncrement();
                String target = switch (step) {
                    case 0 -> "placeholder_fact_expert";
                    case 1 -> "placeholder_author";
                    default -> "FINISH";
                };
                String content = "{\\\"agent\\\":\\\"" + target + "\\\"}";
                writeJson(exchange, 200, assistantStopJson("gpt-4o-mini", content));
                return;
            }
            if (allMessages.contains("只回显一段固定的占位文本")) {
                if (expertStep.getAndIncrement() == 0) {
                    assertThat(root.has("tools")).as("Expert call must include OpenAI tools schema").isTrue();
                    assertThat(root.path("tools").toString()).contains(MockExamStatsTool.NAME);
                    writeJson(exchange, 200, """
                            {
                              "id": "chatcmpl-tool-1",
                              "object": "chat.completion",
                              "created": 1700000001,
                              "model": "gpt-4o-mini",
                              "choices": [{
                                "index": 0,
                                "message": {
                                  "role": "assistant",
                                  "content": null,
                                  "tool_calls": [{
                                    "id": "call_mock_exam_1",
                                    "type": "function",
                                    "function": {
                                      "name": "%s",
                                      "arguments": "{}"
                                    }
                                  }]
                                },
                                "finish_reason": "tool_calls"
                              }],
                              "usage": {"prompt_tokens": 20, "completion_tokens": 10, "total_tokens": 30}
                            }
                            """.formatted(MockExamStatsTool.NAME));
                    return;
                }
                assertThat(allMessages).as("Second ReactAgent turn must include tool execution result")
                        .contains("\"role\":\"tool\"");
                writeJson(exchange, 200, assistantStopJson("gpt-4o-mini",
                        "占位事实输出：仅用于验证编排，不产出业务结论。"));
                return;
            }
            writeJson(exchange, 200, assistantStopJson("gpt-4o-mini",
                    "占位交付物：仅用于验证编排，不产出业务结论。"));
        });

        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        when(mockExamMapper.selectList(any())).thenReturn(List.of());
        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(
                List.of(new MockExamStatsTool(mockExamMapper, mock(QuestionQueryService.class))));
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of());
        GraphToolCallbackFactory toolCallbackFactory = new GraphToolCallbackFactory(
                drivingTools, roleTools, OBJECT_MAPPER);

        ResolvedAgentModelConfig config = openAiConfig(
                serverOrigin + "/v1", "gpt-4o-mini", "sk-openai-tool-key", "fp-tool", 1);
        ChatModel rawOpenAiModel = cache.getOrCreate(config);
        TracedChatModel tracedOpenAiModel = new TracedChatModel(
                rawOpenAiModel, config.modelName(), config.provider(), null);

        AiAgentProperties agentProperties = new AiAgentProperties();
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs-test.yml")),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(agentProperties)),
                tracedOpenAiModel,
                new StudentAgentScopeResolver(),
                null,
                toolCallbackFactory,
                agentProperties.getGraph());

        AgentGraphRegistry.TracedRun run = registry.runTraced(
                AgentGraphRequest.forStudent("STUDY_PLAN", "verify openai tool call", null, 1, 3)
                        .withGraphId("placeholder_graph"),
                new SecurityUser(42L, "student", "", "STUDENT", null, true),
                Duration.ofSeconds(30),
                new GraphToolCallbackFactory.KnowledgeInputs(1, ""),
                0L,
                "req-openai-tool");

        AgentGraphResult result = run.result();
        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.delivery()).contains("占位交付物");
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .containsExactly(
                        AgentTrajectoryEvent.ROUTE,
                        AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.TOOL,
                        AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.ROUTE,
                        AgentTrajectoryEvent.MODEL,
                        AgentTrajectoryEvent.ROUTE,
                        AgentTrajectoryEvent.FINALIZE);
        AgentTrajectoryEvent toolEvent = result.trajectory().get(2);
        assertThat(toolEvent.toolCalls()).hasSize(1);
        assertThat(toolEvent.toolCalls().get(0).name()).isEqualTo(MockExamStatsTool.NAME);
        assertThat(toolEvent.toolCalls().get(0).ok()).isTrue();
        assertThat(requestBodies).hasSize(6);
    }

    @Test
    void buildsDashScopeNativeChatModelWithPinnedModelAndRejectsOriginMismatch() {
        ResolvedAgentModelConfig dashScopeConfig = new ResolvedAgentModelConfig(
                AgentModelScope.GLOBAL,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com",
                "qwen-plus",
                "sk-dashscope-test",
                "fp-ds",
                "https://dashscope.aliyuncs.com",
                1,
                null,
                1,
                AgentModelConfigSource.GLOBAL);

        ChatModel model = factory.create(dashScopeConfig, Duration.ofSeconds(180));
        assertThat(model).isInstanceOf(DashScopeChatModel.class);
        assertThat(model.getDefaultOptions().getModel()).isEqualTo("qwen-plus");

        ResolvedAgentModelConfig mismatchedOrigin = new ResolvedAgentModelConfig(
                AgentModelScope.COACH,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://openrouter.ai/api/v1",
                "qwen/qwen-plus",
                "sk-wrong-origin",
                "fp-mismatch",
                "https://api.deepseek.com",
                1,
                1,
                1,
                AgentModelConfigSource.ROLE);

        assertThatThrownBy(() -> factory.create(mismatchedOrigin, Duration.ofSeconds(30)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("地址已更换，请重新输入该地址的 API Key")
                .extracting("code").isEqualTo(400);
    }

    @Test
    void doesNotFollowRedirectsOverridesSpringAiDefaultTenRetriesAndHonorsShortTimeout() {
        AtomicInteger completionsAttempts = new AtomicInteger();
        AtomicInteger redirectedCalls = new AtomicInteger();

        server.createContext("/redirected", exchange -> {
            redirectedCalls.incrementAndGet();
            writeJson(exchange, 200, assistantStopJson("m", "should not reach"));
        });
        server.createContext("/redirect/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().add("Location", serverOrigin + "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/retry-check/v1/chat/completions", exchange -> {
            completionsAttempts.incrementAndGet();
            writeJson(exchange, 500, "{\"error\":{\"message\":\"upstream failure\"}}");
        });
        server.createContext("/slow/v1/chat/completions", exchange -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            writeJson(exchange, 200, assistantStopJson("m", "too late"));
        });

        // 1. Redirects must never be followed
        ChatModel redirectModel = factory.create(
                openAiConfig(serverOrigin + "/redirect/v1", "m", "sk-1", "fp-1", 1),
                Duration.ofSeconds(5));
        assertThatThrownBy(() -> redirectModel.call(new Prompt("hi")))
                .isInstanceOf(RuntimeException.class);
        assertThat(redirectedCalls.get()).isZero();

        // 2. Short timeout (<= 10s) uses maxAttempts = 1 (zero retries)
        completionsAttempts.set(0);
        ChatModel probeLikeModel = factory.create(
                openAiConfig(serverOrigin + "/retry-check/v1", "m", "sk-1", "fp-1", 1),
                Duration.ofSeconds(8));
        assertThatThrownBy(() -> probeLikeModel.call(new Prompt("hi")))
                .isInstanceOf(RuntimeException.class);
        assertThat(completionsAttempts.get()).isEqualTo(1);

        // 3. Normal timeout (> 10s) uses maxAttempts = 2 (NOT Spring AI default 10!)
        completionsAttempts.set(0);
        ChatModel normalModel = factory.create(
                openAiConfig(serverOrigin + "/retry-check/v1", "m", "sk-1", "fp-1", 1),
                Duration.ofSeconds(30));
        assertThatThrownBy(() -> normalModel.call(new Prompt("hi")))
                .isInstanceOf(RuntimeException.class);
        assertThat(completionsAttempts.get()).isEqualTo(2);

        // 4. Short timeout aborts slow upstream promptly
        ChatModel slowModel = factory.create(
                openAiConfig(serverOrigin + "/slow/v1", "m", "sk-1", "fp-1", 1),
                Duration.ofSeconds(1));
        long startNanos = System.nanoTime();
        assertThatThrownBy(() -> slowModel.call(new Prompt("hi")))
                .isInstanceOf(ResourceAccessException.class);
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
        assertThat(elapsedMs).isLessThan(2800L);
    }

    @Test
    void cacheIsolatesKeysUses180sDefaultTimeoutBoundsCapacityAndInvalidatesByKeyVersion() {
        ResolvedAgentModelConfig base = openAiConfig(
                serverOrigin + "/v1", "deepseek-chat", "sk-a", null, 1);

        ChatModel defaultFirst = cache.getOrCreate(base);
        ChatModel explicit180s = cache.getOrCreate(base, Duration.ofSeconds(180));
        assertThat(defaultFirst).isSameAs(explicit180s);

        ChatModel diffModel = cache.getOrCreate(
                openAiConfig(serverOrigin + "/v1", "deepseek-reasoner", "sk-a", null, 1));
        assertThat(diffModel).isNotSameAs(defaultFirst);

        // Even with null fingerprint (ENV fallback), distinct plaintext API keys never collide
        ChatModel diffRawKey = cache.getOrCreate(
                openAiConfig(serverOrigin + "/v1", "deepseek-chat", "sk-b", null, 1));
        assertThat(diffRawKey).isNotSameAs(defaultFirst);

        ChatModel diffTimeout = cache.getOrCreate(base, Duration.ofSeconds(15));
        assertThat(diffTimeout).isNotSameAs(defaultFirst);

        ResolvedAgentModelConfig v2 = openAiConfig(
                serverOrigin + "/v1", "deepseek-chat", "sk-a", "fp-v2", 2);
        ChatModel v2Model = cache.getOrCreate(v2);

        cache.invalidateKeyVersion(1);
        assertThat(cache.getOrCreate(base)).isNotSameAs(defaultFirst);
        assertThat(cache.getOrCreate(v2)).isSameAs(v2Model);

        cache.evictAll();
        assertThat(cache.getOrCreate(v2)).isNotSameAs(v2Model);

        // Bounded capacity check: inserting > 64 distinct keys keeps size <= 64
        cache.evictAll();
        for (int i = 0; i < 80; i++) {
            cache.getOrCreate(openAiConfig(
                    serverOrigin + "/v1", "model-" + i, "sk-" + i, "fp-" + i, 1));
        }
        assertThat(cache.size()).isLessThanOrEqualTo(64);
    }

    private ResolvedAgentModelConfig openAiConfig(
            String baseUrl, String modelName, String apiKey, String fingerprint, int keyVersion) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.GLOBAL,
                AgentModelProvider.OPENAI_COMPATIBLE,
                baseUrl,
                modelName,
                apiKey,
                fingerprint,
                serverOrigin,
                1,
                null,
                keyVersion,
                AgentModelConfigSource.GLOBAL);
    }

    private static String assistantStopJson(String model, String content) {
        return """
                {
                  "id": "chatcmpl-stop",
                  "object": "chat.completion",
                  "created": 1700000000,
                  "model": "%s",
                  "choices": [{
                    "index": 0,
                    "message": {"role": "assistant", "content": "%s"},
                    "finish_reason": "stop"
                  }],
                  "usage": {"prompt_tokens": 12, "completion_tokens": 6, "total_tokens": 18}
                }
                """.formatted(model, content);
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
