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
        float score
) {

    public RagSearchItem {
        metadata = Map.copyOf(new LinkedHashMap<>(metadata == null ? Map.of() : metadata));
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
                hit.score());
    }
}
