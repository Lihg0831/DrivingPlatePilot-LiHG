package com.jiakao.ydt.rag.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Text and metadata derived from one source question.
 */
public record KnowledgeDocument(
        String id,
        Long questionId,
        Integer subject,
        Integer qType,
        String chapter,
        String content,
        Map<String, Object> metadata
) {

    public KnowledgeDocument {
        id = Objects.requireNonNull(id, "id");
        questionId = Objects.requireNonNull(questionId, "questionId");
        content = Objects.requireNonNull(content, "content");
        metadata = Map.copyOf(new LinkedHashMap<>(metadata == null ? Map.of() : metadata));
    }
}
