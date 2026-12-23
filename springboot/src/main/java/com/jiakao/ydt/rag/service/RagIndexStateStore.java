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
            Instant completedAt,
            int processedCount,
            int skippedCount,
            int deletedCount,
            int pendingSyncCount
    ) {
        public Snapshot(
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
                Instant completedAt) {
            this(collection, status, running, subject, rebuild,
                    sourceCount, indexedCount, failedCount, durationMs,
                    firstFailure, startedAt, completedAt,
                    indexedCount, 0, 0, 0);
        }
    }
}
