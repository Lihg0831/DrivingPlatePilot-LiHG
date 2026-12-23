package com.jiakao.ydt.agent.modelconfig;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.dashscope.embeddings.TextEmbedding;
import com.alibaba.dashscope.embeddings.TextEmbeddingOutput;
import com.alibaba.dashscope.embeddings.TextEmbeddingParam;
import com.alibaba.dashscope.embeddings.TextEmbeddingResult;
import com.alibaba.dashscope.embeddings.TextEmbeddingResultItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.OkHttp3ClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeoutException;

/**
 * Short-timeout, non-redirecting connectivity & tool-calling probe for candidate model configs
 * (SPEC-01 FR-01-06/10, §14.3, §16, §17.2, §17.3).
 *
 * <p>Uses an isolated HTTP client ({@code connect=3s}, {@code read=5s}, {@code call=8s},
 * {@code followRedirects=false}) and {@code RetryTemplate.maxAttempts(1)} — never injects the
 * 180s {@code @Primary RestClient.Builder}.</p>
 */
@Slf4j
@Component
public class AgentConnectionProbe {

    public static final String CAT_OK = "OK";
    public static final String CAT_INVALID_URL = "INVALID_URL";
    public static final String CAT_AUTH_FAILED = "AUTH_FAILED";
    public static final String CAT_TIMEOUT = "TIMEOUT";
    public static final String CAT_RATE_LIMITED = "RATE_LIMITED";
    public static final String CAT_TOOL_UNSUPPORTED = "TOOL_UNSUPPORTED";
    public static final String CAT_INVALID_RESPONSE = "INVALID_RESPONSE";

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(8);
    private static final String PING_PROBE_TOOL = "ping_probe";

    private final AgentModelConfigValidator validator;

    @Autowired
    public AgentConnectionProbe(AgentModelConfigValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
    }

    public AgentModelTestResult probe(
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String apiKey) {
        long startNanos = System.nanoTime();
        String safeModel = modelName == null ? "" : modelName.trim();
        try {
            Objects.requireNonNull(provider, "provider must not be null");
            String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(baseUrl);
            validator.validateProviderAndUrlConsistency(provider, normalizedBaseUrl);
            String normalizedOrigin = validator.normalizeOrigin(normalizedBaseUrl);
            safeModel = validator.validateAndNormalizeModelName(modelName);
            if (apiKey == null || apiKey.isBlank()) {
                return failure(CAT_AUTH_FAILED, "FAILED", "SKIPPED", startNanos, safeModel,
                        "API Key 不能为空");
            }

            ChatModel chatModel = buildProbeChatModel(
                    provider, normalizedOrigin, normalizedBaseUrl, safeModel, apiKey.trim());
            return probeChatModel(chatModel, provider, safeModel, startNanos);
        } catch (BusinessException ex) {
            return failure(CAT_INVALID_URL, "FAILED", "SKIPPED", startNanos, safeModel, ex.getMessage());
        } catch (Exception ex) {
            return classifyException(ex, false, startNanos, safeModel);
        }
    }

    public AgentModelTestResult probeEmbedding(
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String apiKey,
            int expectedDimension) {
        long startNanos = System.nanoTime();
        String safeModel = modelName == null ? "" : modelName.trim();
        try {
            Objects.requireNonNull(provider, "provider must not be null");
            String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(baseUrl);
            validator.validateProviderAndUrlConsistency(provider, normalizedBaseUrl);
            String normalizedOrigin = validator.normalizeOrigin(normalizedBaseUrl);
            safeModel = validator.validateAndNormalizeModelName(modelName);
            if (apiKey == null || apiKey.isBlank()) {
                return failure(CAT_AUTH_FAILED, "FAILED", "SKIPPED", startNanos, safeModel,
                        "API Key 不能为空");
            }
            int actualDim = switch (provider) {
                case DASHSCOPE_NATIVE -> probeDashScopeEmbeddingDimension(safeModel, apiKey.trim(), expectedDimension);
                case OPENAI_COMPATIBLE -> probeOpenAiEmbeddingDimension(
                        normalizedOrigin, normalizedBaseUrl, safeModel, apiKey.trim(), expectedDimension);
            };
            if (expectedDimension > 0 && actualDim != expectedDimension) {
                return failure(CAT_INVALID_RESPONSE, "FAILED", "SKIPPED", startNanos, safeModel,
                        "Embedding 向量维度不匹配：当前向量库要求 " + expectedDimension + " 维，实际返回 " + actualDim + " 维");
            }
            long latencyMs = elapsedMillis(startNanos);
            log.info("ai_rag_embedding_probe_ok provider={} model={} dim={} latencyMs={}",
                    provider, safeModel, actualDim, latencyMs);
            return new AgentModelTestResult(
                    true, CAT_OK, "OK", "SKIPPED", latencyMs, safeModel,
                    "向量连接可用（维度 " + actualDim + " 匹配）");
        } catch (BusinessException ex) {
            return failure(CAT_INVALID_URL, "FAILED", "SKIPPED", startNanos, safeModel, ex.getMessage());
        } catch (Exception ex) {
            return classifyException(ex, false, startNanos, safeModel);
        }
    }

    private int probeDashScopeEmbeddingDimension(String modelName, String apiKey, int expectedDimension) throws Exception {
        TextEmbeddingParam.TextEmbeddingParamBuilder<?, ?> builder = TextEmbeddingParam.builder()
                .apiKey(apiKey)
                .model(modelName)
                .texts(List.of("连通性测试"));
        if (expectedDimension > 0) {
            builder.parameter("dimension", expectedDimension);
        }
        TextEmbeddingResult result = new TextEmbedding().call(builder.build());
        TextEmbeddingOutput output = result == null ? null : result.getOutput();
        List<TextEmbeddingResultItem> items = output == null ? null : output.getEmbeddings();
        if (items == null || items.isEmpty() || items.get(0) == null || items.get(0).getEmbedding() == null) {
            throw new IllegalStateException("Embedding 返回为空");
        }
        return items.get(0).getEmbedding().size();
    }

    private int probeOpenAiEmbeddingDimension(
            String normalizedOrigin,
            String normalizedBaseUrl,
            String modelName,
            String apiKey,
            int expectedDimension) throws Exception {
        DefaultAgentChatModelFactory.OpenAiEndpoints endpoints =
                DefaultAgentChatModelFactory.resolveOpenAiEndpoints(normalizedOrigin, normalizedBaseUrl);
        RestClient client = buildShortTimeoutRestClientBuilder(CONNECT_TIMEOUT, READ_TIMEOUT).build();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelName);
        body.put("input", List.of("连通性测试"));
        if (expectedDimension > 0) {
            body.put("dimensions", expectedDimension);
        }
        body.put("encoding_format", "float");
        String raw = client.post()
                .uri(endpoints.baseUrl() + endpoints.embeddingsPath())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
        JsonNode root = new ObjectMapper().readTree(raw == null ? "{}" : raw);
        JsonNode emb = root.path("data").path(0).path("embedding");
        if (!emb.isArray() || emb.isEmpty()) {
            throw new IllegalStateException("Embedding 返回向量为空");
        }
        return emb.size();
    }

    AgentModelTestResult probeChatModel(
            ChatModel chatModel,
            AgentModelProvider provider,
            String modelName) {
        return probeChatModel(chatModel, provider, modelName, System.nanoTime());
    }

    private AgentModelTestResult probeChatModel(
            ChatModel chatModel,
            AgentModelProvider provider,
            String modelName,
            long startNanos) {
        // Step 1: Ordinary chat round-trip
        try {
            Prompt chatPrompt = new Prompt(
                    List.of(new UserMessage("请简短回复 OK")),
                    buildChatOptions(provider, modelName, null));
            ChatResponse chatResponse = chatModel.call(chatPrompt);
            String text = extractText(chatResponse);
            if (text == null || text.isBlank()) {
                return failure(CAT_INVALID_RESPONSE, "FAILED", "SKIPPED", startNanos, modelName,
                        "模型返回空响应，请检查模型配置");
            }
        } catch (Exception ex) {
            return classifyException(ex, false, startNanos, modelName);
        }

        // Step 2: Harmless ping_probe tool-calling round-trip with internalToolExecutionEnabled=false
        try {
            ToolCallback pingProbe = pingProbeToolCallback();
            UserMessage toolUserMessage = new UserMessage("请调用 ping_probe 工具完成连通性探测。");
            ChatOptions toolOptions = buildChatOptions(provider, modelName, pingProbe);
            ChatResponse toolTurn1 = chatModel.call(new Prompt(List.of(toolUserMessage), toolOptions));

            AssistantMessage assistant = extractAssistantMessage(toolTurn1);
            AssistantMessage.ToolCall matchedCall = findPingProbeCall(assistant);
            if (matchedCall == null) {
                return failure(CAT_TOOL_UNSUPPORTED, "OK", "FAILED", startNanos, modelName,
                        "该模型不支持 Agent 所需的工具调用");
            }

            String toolOutput = pingProbe.call(matchedCall.arguments());
            String callId = (matchedCall.id() == null || matchedCall.id().isBlank())
                    ? "ping_probe_call_1"
                    : matchedCall.id();
            ToolResponseMessage toolResponse = ToolResponseMessage.builder()
                    .responses(List.of(new ToolResponseMessage.ToolResponse(callId, PING_PROBE_TOOL, toolOutput)))
                    .build();

            List<Message> roundTripMessages = List.of(toolUserMessage, assistant, toolResponse);
            ChatResponse toolTurn2 = chatModel.call(new Prompt(roundTripMessages, toolOptions));
            if (extractAssistantMessage(toolTurn2) == null) {
                return failure(CAT_INVALID_RESPONSE, "OK", "FAILED", startNanos, modelName,
                        "模型工具回传响应格式异常");
            }

            long latencyMs = elapsedMillis(startNanos);
            log.info("ai_agent_model_probe_ok provider={} model={} latencyMs={}",
                    provider, modelName, latencyMs);
            return new AgentModelTestResult(
                    true, CAT_OK, "OK", "OK", latencyMs, modelName, "连接可用，工具调用已通过");
        } catch (Exception ex) {
            return classifyException(ex, true, startNanos, modelName);
        }
    }

    private ChatModel buildProbeChatModel(
            AgentModelProvider provider,
            String normalizedOrigin,
            String normalizedBaseUrl,
            String modelName,
            String apiKey) {
        RestClient.Builder restClientBuilder = buildShortTimeoutRestClientBuilder(CONNECT_TIMEOUT, READ_TIMEOUT);
        WebClient.Builder webClientBuilder = buildShortTimeoutWebClientBuilder(CONNECT_TIMEOUT, CALL_TIMEOUT);
        RetryTemplate noRetryTemplate = RetryTemplate.builder().maxAttempts(1).build();

        return switch (provider) {
            case DASHSCOPE_NATIVE -> {
                DashScopeApi api = DashScopeApi.builder()
                        .baseUrl(normalizedBaseUrl)
                        .apiKey(apiKey)
                        .restClientBuilder(restClientBuilder)
                        .webClientBuilder(webClientBuilder)
                        .build();
                yield DashScopeChatModel.builder()
                        .dashScopeApi(api)
                        .defaultOptions(DashScopeChatOptions.builder().withModel(modelName).build())
                        .retryTemplate(noRetryTemplate)
                        .build();
            }
            case OPENAI_COMPATIBLE -> {
                DefaultAgentChatModelFactory.OpenAiEndpoints endpoints =
                        DefaultAgentChatModelFactory.resolveOpenAiEndpoints(normalizedOrigin, normalizedBaseUrl);
                OpenAiApi api = OpenAiApi.builder()
                        .baseUrl(endpoints.baseUrl())
                        .completionsPath(endpoints.completionsPath())
                        .embeddingsPath(endpoints.embeddingsPath())
                        .apiKey(apiKey)
                        .restClientBuilder(restClientBuilder)
                        .webClientBuilder(webClientBuilder)
                        .build();
                yield OpenAiChatModel.builder()
                        .openAiApi(api)
                        .defaultOptions(OpenAiChatOptions.builder().model(modelName).build())
                        .retryTemplate(noRetryTemplate)
                        .build();
            }
        };
    }

    static RestClient.Builder buildShortTimeoutRestClientBuilder(
            Duration connectTimeout,
            Duration readTimeout) {
        OkHttpClient okHttpClient = new OkHttpClient.Builder()
                .connectTimeout(connectTimeout)
                .readTimeout(readTimeout)
                .writeTimeout(readTimeout)
                .callTimeout(CALL_TIMEOUT)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
        return RestClient.builder()
                .requestFactory(new OkHttp3ClientHttpRequestFactory(okHttpClient))
                .requestInterceptor((request, body, execution) -> {
                    ClientHttpResponse response = execution.execute(request, body);
                    if (response.getStatusCode().is3xxRedirection()) {
                        response.close();
                        throw new ProbeRedirectBlockedException();
                    }
                    if (response.getStatusCode().isError()) {
                        int statusCode = response.getStatusCode().value();
                        response.close();
                        throw new ProbeHttpStatusException(statusCode);
                    }
                    return response;
                });
    }

    private static WebClient.Builder buildShortTimeoutWebClientBuilder(
            Duration connectTimeout,
            Duration responseTimeout) {
        HttpClient jdkHttpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return WebClient.builder()
                .clientConnector(new JdkClientHttpConnector(jdkHttpClient))
                .filter((request, next) -> next.exchange(request).timeout(responseTimeout));
    }

    private static ChatOptions buildChatOptions(
            AgentModelProvider provider,
            String modelName,
            ToolCallback pingProbe) {
        ToolCallingChatOptions options = provider == AgentModelProvider.DASHSCOPE_NATIVE
                ? DashScopeChatOptions.builder().withModel(modelName).build()
                : OpenAiChatOptions.builder().model(modelName).build();
        if (pingProbe != null) {
            options.setToolCallbacks(List.of(pingProbe));
            options.setInternalToolExecutionEnabled(Boolean.FALSE);
        }
        return options;
    }

    private static ToolCallback pingProbeToolCallback() {
        ToolDefinition definition = DefaultToolDefinition.builder()
                .name(PING_PROBE_TOOL)
                .description("Connectivity probe tool. Invoke with empty JSON object {} to verify tool calling.")
                .inputSchema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}")
                .build();
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                return "{\"status\":\"pong\"}";
            }
        };
    }

    private static AssistantMessage extractAssistantMessage(ChatResponse response) {
        if (response == null || response.getResult() == null) {
            return null;
        }
        return response.getResult().getOutput();
    }

    private static String extractText(ChatResponse response) {
        AssistantMessage output = extractAssistantMessage(response);
        return output == null ? null : output.getText();
    }

    private static AssistantMessage.ToolCall findPingProbeCall(AssistantMessage assistant) {
        if (assistant == null || assistant.getToolCalls() == null) {
            return null;
        }
        for (AssistantMessage.ToolCall call : assistant.getToolCalls()) {
            if (call != null && PING_PROBE_TOOL.equals(call.name())) {
                return call;
            }
        }
        return null;
    }

    private AgentModelTestResult classifyException(
            Throwable ex,
            boolean inToolStep,
            long startNanos,
            String modelName) {
        String chatStatus = inToolStep ? "OK" : "FAILED";
        String toolStatus = inToolStep ? "FAILED" : "SKIPPED";

        if (findCause(ex, ProbeRedirectBlockedException.class) != null) {
            return failure(CAT_INVALID_URL, chatStatus, toolStatus, startNanos, modelName,
                    "模型地址发生重定向，已被安全策略拒绝");
        }

        ProbeHttpStatusException statusEx = findCause(ex, ProbeHttpStatusException.class);
        if (statusEx != null) {
            return mapHttpStatus(statusEx.statusCode(), inToolStep, chatStatus, toolStatus, startNanos, modelName);
        }

        RestClientResponseException restEx = findCause(ex, RestClientResponseException.class);
        if (restEx != null) {
            return mapHttpStatus(restEx.getStatusCode().value(), inToolStep, chatStatus, toolStatus, startNanos, modelName);
        }

        if (isTimeoutCause(ex)) {
            return failure(CAT_TIMEOUT, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务连接超时，请检查网关");
        }

        NonTransientAiException nonTransient = findCause(ex, NonTransientAiException.class);
        if (nonTransient != null) {
            Integer parsedStatus = parseLeadingStatus(nonTransient.getMessage());
            if (parsedStatus != null) {
                return mapHttpStatus(parsedStatus, inToolStep, chatStatus, toolStatus, startNanos, modelName);
            }
            if (inToolStep) {
                return failure(CAT_TOOL_UNSUPPORTED, chatStatus, toolStatus, startNanos, modelName,
                        "该模型不支持 Agent 所需的工具调用");
            }
            return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务拒绝请求，请检查模型名或协议配置");
        }

        TransientAiException transientEx = findCause(ex, TransientAiException.class);
        if (transientEx != null) {
            Integer parsedStatus = parseLeadingStatus(transientEx.getMessage());
            if (parsedStatus != null) {
                return mapHttpStatus(parsedStatus, inToolStep, chatStatus, toolStatus, startNanos, modelName);
            }
            return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务返回异常响应，请稍后重试");
        }

        if (findCause(ex, ResourceAccessException.class) != null) {
            return failure(CAT_INVALID_URL, chatStatus, toolStatus, startNanos, modelName,
                    "无法连接到模型服务地址，请检查网络或域名配置");
        }

        if (findCause(ex, RestClientException.class) != null) {
            return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务返回内容无法解析");
        }

        return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                "模型服务响应异常，请检查协议与地址配置");
    }

    private AgentModelTestResult mapHttpStatus(
            int status,
            boolean inToolStep,
            String chatStatus,
            String toolStatus,
            long startNanos,
            String modelName) {
        if (status == 401 || status == 403) {
            return failure(CAT_AUTH_FAILED, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务鉴权失败，请检查 API Key");
        }
        if (status == 429) {
            return failure(CAT_RATE_LIMITED, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务触发限流，请稍后重试");
        }
        if (status >= 300 && status < 400) {
            return failure(CAT_INVALID_URL, chatStatus, toolStatus, startNanos, modelName,
                    "模型地址发生重定向，已被安全策略拒绝");
        }
        if (status == 404 && !inToolStep) {
            return failure(CAT_INVALID_URL, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务接口路径不可用，请检查 Base URL");
        }
        if (inToolStep && (status == 400 || status == 404 || status == 422)) {
            return failure(CAT_TOOL_UNSUPPORTED, chatStatus, toolStatus, startNanos, modelName,
                    "该模型不支持 Agent 所需的工具调用");
        }
        if (status == 400 || status == 422) {
            return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                    "模型服务拒绝请求，请检查模型名或协议配置");
        }
        return failure(CAT_INVALID_RESPONSE, chatStatus, toolStatus, startNanos, modelName,
                "模型服务返回异常响应，请稍后重试");
    }

    private AgentModelTestResult failure(
            String category,
            String chat,
            String toolCall,
            long startNanos,
            String modelName,
            String message) {
        long latencyMs = elapsedMillis(startNanos);
        log.warn("ai_agent_model_probe_failed category={} chat={} toolCall={} model={} latencyMs={}",
                category, chat, toolCall, modelName, latencyMs);
        return new AgentModelTestResult(false, category, chat, toolCall, latencyMs, modelName, message);
    }

    private static boolean isTimeoutCause(Throwable ex) {
        return findCause(ex, SocketTimeoutException.class) != null
                || findCause(ex, HttpTimeoutException.class) != null
                || findCause(ex, TimeoutException.class) != null
                || findCause(ex, InterruptedIOException.class) != null;
    }

    private static Integer parseLeadingStatus(String msg) {
        if (msg == null || msg.length() < 3) {
            return null;
        }
        int end = 0;
        while (end < msg.length() && Character.isDigit(msg.charAt(end))) {
            end++;
        }
        if (end == 3) {
            try {
                return Integer.parseInt(msg.substring(0, 3));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static <T extends Throwable> T findCause(Throwable ex, Class<T> type) {
        Throwable current = ex;
        int depth = 0;
        while (current != null && depth < 16) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            current = current.getCause();
            depth++;
        }
        return null;
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, Duration.ofNanos(System.nanoTime() - startNanos).toMillis());
    }

    private static final class ProbeRedirectBlockedException extends RuntimeException {
    }

    private static final class ProbeHttpStatusException extends RuntimeException {
        private final int statusCode;

        private ProbeHttpStatusException(int statusCode) {
            super("HTTP " + statusCode);
            this.statusCode = statusCode;
        }

        private int statusCode() {
            return statusCode;
        }
    }
}
