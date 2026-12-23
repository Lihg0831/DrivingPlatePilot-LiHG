package com.jiakao.ydt.rag.dto;

/**
 * Aggregate counts for uploaded general knowledge documents and chunks.
 */
public record RagDocumentStats(
        int totalDocs,
        int enabledDocs,
        int indexedDocs,
        int totalChunks,
        int indexedChunks
) {
    public static RagDocumentStats empty() {
        return new RagDocumentStats(0, 0, 0, 0, 0);
    }
}
