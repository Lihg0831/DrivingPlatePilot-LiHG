package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAiRagIndexState;
import com.jiakao.ydt.mapper.SysAiRagIndexStateMapper;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

@Component
public class MybatisRagIndexStateStore implements RagIndexStateStore {

    private static final long STATE_ID = 1L;
    private static final int MAX_FAILURE_LENGTH = 512;

    private final SysAiRagIndexStateMapper mapper;

    public MybatisRagIndexStateStore(SysAiRagIndexStateMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public Optional<Snapshot> load() {
        try {
            SysAiRagIndexState value = mapper.selectById(STATE_ID);
            if (value == null) {
                return Optional.empty();
            }
            return Optional.of(new Snapshot(
                    value.getCollectionName(),
                    value.getStatus(),
                    Boolean.TRUE.equals(value.getRunning()),
                    value.getLastSubject(),
                    Boolean.TRUE.equals(value.getLastRebuild()),
                    number(value.getSourceCount()),
                    number(value.getIndexedCount()),
                    number(value.getFailedCount()),
                    value.getDurationMs() == null ? 0L : value.getDurationMs(),
                    value.getFirstFailure(),
                    value.getLastStartedAt(),
                    value.getLastCompletedAt(),
                    number(value.getProcessedCount()),
                    number(value.getSkippedCount()),
                    number(value.getDeletedCount()),
                    number(value.getPendingSyncCount())));
        } catch (RuntimeException e) {
            throw unavailable(e);
        }
    }

    @Override
    public void save(Snapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        SysAiRagIndexState value = new SysAiRagIndexState();
        value.setId(STATE_ID);
        value.setCollectionName(snapshot.collection());
        value.setStatus(snapshot.status());
        value.setRunning(snapshot.running());
        value.setLastSubject(snapshot.subject());
        value.setLastRebuild(snapshot.rebuild());
        value.setSourceCount(snapshot.sourceCount());
        value.setProcessedCount(snapshot.processedCount());
        value.setIndexedCount(snapshot.indexedCount());
        value.setSkippedCount(snapshot.skippedCount());
        value.setDeletedCount(snapshot.deletedCount());
        value.setPendingSyncCount(snapshot.pendingSyncCount());
        value.setFailedCount(snapshot.failedCount());
        value.setDurationMs(snapshot.durationMs());
        value.setFirstFailure(bounded(snapshot.firstFailure()));
        value.setLastStartedAt(snapshot.startedAt());
        value.setLastCompletedAt(snapshot.completedAt());
        try {
            if (mapper.updateById(value) == 0) {
                mapper.insert(value);
            }
        } catch (RuntimeException e) {
            throw unavailable(e);
        }
    }

    private int number(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    private String bounded(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        return normalized.length() <= MAX_FAILURE_LENGTH
                ? normalized
                : normalized.substring(0, MAX_FAILURE_LENGTH);
    }

    private BusinessException unavailable(RuntimeException cause) {
        BusinessException exception = new BusinessException(
                500, "RAG 状态表不可用，请先执行数据库迁移");
        exception.addSuppressed(cause);
        return exception;
    }
}
