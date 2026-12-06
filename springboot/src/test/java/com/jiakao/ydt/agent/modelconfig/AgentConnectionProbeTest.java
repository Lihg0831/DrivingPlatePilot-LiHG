package com.jiakao.ydt.agent.modelconfig;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.retry.support.RetryTemplate;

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

/**
 * T1-7 acceptance tests for {@link AgentConnectionProbe}
 * (SPEC-01 FR-01-06/10, §14.3, §16, §17.2/17.3, AC-01-07).
 */
class AgentConnectionProbeTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private HttpServer server;
    private String serverOrigin;
    private AgentModelConfigValidator validator;
    private AgentConnectionProbe probe;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        serverOrigin = "http://127.0.0.1:" + server.getAddress().getPort();

        AgentModelConfigProperties properties = new AgentModelConfigProperties();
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
        probe = new AgentConnectionProbe(validator);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void probesOpenAiCompatibleChatAndPingProbeToolRoundTripSuccessfully() {
        List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger callCount = new AtomicInteger();

        server.createContext("/v1/chat/completions", exchange -> {
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode root = OBJECT_MAPPER.readTree(body);
            int step = callCount.getAndIncrement();
            if (step == 0) {
                // Step 1: basic chat probe (no tools required)
                writeJson(exchange, 200, stopJson("deepseek-chat", "OK"));
                return;
            }
            if (step == 1) {
                // Step 2: tool calling turn 1 -> must include ping_probe tool definition
                assertThat(root.path("tools").toString()).contains("ping_probe");
                writeJson(exchange, 200, toolCallJson("deepseek-chat", "call_ping_1", "ping_probe"));
                return;
            }
            // Step 3: tool calling turn 2 -> must include role:tool response message
            assertThat(root.path("messages").toString()).contains("\"role\":\"tool\"");
            writeJson(exchange, 200, stopJson("deepseek-chat", "pong"));
        });

        AgentModelTestResult result = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE,
                serverOrigin + "/v1",
                "deepseek-chat",
                "sk-probe-secret");

        assertThat(result.success()).isTrue();
        assertThat(result.category()).isEqualTo("OK");
        assertThat(result.chat()).isEqualTo("OK");
        assertThat(result.toolCall()).isEqualTo("OK");
        assertThat(result.model()).isEqualTo("deepseek-chat");
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(result.message()).contains("连接可用").doesNotContain("sk-probe-secret");
        assertThat(callCount.get()).isEqualTo(3);
        assertThat(authHeaders).containsOnly("Bearer sk-probe-secret");
    }

    @Test
    void probesDashScopeNativeToolRoundTripWithShortTimeoutClient() {
        AtomicInteger callCount = new AtomicInteger();
        server.createContext("/api/v1/services/aigc/text-generation/generation", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int step = callCount.getAndIncrement();
            if (step == 0) {
                writeJson(exchange, 200, """
                        {
                          "request_id": "ds-req-1",
                          "output": {
                            "choices": [{
                              "finish_reason": "stop",
                              "message": {"role": "assistant", "content": "OK"}
                            }]
                          },
                          "usage": {"input_tokens": 5, "output_tokens": 2, "total_tokens": 7}
                        }
                        """);
                return;
            }
            if (step == 1) {
                assertThat(body).contains("ping_probe");
                writeJson(exchange, 200, """
                        {
                          "request_id": "ds-req-2",
                          "output": {
                            "choices": [{
                              "finish_reason": "tool_calls",
                              "message": {
                                "role": "assistant",
                                "content": "",
                                "tool_calls": [{
                                  "id": "call_ds_ping",
                                  "type": "function",
                                  "function": {"name": "ping_probe", "arguments": "{}"}
                                }]
                              }
                            }]
                          },
                          "usage": {"input_tokens": 10, "output_tokens": 5, "total_tokens": 15}
                        }
                        """);
                return;
            }
            assertThat(body).contains("\"role\":\"tool\"");
            writeJson(exchange, 200, """
                    {
                      "request_id": "ds-req-3",
                      "output": {
                        "choices": [{
                          "finish_reason": "stop",
                          "message": {"role": "assistant", "content": "pong"}
                        }]
                      },
                      "usage": {"input_tokens": 12, "output_tokens": 3, "total_tokens": 15}
                    }
                    """);
        });

        DashScopeApi dsApi = DashScopeApi.builder()
                .baseUrl(serverOrigin)
                .apiKey("sk-ds-probe-secret")
                .restClientBuilder(AgentConnectionProbe.buildShortTimeoutRestClientBuilder(
                        Duration.ofSeconds(3), Duration.ofSeconds(5)))
                .build();
        DashScopeChatModel dsModel = DashScopeChatModel.builder()
                .dashScopeApi(dsApi)
                .defaultOptions(DashScopeChatOptions.builder().withModel("qwen-plus").build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .build();

        AgentModelTestResult result = probe.probeChatModel(
                dsModel, AgentModelProvider.DASHSCOPE_NATIVE, "qwen-plus");

        assertThat(result.success()).isTrue();
        assertThat(result.category()).isEqualTo("OK");
        assertThat(result.chat()).isEqualTo("OK");
        assertThat(result.toolCall()).isEqualTo("OK");
        assertThat(callCount.get()).isEqualTo(3);
    }

    @Test
    void classifiesAuthFailedRateLimitedRedirectAndInvalidResponseWithoutLeakingSecretOrUpstreamBody() {
        AtomicInteger redirectedCalls = new AtomicInteger();

        server.createContext("/auth401/v1/chat/completions", exchange ->
                writeJson(exchange, 401, "{\"error\":{\"message\":\"RAW_UPSTREAM_SECRET_BODY sk-probe-secret\"}}"));

        server.createContext("/rate429/v1/chat/completions", exchange ->
                writeJson(exchange, 429, "{\"error\":{\"message\":\"RAW_429_DETAIL\"}}"));

        server.createContext("/redirected", exchange -> {
            redirectedCalls.incrementAndGet();
            writeJson(exchange, 200, stopJson("m", "OK"));
        });
        server.createContext("/redir/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().add("Location", serverOrigin + "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        server.createContext("/badjson/v1/chat/completions", exchange ->
                writeText(exchange, 200, "<html>RAW_HTML_ERROR_BODY</html>"));

        AgentModelTestResult authRes = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/auth401/v1", "m", "sk-probe-secret");
        assertThat(authRes.success()).isFalse();
        assertThat(authRes.category()).isEqualTo("AUTH_FAILED");
        assertThat(authRes.chat()).isEqualTo("FAILED");
        assertThat(authRes.message()).doesNotContain("RAW_UPSTREAM_SECRET_BODY", "sk-probe-secret");

        AgentModelTestResult rateRes = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/rate429/v1", "m", "sk-probe-secret");
        assertThat(rateRes.success()).isFalse();
        assertThat(rateRes.category()).isEqualTo("RATE_LIMITED");
        assertThat(rateRes.message()).doesNotContain("RAW_429_DETAIL", "sk-probe-secret");

        AgentModelTestResult redirRes = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/redir/v1", "m", "sk-probe-secret");
        assertThat(redirRes.success()).isFalse();
        assertThat(redirRes.category()).isEqualTo("INVALID_URL");
        assertThat(redirectedCalls.get()).isZero();

        AgentModelTestResult badJsonRes = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/badjson/v1", "m", "sk-probe-secret");
        assertThat(badJsonRes.success()).isFalse();
        assertThat(badJsonRes.category()).isEqualTo("INVALID_RESPONSE");
        assertThat(badJsonRes.message()).doesNotContain("RAW_HTML_ERROR_BODY");
    }

    @Test
    void enforcesShortTimeoutUnderTenSecondsWithZeroRetries() {
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/slow/v1/chat/completions", exchange -> {
            attempts.incrementAndGet();
            try {
                Thread.sleep(6500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            writeJson(exchange, 200, stopJson("m", "OK"));
        });

        long startNanos = System.nanoTime();
        AgentModelTestResult result = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/slow/v1", "m", "sk-probe-secret");
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();

        assertThat(result.success()).isFalse();
        assertThat(result.category()).isEqualTo("TIMEOUT");
        assertThat(result.chat()).isEqualTo("FAILED");
        assertThat(attempts.get()).isEqualTo(1);
        assertThat(elapsedMs).isLessThan(9500L);
    }

    @Test
    void classifiesToolUnsupportedWhenModelIgnoresToolOrUpstreamRejectsToolsParameter() {
        AtomicInteger ignoreToolStep = new AtomicInteger();
        server.createContext("/no-tool/v1/chat/completions", exchange -> {
            if (ignoreToolStep.getAndIncrement() == 0) {
                writeJson(exchange, 200, stopJson("m", "OK"));
                return;
            }
            // Returns plain stop message instead of invoking ping_probe
            writeJson(exchange, 200, stopJson("m", "I cannot call tools"));
        });

        AgentModelTestResult ignored = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/no-tool/v1", "m", "sk-1");
        assertThat(ignored.success()).isFalse();
        assertThat(ignored.category()).isEqualTo("TOOL_UNSUPPORTED");
        assertThat(ignored.chat()).isEqualTo("OK");
        assertThat(ignored.toolCall()).isEqualTo("FAILED");
        assertThat(ignored.message()).isEqualTo("该模型不支持 Agent 所需的工具调用");

        AtomicInteger rejectToolStep = new AtomicInteger();
        server.createContext("/reject-tool/v1/chat/completions", exchange -> {
            if (rejectToolStep.getAndIncrement() == 0) {
                writeJson(exchange, 200, stopJson("m", "OK"));
                return;
            }
            writeJson(exchange, 400, "{\"error\":{\"message\":\"tools parameter is not supported\"}}");
        });

        AgentModelTestResult rejected = probe.probe(
                AgentModelProvider.OPENAI_COMPATIBLE, serverOrigin + "/reject-tool/v1", "m", "sk-1");
        assertThat(rejected.success()).isFalse();
        assertThat(rejected.category()).isEqualTo("TOOL_UNSUPPORTED");
        assertThat(rejected.chat()).isEqualTo("OK");
        assertThat(rejected.toolCall()).isEqualTo("FAILED");
    }

    private static String stopJson(String model, String content) {
        return """
                {
                  "id": "chatcmpl-1",
                  "object": "chat.completion",
                  "created": 1700000000,
                  "model": "%s",
                  "choices": [{
                    "index": 0,
                    "message": {"role": "assistant", "content": "%s"},
                    "finish_reason": "stop"
                  }],
                  "usage": {"prompt_tokens": 5, "completion_tokens": 2, "total_tokens": 7}
                }
                """.formatted(model, content);
    }

    private static String toolCallJson(String model, String callId, String toolName) {
        return """
                {
                  "id": "chatcmpl-tool",
                  "object": "chat.completion",
                  "created": 1700000000,
                  "model": "%s",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "tool_calls": [{
                        "id": "%s",
                        "type": "function",
                        "function": {"name": "%s", "arguments": "{}"}
                      }]
                    },
                    "finish_reason": "tool_calls"
                  }],
                  "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15}
                }
                """.formatted(model, callId, toolName);
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void writeText(HttpExchange exchange, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
