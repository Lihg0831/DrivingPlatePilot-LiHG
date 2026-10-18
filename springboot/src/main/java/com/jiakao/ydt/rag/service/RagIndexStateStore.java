package com.jiakao.ydt.rag.service;

import java.time.Instant;
import java.util.Optional;

/** Persists the latest RAG index run without coupling the service to MyBatis. */
public interface RagIndexStateStore {

    Optional<Snapshot> load();

    void save(Snapshot snapshot);

    record Snapshot(
            String collection,
            String status,
            boolean running,
            Integer subject,
            boolean rebuild,
            int sourceCount,
            int indexedCount,
            int failedCount,
            long durationMs,
            String firstFailure,
            Instant startedAt,
            Instant completedAt
    ) {
    }
}
