package com.jiakao.ydt.rag.dto;

import com.jiakao.ydt.rag.model.RagSearchHit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Source-backed evidence item exposed by the retrieval endpoint.
 */
public record RagSearchItem(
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

    public RagSearchItem(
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

    public RagSearchItem {
        metadata = Map.copyOf(new LinkedHashMap<>(metadata == null ? Map.of() : metadata));
        sourceType = (sourceType == null || sourceType.isBlank()) ? "QUESTION" : sourceType.trim().toUpperCase();
    }

    public static RagSearchItem from(RagSearchHit hit) {
        return new RagSearchItem(
                hit.id(),
                hit.questionId(),
                hit.subject(),
                hit.qType(),
                hit.chapter(),
                hit.content(),
                hit.metadata(),
                hit.score(),
                hit.sourceType(),
                hit.documentId(),
                hit.title(),
                hit.category(),
                hit.chunkIndex());
    }
}
