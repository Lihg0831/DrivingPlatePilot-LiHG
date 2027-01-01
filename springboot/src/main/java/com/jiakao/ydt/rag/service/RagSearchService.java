package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.service.QuestionQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Validates retrieval requests and merges vector-store evidence across both
 * question and uploaded document collections.
 */
@Service
public class RagSearchService {

    private static final Logger log = LoggerFactory.getLogger(RagSearchService.class);

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final EmbeddingClient embeddingClient;
    private final RagVectorStore vectorStore;
    private final DocumentVectorStore documentVectorStore;

    @Autowired
    public RagSearchService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore,
            ObjectProvider<DocumentVectorStore> documentVectorStoreProvider) {
        this(aiRagProperties, ragProperties, embeddingClient, vectorStore,
                documentVectorStoreProvider != null ? documentVectorStoreProvider.getIfAvailable() : null);
    }

    public RagSearchService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore) {
        this(aiRagProperties, ragProperties, embeddingClient, vectorStore, (DocumentVectorStore) null);
    }

    public RagSearchService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore,
            DocumentVectorStore documentVectorStore) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.vectorStore = Objects.requireNonNull(vectorStore, "vectorStore");
        this.documentVectorStore = documentVectorStore;
    }

    public RagSearchResponse search(RagSearchRequest request) {
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用");
        }
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw new BusinessException("检索内容不能为空");
        }
        String scope = normalizeScope(request.sourceScope());
        String category = normalizeCategory(request.category());
        String licenseType = normalizeLicenseType(request.licenseType());
        String regionCode = normalizeRegionCode(request.regionCode());
        validateSubject(request.subject(), scope);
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

        List<RagSearchHit> combined = new ArrayList<>();
        boolean queryQuestions = !"DOCUMENT".equals(scope) && category == null;
        boolean queryDocuments = documentVectorStore != null && !"QUESTION".equals(scope);

        RuntimeException questionError = null;
        if (queryQuestions) {
            try {
                List<RagSearchHit> qHits = (licenseType == null && regionCode == null)
                        ? vectorStore.search(queryVector, request.subject(), limit)
                        : vectorStore.search(queryVector, request.subject(), licenseType, regionCode, limit);
                if (qHits != null) {
                    combined.addAll(qHits);
                }
            } catch (RuntimeException ex) {
                questionError = ex;
                if (!queryDocuments) {
                    throw ex;
                }
                log.warn("rag_question_search_failed errorType={}", ex.getClass().getSimpleName());
            }
        }

        if (queryDocuments) {
            try {
                List<RagSearchHit> dHits = (licenseType == null && regionCode == null)
                        ? documentVectorStore.search(queryVector, request.subject(), category, limit)
                        : documentVectorStore.search(queryVector, request.subject(), category, licenseType, regionCode, limit);
                if (dHits != null) {
                    combined.addAll(dHits);
                }
            } catch (RuntimeException ex) {
                if (!queryQuestions || questionError != null) {
                    throw ex;
                }
                // Document collection may not be initialized yet while question collection already serves hits.
                log.warn("rag_document_search_failed errorType={}", ex.getClass().getSimpleName());
            }
        }

        List<RagSearchItem> items = combined.stream()
                .filter(Objects::nonNull)
                .filter(hit -> matchesSubject(hit, request.subject()))
                .filter(hit -> matchesLicenseType(hit, licenseType))
                .filter(hit -> matchesRegionCode(hit, regionCode))
                .filter(hit -> hit.score() >= ragProperties.getMinScore())
                .sorted(Comparator.comparingDouble(RagSearchHit::score).reversed())
                .limit(limit)
                .map(RagSearchItem::from)
                .toList();
        return new RagSearchResponse(query, request.subject(), limit, items);
    }

    private boolean matchesSubject(RagSearchHit hit, Integer requestedSubject) {
        if (requestedSubject == null) {
            return true;
        }
        if ("DOCUMENT".equals(hit.sourceType())) {
            return hit.subject() == null || Integer.valueOf(0).equals(hit.subject())
                    || Objects.equals(requestedSubject, hit.subject());
        }
        return Objects.equals(requestedSubject, hit.subject());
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

    private void validateSubject(Integer subject, String scope) {
        if (subject == null) {
            return;
        }
        if ("DOCUMENT".equals(scope)) {
            if (subject < 0 || subject > 4) {
                throw new BusinessException("文档 subject 必须为 0-4");
            }
            return;
        }
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
    }

    private boolean matchesLicenseType(RagSearchHit hit, String requestedLicenseType) {
        if (requestedLicenseType == null) {
            return true;
        }
        Object raw = hit.metadata() == null ? null : hit.metadata().get("licenseTypes");
        if (raw == null) {
            return true;
        }
        if (raw instanceof java.util.Collection<?> col) {
            for (Object item : col) {
                if (item != null) {
                    String s = String.valueOf(item).trim().toUpperCase();
                    if ("ALL".equals(s) || requestedLicenseType.equals(s)) {
                        return true;
                    }
                }
            }
            return false;
        }
        String text = String.valueOf(raw).trim().toUpperCase();
        return "ALL".equals(text) || requestedLicenseType.equals(text);
    }

    private boolean matchesRegionCode(RagSearchHit hit, String requestedRegionCode) {
        if (requestedRegionCode == null) {
            return true;
        }
        Object raw = hit.metadata() == null ? null : hit.metadata().get("regionCode");
        if (raw == null) {
            return true;
        }
        String text = String.valueOf(raw).trim().toUpperCase();
        return text.isEmpty() || "ALL".equals(text) || requestedRegionCode.equals(text);
    }

    private static String normalizeLicenseType(String raw) {
        String normalized = QuestionQueryService.normalizeLicenseTypeFilter(raw);
        return "ALL".equals(normalized) ? null : normalized;
    }

    private static String normalizeRegionCode(String raw) {
        String normalized = QuestionQueryService.normalizeRegionCodeFilter(raw);
        return "ALL".equals(normalized) ? null : normalized;
    }

    private static String normalizeScope(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.trim().toUpperCase();
        if (!"ALL".equals(upper) && !"QUESTION".equals(upper) && !"DOCUMENT".equals(upper)) {
            throw new BusinessException("sourceScope 仅支持 ALL、QUESTION 或 DOCUMENT");
        }
        return upper;
    }

    private static String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase();
        if (!MilvusDocumentVectorStore.ALLOWED_CATEGORIES.contains(upper)) {
            throw new BusinessException("不支持的文档分类：" + raw);
        }
        return upper;
    }
}
