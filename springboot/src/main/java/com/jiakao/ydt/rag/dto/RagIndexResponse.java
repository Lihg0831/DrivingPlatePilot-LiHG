package com.jiakao.ydt.rag.dto;

/**
 * Statistics from one indexing run.
 */
public record RagIndexResponse(
        int sourceCount,
        int indexedCount,
        int failedCount,
        String collection,
        long durationMs,
        String firstFailure,
        int skippedCount,
        int deletedCount
) {

    public RagIndexResponse(
            int sourceCount,
            int indexedCount,
            int failedCount,
            String collection,
            long durationMs,
            String firstFailure) {
        this(sourceCount, indexedCount, failedCount, collection, durationMs, firstFailure, 0, 0);
    }

    public String firstFailureMessage() {
        return firstFailure;
    }
}
