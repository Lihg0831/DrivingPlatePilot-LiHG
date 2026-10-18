package com.jiakao.ydt.rag.dto;

import java.util.List;

/**
 * Retrieval results and the effective query scope.
 */
public record RagSearchResponse(
        String query,
        Integer subject,
        int topK,
        List<RagSearchItem> items
) {

    public RagSearchResponse {
        items = List.copyOf(items == null ? List.of() : items);
    }
}
