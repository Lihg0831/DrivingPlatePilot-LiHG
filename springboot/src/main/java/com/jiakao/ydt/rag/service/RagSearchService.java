package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.model.RagSearchHit;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * Validates retrieval requests and maps vector-store evidence to API DTOs.
 */
@Service
public class RagSearchService {

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final EmbeddingClient embeddingClient;
    private final RagVectorStore vectorStore;

    public RagSearchService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.vectorStore = Objects.requireNonNull(vectorStore, "vectorStore");
    }

    public RagSearchResponse search(RagSearchRequest request) {
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用");
        }
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw new BusinessException("检索内容不能为空");
        }
        validateSubject(request.subject());
        int limit = effectiveLimit(request.topK());

        String query = request.query().trim();
        int maxQueryChars = aiRagProperties.getMaxQueryChars();
        if (maxQueryChars > 0 && query.length() > maxQueryChars) {
            throw new BusinessException("检索内容过长，不能超过" + maxQueryChars + "个字符");
        }
        List<Float> queryVector = embeddingClient.embedQuery(query);
        if (queryVector == null || queryVector.size() != aiRagProperties.getVectorDimension()) {
            throw new BusinessException("查询向量维度不匹配");
        }
        List<RagSearchHit> hits = vectorStore.search(queryVector, request.subject(), limit);
        List<RagSearchItem> items = hits == null ? List.of() : hits.stream()
                .filter(Objects::nonNull)
                // Milvus applies the filter, but the service verifies the
                // scope again before evidence can reach the model or caller.
                .filter(hit -> request.subject() == null
                        || Objects.equals(request.subject(), hit.subject()))
                .filter(hit -> hit.score() >= ragProperties.getMinScore())
                .map(RagSearchItem::from)
                .toList();
        return new RagSearchResponse(query, request.subject(), limit, items);
    }

    private int effectiveLimit(Integer requestedTopK) {
        int limit = requestedTopK == null ? ragProperties.getTopK() : requestedTopK;
        if (limit < 1) {
            throw new BusinessException("topK 必须大于 0");
        }
        int maxTopK = aiRagProperties.getMaxTopK();
        if (maxTopK < 1) {
            throw new BusinessException("最大 topK 必须大于 0");
        }
        return Math.min(limit, maxTopK);
    }

    private void validateSubject(Integer subject) {
        if (subject != null && !Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
    }
}
