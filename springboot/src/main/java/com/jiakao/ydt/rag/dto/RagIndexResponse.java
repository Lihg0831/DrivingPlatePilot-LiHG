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
        String firstFailure
) {

    public String firstFailureMessage() {
        return firstFailure;
    }
}
