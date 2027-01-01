package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Vector storage boundary so business services do not depend on a specific vector store SDK.
 */
public interface RagVectorStore {

    default String providerName() {
        return "milvus";
    }

    void ensureReady();

    default RagHealthInfo checkHealth() {
        return new RagHealthInfo(true, "已就绪", null, null);
    }

    void deleteAll(Integer subject);

    void deleteByIds(Collection<String> ids);

    default void deleteByMetadata(String key, String value) {
        // Optional metadata-targeted deletion for vector stores that support payload filters.
    }

    /**
     * Removes stale records only after a complete rebuild has produced all
     * current documents. Implementations must keep existing data until this
     * call succeeds so a failed rebuild never leaves an empty subject.
     */
    default void deleteBySubjectExcept(Integer subject, Collection<String> keepIds) {
        // Storage implementations that do not support stale-record cleanup
        // remain safe because rebuilds still upsert stable document ids.
    }

    void upsert(List<VectorRecord> records);

    List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit);

    default List<RagSearchHit> search(
            List<Float> queryVector,
            Integer subject,
            String licenseType,
            String regionCode,
            int limit) {
        return search(queryVector, subject, limit);
    }

    default List<List<RagSearchHit>> searchBatch(
            List<List<Float>> queryVectors,
            Integer subject,
            String licenseType,
            String regionCode,
            int limit) {
        if (queryVectors == null || queryVectors.isEmpty()) {
            return List.of();
        }
        List<List<RagSearchHit>> results = new ArrayList<>(queryVectors.size());
        for (List<Float> queryVector : queryVectors) {
            results.add(search(queryVector, subject, licenseType, regionCode, limit));
        }
        return results;
    }
}
