package com.jiakao.ydt.rag.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Authenticated knowledge retrieval request.
 */
public record RagSearchRequest(
        @NotBlank(message = "检索内容不能为空") String query,
        Integer subject,
        Integer topK,
        String sourceScope,
        String category
) {
    /** Backward-compatible 3-argument constructor for existing callers and tests. */
    public RagSearchRequest(String query, Integer subject, Integer topK) {
        this(query, subject, topK, null, null);
    }
}
