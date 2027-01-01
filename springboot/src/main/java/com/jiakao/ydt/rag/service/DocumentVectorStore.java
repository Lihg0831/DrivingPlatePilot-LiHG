package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;

import java.util.ArrayList;
import java.util.List;

/**
 * Storage boundary for general uploaded document chunks (isolated from question vectors).
 */
public interface DocumentVectorStore {

    default String providerName() {
        return "milvus";
    }

    void ensureReady();

    void upsert(List<DocumentVectorRecord> records);

    void deleteByDocId(Long docId);

    default void deleteByMetadata(String key, String value) {
        // Optional metadata-targeted deletion for vector stores that support payload filters.
    }

    List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit);

    default List<RagSearchHit> search(
            List<Float> queryVector,
            Integer subject,
            String category,
            String licenseType,
            String regionCode,
            int limit) {
        return search(queryVector, subject, category, limit);
    }

    default List<List<RagSearchHit>> searchBatch(
            List<List<Float>> queryVectors,
            Integer subject,
            String category,
            String licenseType,
            String regionCode,
            int limit) {
        if (queryVectors == null || queryVectors.isEmpty()) {
            return List.of();
        }
        List<List<RagSearchHit>> results = new ArrayList<>(queryVectors.size());
        for (List<Float> queryVector : queryVectors) {
            results.add(search(queryVector, subject, category, licenseType, regionCode, limit));
        }
        return results;
    }
}
