package com.jiakao.ydt.rag.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Vectorized document chunk ready to write into the dedicated document collection.
 */
public record DocumentVectorRecord(
        String vectorId,
        Long docId,
        int chunkIndex,
        String category,
        int subject,
        String title,
        String heading,
        String content,
        Map<String, Object> metadata,
        List<Float> vector
) {

    public DocumentVectorRecord {
        vectorId = Objects.requireNonNull(vectorId, "vectorId");
        docId = Objects.requireNonNull(docId, "docId");
        category = category == null || category.isBlank() ? "GENERAL" : category.trim();
        title = title == null ? "" : title.trim();
        heading = heading == null ? "" : heading.trim();
        content = Objects.requireNonNull(content, "content");
        metadata = Map.copyOf(new LinkedHashMap<>(metadata == null ? Map.of() : metadata));
        vector = List.copyOf(Objects.requireNonNull(vector, "vector"));
    }
}
