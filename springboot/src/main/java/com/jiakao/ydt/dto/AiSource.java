package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A knowledge-base source attached to an AI response (question or uploaded document chunk).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AiSource(
        String id,
        Long questionId,
        Integer subject,
        String chapter,
        float score,
        String sourceType,
        Long documentId,
        String title
) {

    /**
     * Backward-compatible 5-argument constructor for question sources and legacy tests.
     */
    public AiSource(String id, Long questionId, Integer subject, String chapter, float score) {
        this(id, questionId, subject, chapter, score, null, null, null);
    }

    public static AiSource forDocument(
            String id,
            Long documentId,
            Integer subject,
            String heading,
            String title,
            float score) {
        return new AiSource(id, null, subject, heading, score, "DOCUMENT", documentId, title);
    }
}
