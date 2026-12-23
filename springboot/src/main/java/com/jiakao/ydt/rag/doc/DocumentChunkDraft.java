package com.jiakao.ydt.rag.doc;

import java.util.Objects;

/**
 * One deterministic text chunk ready for DB persistence and vectorization.
 */
public record DocumentChunkDraft(
        int chunkIndex,
        String heading,
        String content,
        int charCount,
        String contentHash
) {

    public DocumentChunkDraft {
        heading = heading == null ? "" : heading.trim();
        content = Objects.requireNonNull(content, "content");
        contentHash = Objects.requireNonNull(contentHash, "contentHash");
    }
}
