package com.jiakao.ydt.agent.modelconfig;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import okhttp3.OkHttpClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.OkHttp3ClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.retry.support.RetryTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * Default {@link AgentRawChatModelFactory} supporting {@link AgentModelProvider#DASHSCOPE_NATIVE}
 * and {@link AgentModelProvider#OPENAI_COMPATIBLE} (SPEC-01 FR-01-03/10, §12, §17.3).
 *
 * <p>Every built client uses an isolated non-redirecting HTTP client with explicit timeouts,
 * re-verifies Origin-binding before construction, avoids double {@code /v1/v1/chat/completions},
 * and overrides Spring AI's default 10-attempt retry template.</p>
 */
@Component
public class DefaultAgentChatModelFactory implements AgentRawChatModelFactory {

    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(180);
    private static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration PROBE_TIMEOUT_THRESHOLD = Duration.ofSeconds(10);
    private static final String ORIGIN_MISMATCH_MSG = "地址已更换，请重新输入该地址的 API Key";

    private final AgentModelConfigValidator validator;

    @Autowired
    public DefaultAgentChatModelFactory(AgentModelConfigValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
    }

    @Override
    public ChatModel create(ResolvedAgentModelConfig config, Duration timeout) {
        Objects.requireNonNull(config, "config must not be null");
        Duration effectiveTimeout = (timeout == null || timeout.isZero() || timeout.isNegative())
                ? DEFAULT_TIMEOUT
                : timeout;

        String normalizedOrigin = validator.normalizeOrigin(config.baseUrl());
        if (!normalizedOrigin.equals(config.apiKeyBoundOrigin())) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), ORIGIN_MISMATCH_MSG);
        }
        validator.validateProviderAndUrlConsistency(config.provider(), config.baseUrl());

        Duration connectTimeout = effectiveTimeout.compareTo(MAX_CONNECT_TIMEOUT) < 0
                ? effectiveTimeout
                : MAX_CONNECT_TIMEOUT;

        RestClient.Builder restClientBuilder = buildRestClientBuilder(connectTimeout, effectiveTimeout);
        WebClient.Builder webClientBuilder = buildWebClientBuilder(connectTimeout, effectiveTimeout);
        RetryTemplate retryTemplate = buildRetryTemplate(effectiveTimeout);

        return switch (config.provider()) {
            case DASHSCOPE_NATIVE -> buildDashScopeModel(config, restClientBuilder, webClientBuilder, retryTemplate);
            case OPENAI_COMPATIBLE -> buildOpenAiModel(
                    config, normalizedOrigin, restClientBuilder, webClientBuilder, retryTemplate);
        };
    }

    private ChatModel buildDashScopeModel(
            ResolvedAgentModelConfig config,
            RestClient.Builder restClientBuilder,
            WebClient.Builder webClientBuilder,
            RetryTemplate retryTemplate) {
        DashScopeApi api = DashScopeApi.builder()
                .baseUrl(config.baseUrl())
                .apiKey(config.apiKey())
                .restClientBuilder(restClientBuilder)
                .webClientBuilder(webClientBuilder)
                .build();

        return DashScopeChatModel.builder()
                .dashScopeApi(api)
                .defaultOptions(DashScopeChatOptions.builder()
                        .withModel(config.modelName())
                        .build())
                .retryTemplate(retryTemplate)
                .build();
    }

    private ChatModel buildOpenAiModel(
            ResolvedAgentModelConfig config,
            String normalizedOrigin,
            RestClient.Builder restClientBuilder,
            WebClient.Builder webClientBuilder,
            RetryTemplate retryTemplate) {
        OpenAiEndpoints endpoints = resolveOpenAiEndpoints(normalizedOrigin, config.baseUrl());

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(endpoints.baseUrl())
                .completionsPath(endpoints.completionsPath())
                .embeddingsPath(endpoints.embeddingsPath())
                .apiKey(config.apiKey())
                .restClientBuilder(restClientBuilder)
                .webClientBuilder(webClientBuilder)
                .build();

        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(config.modelName())
                        .build())
                .retryTemplate(retryTemplate)
                .build();
    }

    public static OpenAiEndpoints resolveOpenAiEndpoints(String normalizedOrigin, String configuredBaseUrl) {
        URI uri = URI.create(configuredBaseUrl.trim());
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isBlank() || "/".equals(rawPath)) {
            return new OpenAiEndpoints(normalizedOrigin, "/v1/chat/completions", "/v1/embeddings");
        }
        String trimmedPath = rawPath;
        while (trimmedPath.length() > 1 && trimmedPath.endsWith("/")) {
            trimmedPath = trimmedPath.substring(0, trimmedPath.length() - 1);
        }
        if ("/".equals(trimmedPath) || trimmedPath.isEmpty()) {
            return new OpenAiEndpoints(normalizedOrigin, "/v1/chat/completions", "/v1/embeddings");
        }
        return new OpenAiEndpoints(
                normalizedOrigin,
                trimmedPath + "/chat/completions",
                trimmedPath + "/embeddings");
    }

    private static RestClient.Builder buildRestClientBuilder(Duration connectTimeout, Duration ioTimeout) {
        OkHttpClient okHttpClient = new OkHttpClient.Builder()
                .connectTimeout(connectTimeout)
                .readTimeout(ioTimeout)
                .writeTimeout(ioTimeout)
                .callTimeout(ioTimeout)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
        return RestClient.builder()
                .requestFactory(new OkHttp3ClientHttpRequestFactory(okHttpClient))
                .requestInterceptor((request, body, execution) -> {
                    ClientHttpResponse response = execution.execute(request, body);
                    if (response.getStatusCode().is3xxRedirection()) {
                        response.close();
                        throw new HttpClientErrorException(
                                response.getStatusCode(), "模型服务端重定向已被安全策略拒绝");
                    }
                    return response;
                });
    }

    private static WebClient.Builder buildWebClientBuilder(Duration connectTimeout, Duration responseTimeout) {
        HttpClient jdkHttpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return WebClient.builder()
                .clientConnector(new JdkClientHttpConnector(jdkHttpClient))
                .filter((request, next) -> next.exchange(request).timeout(responseTimeout));
    }

    private static RetryTemplate buildRetryTemplate(Duration effectiveTimeout) {
        RetryTemplateBuilder builder = RetryTemplate.builder()
                .retryOn(TransientAiException.class)
                .retryOn(ResourceAccessException.class);
        if (effectiveTimeout.compareTo(PROBE_TIMEOUT_THRESHOLD) <= 0) {
            return builder.maxAttempts(1).build();
        }
        return builder.maxAttempts(2)
                .exponentialBackoff(250L, 1.5, 1000L)
                .build();
    }

    public record OpenAiEndpoints(String baseUrl, String completionsPath, String embeddingsPath) {
    }
}
