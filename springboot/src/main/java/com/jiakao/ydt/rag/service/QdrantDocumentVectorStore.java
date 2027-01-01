package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lightweight Qdrant REST adapter for the dedicated {@code ydt_driving_documents} collection.
 */
@Component
@ConditionalOnProperty(prefix = "rag.vector-store", name = "provider", havingValue = "qdrant", matchIfMissing = true)
public class QdrantDocumentVectorStore implements DocumentVectorStore {

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final QdrantHttpSupport httpSupport;
    private volatile boolean collectionReady = false;

    @Autowired
    public QdrantDocumentVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QdrantProperties qdrantProperties) {
        this(aiRagProperties, ragProperties, new QdrantHttpSupport(qdrantProperties));
    }

    QdrantDocumentVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QdrantHttpSupport httpSupport) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.httpSupport = Objects.requireNonNull(httpSupport, "httpSupport");
    }

    @Override
    public String providerName() {
        return "qdrant";
    }

    @Override
    public void ensureReady() {
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用");
        }
        ensureCollectionInitialized();
    }

    @Override
    public void upsert(List<DocumentVectorRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        ensureReady();
        List<Map<String, Object>> points = new ArrayList<>(records.size());
        for (DocumentVectorRecord r : records) {
            if (r.vector().size() != aiRagProperties.getVectorDimension()) {
                throw new BusinessException("Embedding 向量维度不匹配");
            }
            if (r.content().length() > ragProperties.getContentMaxLength()) {
                throw new BusinessException("文档切片超过 content 长度限制");
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("raw_id", r.vectorId());
            payload.put("doc_id", r.docId());
            payload.put("chunk_index", r.chunkIndex());
            payload.put("category", r.category());
            payload.put("subject", r.subject());
            payload.put("title", r.title());
            payload.put("heading", r.heading());
            payload.put("content", r.content());
            payload.put("metadata", r.metadata());
            payload.put("license_types", extractLicenseTypes(r.metadata()));
            payload.put("region_code", extractRegionCode(r.metadata()));

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("id", QdrantHttpSupport.toPointId(r.vectorId()));
            point.put("vector", r.vector());
            point.put("payload", payload);
            points.add(point);
        }
        httpSupport.upsertPoints(ragProperties.getDocCollection(), points);
    }

    @Override
    public void deleteByDocId(Long docId) {
        if (docId == null) {
            return;
        }
        ensureReady();
        Map<String, Object> filter = Map.of("must", List.of(matchValue("doc_id", docId)));
        httpSupport.deleteByFilter(ragProperties.getDocCollection(), filter);
    }

    @Override
    public void deleteByMetadata(String key, String value) {
        if (key == null || key.isBlank() || value == null || value.isBlank()) {
            return;
        }
        ensureReady();
        Object typedValue = coerceMetadataValue(key.trim(), value.trim());
        Map<String, Object> filter = Map.of("must", List.of(matchValue(key.trim(), typedValue)));
        httpSupport.deleteByFilter(ragProperties.getDocCollection(), filter);
    }

    @Override
    public List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit) {
        return search(queryVector, subject, category, null, null, limit);
    }

    @Override
    public List<RagSearchHit> search(
            List<Float> queryVector,
            Integer subject,
            String category,
            String licenseType,
            String regionCode,
            int limit) {
        validateQueryVector(queryVector);
        ensureReady();
        Map<String, Object> filter = buildFilter(subject, category, licenseType, regionCode);
        List<QdrantHttpSupport.ScoredPoint> points = httpSupport.search(
                ragProperties.getDocCollection(), queryVector, filter, limit);
        return mapHits(points);
    }

    @Override
    public List<List<RagSearchHit>> searchBatch(
            List<List<Float>> queryVectors,
            Integer subject,
            String category,
            String licenseType,
            String regionCode,
            int limit) {
        if (queryVectors == null || queryVectors.isEmpty()) {
            return List.of();
        }
        for (List<Float> qv : queryVectors) {
            validateQueryVector(qv);
        }
        ensureReady();
        Map<String, Object> filter = buildFilter(subject, category, licenseType, regionCode);
        List<Map<String, Object>> searches = new ArrayList<>(queryVectors.size());
        for (List<Float> qv : queryVectors) {
            searches.add(httpSupport.buildSearchEntry(qv, filter, limit));
        }
        List<List<QdrantHttpSupport.ScoredPoint>> rawBatch =
                httpSupport.searchBatch(ragProperties.getDocCollection(), searches);
        List<List<RagSearchHit>> results = new ArrayList<>(rawBatch.size());
        for (List<QdrantHttpSupport.ScoredPoint> rawHits : rawBatch) {
            results.add(mapHits(rawHits));
        }
        return results;
    }

    private void ensureCollectionInitialized() {
        if (collectionReady) {
            return;
        }
        synchronized (this) {
            if (collectionReady) {
                return;
            }
            httpSupport.ensureCollection(
                    ragProperties.getDocCollection(),
                    aiRagProperties.getVectorDimension(),
                    QdrantHttpSupport.STANDARD_PAYLOAD_INDEXES);
            collectionReady = true;
        }
    }

    private Map<String, Object> buildFilter(
            Integer subject,
            String category,
            String licenseType,
            String regionCode) {
        List<Map<String, Object>> must = new ArrayList<>();
        if (subject != null) {
            if (subject < 0 || subject > 4) {
                throw new BusinessException("subject 取值不合法");
            }
            if (subject == 0) {
                must.add(matchValue("subject", 0));
            } else {
                must.add(Map.of("key", "subject", "match", Map.of("any", List.of(0, subject))));
            }
        }
        if (category != null && !category.isBlank()) {
            String upper = category.trim().toUpperCase();
            if (!MilvusDocumentVectorStore.ALLOWED_CATEGORIES.contains(upper)) {
                throw new BusinessException("不支持的文档分类: " + category);
            }
            must.add(matchValue("category", upper));
        }
        String normLicense = normalizeLicenseFilter(licenseType);
        if (normLicense != null) {
            must.add(matchAny("license_types", List.of(normLicense, "ALL")));
        }
        String normRegion = normalizeRegionFilter(regionCode);
        if (normRegion != null) {
            must.add(matchAny("region_code", List.of(normRegion, "ALL")));
        }
        return must.isEmpty() ? null : Map.of("must", must);
    }

    private List<RagSearchHit> mapHits(List<QdrantHttpSupport.ScoredPoint> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        List<RagSearchHit> hits = new ArrayList<>(points.size());
        for (QdrantHttpSupport.ScoredPoint pt : points) {
            Map<String, Object> payload = pt.payload();
            String rawId = stringValue(payload.get("raw_id"));
            String id = (rawId != null && !rawId.isBlank()) ? rawId : pt.id();
            Long docId = numberAsLong(payload.get("doc_id"));
            Integer subj = numberAsInteger(payload.get("subject"));
            String title = stringOrEmpty(payload.get("title"));
            String cat = stringOrEmpty(payload.get("category"));
            Integer chunkIdx = numberAsInteger(payload.get("chunk_index"));
            String heading = stringOrEmpty(payload.get("heading"));
            String content = stringOrEmpty(payload.get("content"));
            Map<String, Object> meta = asMetadataMap(payload.get("metadata"));
            hits.add(RagSearchHit.documentHit(
                    id, docId, subj, title, cat, chunkIdx, heading, content, meta, pt.score()));
        }
        return hits;
    }

    private void validateQueryVector(List<Float> queryVector) {
        if (queryVector == null || queryVector.size() != aiRagProperties.getVectorDimension()) {
            throw new BusinessException("查询向量维度不匹配");
        }
    }

    private static String normalizeLicenseFilter(String raw) {
        String normalized = QuestionQueryService.normalizeLicenseTypeFilter(raw);
        return "ALL".equals(normalized) ? null : normalized;
    }

    private static String normalizeRegionFilter(String raw) {
        String normalized = QuestionQueryService.normalizeRegionCodeFilter(raw);
        return "ALL".equals(normalized) ? null : normalized;
    }

    private static List<String> extractLicenseTypes(Map<String, Object> metadata) {
        if (metadata != null) {
            Object raw = metadata.get("licenseTypes");
            if (raw instanceof Collection<?> col && !col.isEmpty()) {
                List<String> out = new ArrayList<>(col.size());
                for (Object item : col) {
                    if (item != null && !String.valueOf(item).isBlank()) {
                        out.add(String.valueOf(item).trim().toUpperCase());
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }
        return List.of("ALL");
    }

    private static String extractRegionCode(Map<String, Object> metadata) {
        if (metadata != null) {
            Object raw = metadata.get("regionCode");
            if (raw != null && !String.valueOf(raw).isBlank()) {
                return String.valueOf(raw).trim().toUpperCase();
            }
        }
        return "ALL";
    }

    private static Map<String, Object> matchValue(String key, Object value) {
        return Map.of("key", key, "match", Map.of("value", value));
    }

    private static Map<String, Object> matchAny(String key, List<String> values) {
        return Map.of("key", key, "match", Map.of("any", values));
    }

    private static Object coerceMetadataValue(String key, String value) {
        if ("subject".equals(key) || "doc_id".equals(key) || "chunk_index".equals(key)) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return value;
            }
        }
        return value;
    }

    private static Long numberAsLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return value == null ? null : Long.valueOf(value.toString());
    }

    private static Integer numberAsInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return value == null ? null : Integer.valueOf(value.toString());
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static String stringOrEmpty(Object value) {
        return value == null ? "" : value.toString();
    }

    private static Map<String, Object> asMetadataMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        return Map.of();
    }
}
