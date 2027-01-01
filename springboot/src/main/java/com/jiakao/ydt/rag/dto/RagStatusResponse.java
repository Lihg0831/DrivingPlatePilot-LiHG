package com.jiakao.ydt.rag.dto;

import java.time.Instant;

/**
 * Operational snapshot of the in-process knowledge base index.
 * It intentionally contains no connection or credential fields.
 */
public record RagStatusResponse(
        boolean enabled,
        String collection,
        String status,
        boolean running,
        Integer lastSubject,
        boolean lastRebuild,
        int sourceCount,
        int indexedCount,
        int failedCount,
        long durationMs,
        String firstFailure,
        Instant lastStartedAt,
        Instant lastCompletedAt,
        int processedCount,
        int skippedCount,
        int deletedCount,
        boolean milvusConnected,
        String milvusMessage,
        RagQuestionStats questionStats,
        RagDocumentStats documentStats,
        RagEmbeddingInfo embeddingInfo,
        String docCollection,
        String vectorStoreProvider
) {

    /**
     * Backward-compatible 22-argument constructor for existing tests and callers.
     */
    public RagStatusResponse(
            boolean enabled,
            String collection,
            String status,
            boolean running,
            Integer lastSubject,
            boolean lastRebuild,
            int sourceCount,
            int indexedCount,
            int failedCount,
            long durationMs,
            String firstFailure,
            Instant lastStartedAt,
            Instant lastCompletedAt,
            int processedCount,
            int skippedCount,
            int deletedCount,
            boolean milvusConnected,
            String milvusMessage,
            RagQuestionStats questionStats,
            RagDocumentStats documentStats,
            RagEmbeddingInfo embeddingInfo,
            String docCollection) {
        this(enabled, collection, status, running, lastSubject, lastRebuild,
                sourceCount, indexedCount, failedCount, durationMs, firstFailure,
                lastStartedAt, lastCompletedAt, processedCount, skippedCount, deletedCount,
                milvusConnected, milvusMessage, questionStats, documentStats,
                embeddingInfo, docCollection, "milvus");
    }

    /**
     * Backward-compatible 13-argument constructor for existing tests and callers.
     */
    public RagStatusResponse(
            boolean enabled,
            String collection,
            String status,
            boolean running,
            Integer lastSubject,
            boolean lastRebuild,
            int sourceCount,
            int indexedCount,
            int failedCount,
            long durationMs,
            String firstFailure,
            Instant lastStartedAt,
            Instant lastCompletedAt) {
        this(enabled, collection, status, running, lastSubject, lastRebuild,
                sourceCount, indexedCount, failedCount, durationMs, firstFailure,
                lastStartedAt, lastCompletedAt,
                indexedCount, 0, 0,
                enabled, enabled ? "已就绪" : "RAG 未启用",
                null, null, null, null, "milvus");
    }
}
