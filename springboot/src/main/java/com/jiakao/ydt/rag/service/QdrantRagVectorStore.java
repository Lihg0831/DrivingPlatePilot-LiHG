package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.service.QuestionQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * Lightweight Qdrant REST adapter for the driving test question collection.
 */
@Component
@ConditionalOnProperty(prefix = "rag.vector-store", name = "provider", havingValue = "qdrant", matchIfMissing = true)
public class QdrantRagVectorStore implements RagVectorStore {

    private static final Logger log = LoggerFactory.getLogger(QdrantRagVectorStore.class);

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final QdrantHttpSupport httpSupport;
    private volatile boolean collectionReady = false;

    @Autowired
    public QdrantRagVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QdrantProperties qdrantProperties) {
        this(aiRagProperties, ragProperties, new QdrantHttpSupport(qdrantProperties));
    }

    QdrantRagVectorStore(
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
    public RagHealthInfo checkHealth() {
        if (!aiRagProperties.isEnabled()) {
            return new RagHealthInfo(false, "RAG 未启用", null, null);
        }
        try {
            if (!httpSupport.isServerReachable()) {
                return new RagHealthInfo(false, "Qdrant 健康检查未通过", null, null);
            }
            Long pointsCount = httpSupport.getCollectionPointsCount(ragProperties.getCollection());
            return new RagHealthInfo(true, "Qdrant 连接正常", pointsCount, null);
        } catch (RuntimeException ex) {
            log.warn("qdrant_health_check_failed errorType={}", ex.getClass().getSimpleName());
            return new RagHealthInfo(false, "Qdrant 暂不可达，请检查向量库服务是否已启动", null, null);
        }
    }

    @Override
    public void deleteAll(Integer subject) {
        ensureReady();
        Map<String, Object> filter;
        if (subject == null) {
            filter = Map.of("must", List.of(rangeGte("question_id", 0)));
        } else {
            validateSubject(subject);
            filter = Map.of("must", List.of(matchValue("subject", subject)));
        }
        httpSupport.deleteByFilter(ragProperties.getCollection(), filter);
    }

    @Override
    public void deleteByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        ensureReady();
        List<String> pointIds = ids.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(QdrantHttpSupport::toPointId)
                .distinct()
                .toList();
        httpSupport.deleteByPointIds(ragProperties.getCollection(), pointIds);
    }

    @Override
    public void deleteByMetadata(String key, String value) {
        if (key == null || key.isBlank() || value == null || value.isBlank()) {
            return;
        }
        ensureReady();
        Object typedValue = coerceMetadataValue(key.trim(), value.trim());
        Map<String, Object> filter = Map.of("must", List.of(matchValue(key.trim(), typedValue)));
        httpSupport.deleteByFilter(ragProperties.getCollection(), filter);
    }

    @Override
    public void deleteBySubjectExcept(Integer subject, Collection<String> keepIds) {
        ensureReady();
        List<String> keepPointIds = keepIds == null ? List.of() : keepIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(QdrantHttpSupport::toPointId)
                .distinct()
                .toList();
        if (keepPointIds.isEmpty()) {
            deleteAll(subject);
            return;
        }
        Map<String, Object> filter = new LinkedHashMap<>();
        if (subject == null) {
            filter.put("must", List.of(rangeGte("question_id", 0)));
        } else {
            validateSubject(subject);
            filter.put("must", List.of(matchValue("subject", subject)));
        }
        filter.put("must_not", List.of(Map.of("has_id", keepPointIds)));
        httpSupport.deleteByFilter(ragProperties.getCollection(), filter);
    }

    @Override
    public void upsert(List<VectorRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        ensureReady();
        List<Map<String, Object>> points = new ArrayList<>(records.size());
        for (VectorRecord record : records) {
            KnowledgeDocument document = record.document();
            if (record.vector().size() != aiRagProperties.getVectorDimension()) {
                throw new BusinessException("Embedding 向量维度不匹配");
            }
            if (document.content().length() > ragProperties.getContentMaxLength()) {
                throw new BusinessException("知识片段超过 content 长度限制");
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("raw_id", document.id());
            payload.put("question_id", document.questionId());
            payload.put("subject", document.subject());
            payload.put("q_type", document.qType());
            payload.put("chapter", document.chapter() == null ? "" : document.chapter());
            payload.put("content", document.content());
            payload.put("metadata", document.metadata());
            payload.put("license_types", extractLicenseTypes(document.metadata()));
            payload.put("region_code", extractRegionCode(document.metadata()));

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("id", QdrantHttpSupport.toPointId(document.id()));
            point.put("vector", record.vector());
            point.put("payload", payload);
            points.add(point);
        }
        httpSupport.upsertPoints(ragProperties.getCollection(), points);
    }

    @Override
    public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
        return search(queryVector, subject, null, null, limit);
    }

    @Override
    public List<RagSearchHit> search(
            List<Float> queryVector,
            Integer subject,
            String licenseType,
            String regionCode,
            int limit) {
        validateQueryVector(queryVector);
        ensureReady();
        Map<String, Object> filter = buildFilter(subject, licenseType, regionCode);
        List<QdrantHttpSupport.ScoredPoint> points = httpSupport.search(
                ragProperties.getCollection(), queryVector, filter, limit);
        return mapHits(points);
    }

    @Override
    public List<List<RagSearchHit>> searchBatch(
            List<List<Float>> queryVectors,
            Integer subject,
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
        Map<String, Object> filter = buildFilter(subject, licenseType, regionCode);
        List<Map<String, Object>> searches = new ArrayList<>(queryVectors.size());
        for (List<Float> qv : queryVectors) {
            searches.add(httpSupport.buildSearchEntry(qv, filter, limit));
        }
        List<List<QdrantHttpSupport.ScoredPoint>> rawBatch =
                httpSupport.searchBatch(ragProperties.getCollection(), searches);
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
                    ragProperties.getCollection(),
                    aiRagProperties.getVectorDimension(),
                    QdrantHttpSupport.STANDARD_PAYLOAD_INDEXES);
            collectionReady = true;
        }
    }

    private Map<String, Object> buildFilter(Integer subject, String licenseType, String regionCode) {
        List<Map<String, Object>> must = new ArrayList<>();
        if (subject != null) {
            validateSubject(subject);
            must.add(matchValue("subject", subject));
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
            Long questionId = numberAsLong(payload.get("question_id"));
            Integer subj = numberAsInteger(payload.get("subject"));
            Integer qType = numberAsInteger(payload.get("q_type"));
            String chapter = stringValue(payload.get("chapter"));
            String content = stringValue(payload.get("content"));
            if (content == null) {
                content = "";
            }
            Map<String, Object> meta = asMetadataMap(payload.get("metadata"));
            hits.add(new RagSearchHit(
                    id,
                    questionId,
                    subj,
                    qType,
                    chapter,
                    content,
                    meta,
                    pt.score()));
        }
        return hits;
    }

    private void validateQueryVector(List<Float> queryVector) {
        if (queryVector == null || queryVector.size() != aiRagProperties.getVectorDimension()) {
            throw new BusinessException("查询向量维度不匹配");
        }
    }

    private static void validateSubject(Integer subject) {
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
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
        return List.of("C1", "C2");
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

    private static Map<String, Object> rangeGte(String key, long gte) {
        return Map.of("key", key, "range", Map.of("gte", gte));
    }

    private static Object coerceMetadataValue(String key, String value) {
        if ("subject".equals(key) || "question_id".equals(key) || "doc_id".equals(key) || "q_type".equals(key)) {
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

    private static Map<String, Object> asMetadataMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        return Map.of();
    }
}
