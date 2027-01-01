package com.jiakao.ydt.rag.service;

import com.alibaba.dashscope.embeddings.TextEmbedding;
import com.alibaba.dashscope.embeddings.TextEmbeddingOutput;
import com.alibaba.dashscope.embeddings.TextEmbeddingParam;
import com.alibaba.dashscope.embeddings.TextEmbeddingResult;
import com.alibaba.dashscope.embeddings.TextEmbeddingResultItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.DefaultAgentChatModelFactory;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.OkHttp3ClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Dual-protocol embedding adapter supporting {@link AgentModelProvider#DASHSCOPE_NATIVE}
 * (per-request {@code apiKey} and explicit {@code dimension}, never mutating global static
 * {@code Constants.apiKey}) and {@link AgentModelProvider#OPENAI_COMPATIBLE} {@code /embeddings}.
 * External SDK / HTTP clients are lazily created on first use.
 */
@Component
public class DashScopeEmbeddingClient implements EmbeddingClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration IO_TIMEOUT = Duration.ofSeconds(30);

    private final AiRagProperties aiRagProperties;
    private final String fallbackApiKey;
    private final String fallbackModel;
    private final RagEmbeddingModelResolver resolver;
    private final Supplier<TextEmbedding> embeddingFactory;
    private final ObjectMapper objectMapper;
    private volatile TextEmbedding textEmbedding;
    private volatile RestClient openAiRestClient;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;

    @Autowired
    public DashScopeEmbeddingClient(
            AiRagProperties aiRagProperties,
            @Value("${dashscope.api.key:}") String apiKey,
            @Value("${dashscope.embedding.model:text-embedding-v4}") String model,
            ObjectProvider<RagEmbeddingModelResolver> resolverProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(
                aiRagProperties,
                apiKey,
                model,
                resolverProvider != null ? resolverProvider.getIfAvailable() : null,
                TextEmbedding::new,
                objectMapperProvider != null ? objectMapperProvider.getIfAvailable(ObjectMapper::new) : new ObjectMapper());
    }

    /** Package-private constructor preserved for lazy-init & unit tests. */
    public DashScopeEmbeddingClient(
            AiRagProperties aiRagProperties,
            String apiKey,
            String model,
            Supplier<TextEmbedding> embeddingFactory) {
        this(aiRagProperties, apiKey, model, null, embeddingFactory, new ObjectMapper());
    }

    DashScopeEmbeddingClient(
            AiRagProperties aiRagProperties,
            String apiKey,
            String model,
            RagEmbeddingModelResolver resolver,
            Supplier<TextEmbedding> embeddingFactory,
            ObjectMapper objectMapper) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.fallbackApiKey = apiKey == null ? "" : apiKey.trim();
        this.fallbackModel = model == null || model.isBlank() ? RagEmbeddingModelResolver.DEFAULT_EMBEDDING_MODEL : model.trim();
        this.resolver = resolver;
        this.embeddingFactory = Objects.requireNonNull(embeddingFactory, "embeddingFactory");
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    @Override
    public List<List<Float>> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>(texts.size());
        for (String text : texts) {
            if (text == null || text.isBlank()) {
                throw new BusinessException("Embedding 内容不能为空");
            }
            normalized.add(text.trim());
        }

        RagEmbeddingModelResolver.ResolvedEmbeddingConfig resolved = resolveConfig();
        return switch (resolved.provider()) {
            case DASHSCOPE_NATIVE -> embedDashScopeNative(resolved, normalized);
            case OPENAI_COMPATIBLE -> embedOpenAiCompatible(resolved, normalized);
        };
    }

    @Override
    public List<Float> embedQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new BusinessException("检索内容不能为空");
        }
        List<List<Float>> vectors = embed(Collections.singletonList(query.trim()));
        return vectors.get(0);
    }

    private RagEmbeddingModelResolver.ResolvedEmbeddingConfig resolveConfig() {
        if (resolver != null) {
            return resolver.resolve();
        }
        if (fallbackApiKey.isBlank()) {
            throw new BusinessException("DASHSCOPE_API_KEY 未配置");
        }
        return new RagEmbeddingModelResolver.ResolvedEmbeddingConfig(
                AgentModelProvider.DASHSCOPE_NATIVE,
                RagEmbeddingModelResolver.DEFAULT_DASHSCOPE_BASE_URL,
                fallbackModel,
                fallbackApiKey,
                aiRagProperties.getVectorDimension(),
                AgentModelConfigSource.ENV);
    }

    private List<List<Float>> embedDashScopeNative(
            RagEmbeddingModelResolver.ResolvedEmbeddingConfig config,
            List<String> normalized) {
        TextEmbeddingParam param = TextEmbeddingParam.builder()
                .apiKey(config.apiKey())
                .model(config.modelName())
                .texts(normalized)
                .parameter("dimension", config.vectorDimension())
                .build();
        TextEmbeddingResult result;
        long startedAt = System.nanoTime();
        try {
            result = embeddingClient().call(param);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("DashScope Embedding 调用失败: " + rootMessage(e));
        }

        List<List<Float>> vectors = convertDashScopeResult(result, config.vectorDimension());
        if (vectors.size() != normalized.size()) {
            throw new BusinessException("DashScope Embedding 返回数量与请求不一致");
        }
        recordEmbeddingUsage(config, normalized, extractDashScopeUsageTokens(result),
                extractDashScopeUsageTokens(result) > 0
                        ? FinopsUsageService.USAGE_PROVIDER : FinopsUsageService.USAGE_ESTIMATE,
                (System.nanoTime() - startedAt) / 1_000_000L);
        return vectors;
    }

    private List<List<Float>> embedOpenAiCompatible(
            RagEmbeddingModelResolver.ResolvedEmbeddingConfig config,
            List<String> normalized) {
        URI uri = URI.create(config.baseUrl());
        String origin = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        DefaultAgentChatModelFactory.OpenAiEndpoints endpoints =
                DefaultAgentChatModelFactory.resolveOpenAiEndpoints(origin, config.baseUrl());
        String endpointUrl = endpoints.baseUrl() + endpoints.embeddingsPath();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.modelName());
        body.put("input", normalized);
        body.put("dimensions", config.vectorDimension());
        body.put("encoding_format", "float");

        String rawJson;
        long startedAt = System.nanoTime();
        try {
            rawJson = openAiRestClient().post()
                    .uri(endpointUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("OpenAI 兼容 Embedding 调用失败: " + rootMessage(e));
        }

        List<List<Float>> vectors = parseOpenAiEmbeddings(rawJson, config.vectorDimension());
        if (vectors.size() != normalized.size()) {
            throw new BusinessException("Embedding 返回数量与请求不一致");
        }
        long providerTokens = extractOpenAiUsageTokens(rawJson);
        recordEmbeddingUsage(config, normalized, providerTokens,
                providerTokens > 0 ? FinopsUsageService.USAGE_PROVIDER : FinopsUsageService.USAGE_ESTIMATE,
                (System.nanoTime() - startedAt) / 1_000_000L);
        return vectors;
    }

    public List<List<Float>> parseOpenAiEmbeddings(String rawJson, int expectedDimension) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new BusinessException("Embedding 返回为空");
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode data = root.path("data");
            if (!data.isArray() || data.isEmpty()) {
                throw new BusinessException("Embedding 返回向量为空");
            }
            record IndexedVec(int index, List<Float> vector) {}
            List<IndexedVec> parsed = new ArrayList<>(data.size());
            int fallbackIdx = 0;
            for (JsonNode item : data) {
                JsonNode emb = item.path("embedding");
                if (!emb.isArray() || emb.isEmpty()) {
                    throw new BusinessException("Embedding 返回了无效向量");
                }
                List<Float> vector = new ArrayList<>(emb.size());
                for (JsonNode num : emb) {
                    if (!num.isNumber()) {
                        throw new BusinessException("Embedding 返回了非数值向量项");
                    }
                    vector.add((float) num.asDouble());
                }
                if (vector.size() != expectedDimension) {
                    throw new BusinessException("Embedding 向量维度不匹配，期望 "
                            + expectedDimension + "，实际 " + vector.size());
                }
                int idx = item.has("index") && item.get("index").isInt() ? item.get("index").asInt() : fallbackIdx;
                parsed.add(new IndexedVec(idx, List.copyOf(vector)));
                fallbackIdx++;
            }
            parsed.sort(Comparator.comparingInt(IndexedVec::index));
            return parsed.stream().map(IndexedVec::vector).toList();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("Embedding 响应解析失败: " + rootMessage(e));
        }
    }

    private TextEmbedding embeddingClient() {
        TextEmbedding current = textEmbedding;
        if (current == null) {
            synchronized (this) {
                current = textEmbedding;
                if (current == null) {
                    current = embeddingFactory.get();
                    if (current == null) {
                        throw new BusinessException("DashScope Embedding 客户端创建失败");
                    }
                    textEmbedding = current;
                }
            }
        }
        return current;
    }

    private RestClient openAiRestClient() {
        RestClient current = openAiRestClient;
        if (current == null) {
            synchronized (this) {
                current = openAiRestClient;
                if (current == null) {
                    OkHttpClient okHttp = new OkHttpClient.Builder()
                            .connectTimeout(CONNECT_TIMEOUT)
                            .readTimeout(IO_TIMEOUT)
                            .writeTimeout(IO_TIMEOUT)
                            .callTimeout(IO_TIMEOUT)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build();
                    current = RestClient.builder()
                            .requestFactory(new OkHttp3ClientHttpRequestFactory(okHttp))
                            .requestInterceptor((request, body, execution) -> {
                                ClientHttpResponse response = execution.execute(request, body);
                                if (response.getStatusCode().is3xxRedirection()) {
                                    response.close();
                                    throw new BusinessException("Embedding 服务地址发生重定向，已被安全策略拒绝");
                                }
                                return response;
                            })
                            .build();
                    openAiRestClient = current;
                }
            }
        }
        return current;
    }

    private List<List<Float>> convertDashScopeResult(TextEmbeddingResult result, int expectedDimension) {
        if (result == null || result.getOutput() == null) {
            throw new BusinessException("DashScope Embedding 返回为空");
        }
        TextEmbeddingOutput output = result.getOutput();
        List<TextEmbeddingResultItem> items = output.getEmbeddings();
        if (items == null || items.isEmpty()) {
            throw new BusinessException("DashScope Embedding 返回向量为空");
        }

        List<List<Float>> vectors = new ArrayList<>(items.size());
        for (TextEmbeddingResultItem item : items) {
            if (item == null || item.getEmbedding() == null || item.getEmbedding().isEmpty()) {
                throw new BusinessException("DashScope Embedding 返回了无效向量");
            }
            List<Float> vector = new ArrayList<>(item.getEmbedding().size());
            for (Double value : item.getEmbedding()) {
                if (value == null) {
                    throw new BusinessException("DashScope Embedding 返回了空向量值");
                }
                vector.add(value.floatValue());
            }
            if (vector.size() != expectedDimension) {
                throw new BusinessException("Embedding 向量维度不匹配，期望 "
                        + expectedDimension + "，实际 " + vector.size());
            }
            vectors.add(List.copyOf(vector));
        }
        return List.copyOf(vectors);
    }

    private void recordEmbeddingUsage(
            RagEmbeddingModelResolver.ResolvedEmbeddingConfig config,
            List<String> texts,
            long providerInputTokens,
            String usageSource,
            long durationMs) {
        if (finopsUsageService == null) {
            return;
        }
        long inputTokens = providerInputTokens > 0 ? providerInputTokens : estimateTextsTokens(texts);
        finopsUsageService.recordCall(
                "SYSTEM",
                null,
                null,
                FinopsFeatureCode.EMBEDDING,
                null,
                config.provider().name(),
                config.modelName(),
                FinopsTierLevel.EMBEDDING.name(),
                false,
                inputTokens,
                0L,
                null,
                usageSource,
                Math.max(0L, durationMs));
    }

    private static long estimateTextsTokens(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return 0L;
        }
        long total = 0L;
        for (String t : texts) {
            if (t != null && !t.isEmpty()) {
                total += Math.max(1L, FinopsUsageService.estimateTextTokens(t));
            }
        }
        return total;
    }

    private static long extractDashScopeUsageTokens(TextEmbeddingResult result) {
        if (result == null || result.getUsage() == null || result.getUsage().getTotalTokens() == null) {
            return 0L;
        }
        return Math.max(0L, result.getUsage().getTotalTokens());
    }

    private long extractOpenAiUsageTokens(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return 0L;
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode usage = root.path("usage");
            if (usage.isObject()) {
                long prompt = usage.path("prompt_tokens").asLong(0L);
                long total = usage.path("total_tokens").asLong(0L);
                return Math.max(0L, prompt > 0 ? prompt : total);
            }
        } catch (Exception ignored) {
            // Fall back to estimate
        }
        return 0L;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? throwable.getClass().getSimpleName() : current.getMessage();
    }
}
