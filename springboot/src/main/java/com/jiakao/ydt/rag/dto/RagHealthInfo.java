package com.jiakao.ydt.rag.dto;

/**
 * Non-secret live connectivity snapshot of the Milvus vector store.
 */
public record RagHealthInfo(
        boolean connected,
        String message,
        Long questionVectorCount,
        Long documentVectorCount
) {
}
