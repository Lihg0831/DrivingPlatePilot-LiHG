package com.jiakao.ydt.rag.dto;

/**
 * Non-secret summary of the active Embedding model configuration.
 */
public record RagEmbeddingInfo(
        String source,
        String provider,
        String model,
        int vectorDimension,
        boolean configured
) {
}
