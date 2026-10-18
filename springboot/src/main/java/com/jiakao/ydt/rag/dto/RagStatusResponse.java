package com.jiakao.ydt.rag.dto;

import java.time.Instant;

/**
 * Operational snapshot of the in-process question knowledge index.
 * It intentionally contains no connection or credential fields.
 */
public record RagStatusResponse(
        boolean enabled,
        String collection,
        String status,
        boolean running,
        Integer lastSubject,
        boolean lastRebuild,
        int sourceCount,
        int indexedCount,
        int failedCount,
        long durationMs,
        String firstFailure,
        Instant lastStartedAt,
        Instant lastCompletedAt
) {
}
