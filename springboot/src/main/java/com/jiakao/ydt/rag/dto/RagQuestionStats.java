package com.jiakao.ydt.rag.dto;

/**
 * Per-subject question coverage and pending synchronization counts.
 */
public record RagQuestionStats(
        int subject1SourceCount,
        int subject4SourceCount,
        int subject1IndexedCount,
        int subject4IndexedCount,
        int pendingAddCount,
        int pendingUpdateCount,
        int pendingDeleteCount,
        int pendingSyncCount
) {
}
