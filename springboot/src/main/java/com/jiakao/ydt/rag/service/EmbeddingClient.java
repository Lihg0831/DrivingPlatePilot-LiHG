package com.jiakao.ydt.rag.service;

import java.util.List;

/**
 * Embedding provider boundary used by indexing and retrieval.
 */
public interface EmbeddingClient {

    List<List<Float>> embed(List<String> texts);

    List<Float> embedQuery(String query);
}
