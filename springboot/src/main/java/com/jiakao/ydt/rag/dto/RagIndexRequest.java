package com.jiakao.ydt.rag.dto;

/**
 * Administrator request for rebuilding or incrementally indexing questions.
 */
public record RagIndexRequest(Integer subject, boolean rebuild) {
}
