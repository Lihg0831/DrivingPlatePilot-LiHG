package com.jiakao.ydt.rag.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Persistence boundary for per-question vector fingerprints and dirty flags.
 */
public interface QuestionIndexMapStore {

    Map<Long, Entry> findBySubject(Integer subject);

    void upsertAll(List<Entry> entries);

    void deleteByQuestionIds(Collection<Long> questionIds);

    void markDirty(Long questionId);

    Summary summarize();

    record Entry(
            Long questionId,
            Integer subject,
            String vectorId,
            String contentHash,
            boolean dirty
    ) {
    }

    record Summary(
            int subject1SourceCount,
            int subject4SourceCount,
            int subject1IndexedCount,
            int subject4IndexedCount,
            int pendingAddCount,
            int pendingUpdateCount,
            int pendingDeleteCount
    ) {
        public int pendingSyncCount() {
            return pendingAddCount + pendingUpdateCount + pendingDeleteCount;
        }
    }
}
