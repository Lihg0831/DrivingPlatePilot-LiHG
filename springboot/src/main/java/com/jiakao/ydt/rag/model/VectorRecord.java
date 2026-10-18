package com.jiakao.ydt.rag.model;

import java.util.List;
import java.util.Objects;

/**
 * A knowledge document together with its embedding.
 */
public record VectorRecord(KnowledgeDocument document, List<Float> vector) {

    public VectorRecord {
        document = Objects.requireNonNull(document, "document");
        vector = List.copyOf(Objects.requireNonNull(vector, "vector"));
    }
}
