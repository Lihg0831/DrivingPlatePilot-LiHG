package com.jiakao.ydt.rag.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A source-backed result returned by either the question or document vector store.
 */
public record RagSearchHit(
        String id,
        Long questionId,
        Integer subject,
        Integer qType,
        String chapter,
        String content,
        Map<String, Object> metadata,
        float score,
        String sourceType,
        Long documentId,
        String title,
        String category,
        Integer chunkIndex
) {

    public RagSearchHit(
            String id,
            Long questionId,
            Integer subject,
            Integer qType,
            String chapter,
            String content,
            Map<String, Object> metadata,
            float score) {
        this(id, questionId, subject, qType, chapter, content, metadata, score,
                "QUESTION", null, null, null, null);
    }

    public RagSearchHit {
        id = Objects.requireNonNull(id, "id");
        sourceType = (sourceType == null || sourceType.isBlank()) ? "QUESTION" : sourceType.trim().toUpperCase();
        if (!"DOCUMENT".equals(sourceType)) {
            questionId = Objects.requireNonNull(questionId, "questionId");
        }
        content = Objects.requireNonNull(content, "content");
        metadata = Map.copyOf(new LinkedHashMap<>(metadata == null ? Map.of() : metadata));
    }

    public static RagSearchHit documentHit(
            String id,
            Long documentId,
            Integer subject,
            String title,
            String category,
            Integer chunkIndex,
            String heading,
            String content,
            Map<String, Object> metadata,
            float score) {
        return new RagSearchHit(
                id,
                null,
                subject,
                null,
                heading,
                content,
                metadata,
                score,
                "DOCUMENT",
                documentId,
                title,
                category,
                chunkIndex);
    }
}
