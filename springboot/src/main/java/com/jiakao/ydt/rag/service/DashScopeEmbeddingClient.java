package com.jiakao.ydt.rag.service;

import com.alibaba.dashscope.embeddings.TextEmbedding;
import com.alibaba.dashscope.embeddings.TextEmbeddingOutput;
import com.alibaba.dashscope.embeddings.TextEmbeddingParam;
import com.alibaba.dashscope.embeddings.TextEmbeddingResult;
import com.alibaba.dashscope.embeddings.TextEmbeddingResultItem;
import com.alibaba.dashscope.utils.Constants;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * DashScope text embedding adapter. The SDK client is created on first use.
 */
@Component
public class DashScopeEmbeddingClient implements EmbeddingClient {

    private final AiRagProperties aiRagProperties;
    private final String apiKey;
    private final String model;
    private final Supplier<TextEmbedding> embeddingFactory;
    private volatile TextEmbedding textEmbedding;

    @Autowired
    public DashScopeEmbeddingClient(
            AiRagProperties aiRagProperties,
            @Value("${dashscope.api.key:}") String apiKey,
            @Value("${dashscope.embedding.model:text-embedding-v4}") String model) {
        this(aiRagProperties, apiKey, model, TextEmbedding::new);
    }

    DashScopeEmbeddingClient(
            AiRagProperties aiRagProperties,
            String apiKey,
            String model,
            Supplier<TextEmbedding> embeddingFactory) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "text-embedding-v4" : model.trim();
        this.embeddingFactory = Objects.requireNonNull(embeddingFactory, "embeddingFactory");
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

        TextEmbeddingParam param = TextEmbeddingParam.builder()
                .model(model)
                .texts(normalized)
                .build();
        TextEmbeddingResult result;
        try {
            ensureApiKey();
            result = embeddingClient().call(param);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("DashScope Embedding 调用失败: " + rootMessage(e));
        }

        List<List<Float>> vectors = convertResult(result);
        if (vectors.size() != normalized.size()) {
            throw new BusinessException("DashScope Embedding 返回数量与请求不一致");
        }
        return vectors;
    }

    @Override
    public List<Float> embedQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new BusinessException("检索内容不能为空");
        }
        List<List<Float>> vectors = embed(Collections.singletonList(query.trim()));
        return vectors.get(0);
    }

    private void ensureApiKey() {
        if (apiKey.isBlank()) {
            throw new BusinessException("DASHSCOPE_API_KEY 未配置");
        }
        Constants.apiKey = apiKey;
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

    private List<List<Float>> convertResult(TextEmbeddingResult result) {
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
            if (vector.size() != aiRagProperties.getVectorDimension()) {
                throw new BusinessException("Embedding 向量维度不匹配，期望 "
                        + aiRagProperties.getVectorDimension() + "，实际 " + vector.size());
            }
            vectors.add(List.copyOf(vector));
        }
        return List.copyOf(vectors);
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? throwable.getClass().getSimpleName() : current.getMessage();
    }
}
