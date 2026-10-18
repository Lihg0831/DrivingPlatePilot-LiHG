package com.jiakao.ydt.rag;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAiRagIndexState;
import com.jiakao.ydt.mapper.SysAiRagIndexStateMapper;
import com.jiakao.ydt.rag.service.MybatisRagIndexStateStore;
import com.jiakao.ydt.rag.service.RagIndexStateStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagIndexStateStoreTest {

    @Test
    void loadsTheSingletonSnapshot() {
        SysAiRagIndexStateMapper mapper = mock(SysAiRagIndexStateMapper.class);
        SysAiRagIndexState entity = new SysAiRagIndexState();
        entity.setId(1L);
        entity.setCollectionName("driving");
        entity.setStatus("SUCCEEDED");
        entity.setRunning(false);
        entity.setLastSubject(4);
        entity.setLastRebuild(true);
        entity.setSourceCount(20);
        entity.setIndexedCount(20);
        entity.setFailedCount(0);
        entity.setDurationMs(900L);
        entity.setLastCompletedAt(Instant.parse("2026-07-29T01:00:00Z"));
        when(mapper.selectById(1L)).thenReturn(entity);

        RagIndexStateStore.Snapshot snapshot = new MybatisRagIndexStateStore(mapper)
                .load()
                .orElseThrow();

        assertThat(snapshot.collection()).isEqualTo("driving");
        assertThat(snapshot.status()).isEqualTo("SUCCEEDED");
        assertThat(snapshot.subject()).isEqualTo(4);
        assertThat(snapshot.indexedCount()).isEqualTo(20);
    }

    @Test
    void updatesTheExistingSingletonWithoutInsertingAnotherRow() {
        SysAiRagIndexStateMapper mapper = mock(SysAiRagIndexStateMapper.class);
        when(mapper.updateById(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        MybatisRagIndexStateStore store = new MybatisRagIndexStateStore(mapper);

        store.save(snapshot("RUNNING", true));

        ArgumentCaptor<SysAiRagIndexState> captor = ArgumentCaptor.forClass(SysAiRagIndexState.class);
        verify(mapper).updateById(captor.capture());
        verify(mapper, never()).insert(org.mockito.ArgumentMatchers.any());
        assertThat(captor.getValue().getId()).isEqualTo(1L);
        assertThat(captor.getValue().getStatus()).isEqualTo("RUNNING");
        assertThat(captor.getValue().getRunning()).isTrue();
    }

    @Test
    void reportsTheRequiredMigrationWhenTheStateTableIsUnavailable() {
        SysAiRagIndexStateMapper mapper = mock(SysAiRagIndexStateMapper.class);
        when(mapper.selectById(1L)).thenThrow(new RuntimeException("table missing"));

        assertThatThrownBy(() -> new MybatisRagIndexStateStore(mapper).load())
                .isInstanceOf(BusinessException.class)
                .hasMessage("RAG 状态表不可用，请先执行数据库迁移");
    }

    @Test
    void nullableSnapshotFieldsAlwaysOverwriteStaleDatabaseValues() throws Exception {
        assertAlwaysUpdate("lastSubject");
        assertAlwaysUpdate("firstFailure");
        assertAlwaysUpdate("lastStartedAt");
        assertAlwaysUpdate("lastCompletedAt");
    }

    private void assertAlwaysUpdate(String fieldName) throws Exception {
        TableField tableField = SysAiRagIndexState.class
                .getDeclaredField(fieldName)
                .getAnnotation(TableField.class);

        assertThat(tableField)
                .as("%s must write null values when replacing the singleton snapshot", fieldName)
                .isNotNull();
        assertThat(tableField.updateStrategy()).isEqualTo(FieldStrategy.ALWAYS);
    }

    private RagIndexStateStore.Snapshot snapshot(String status, boolean running) {
        return new RagIndexStateStore.Snapshot(
                "driving", status, running, 1, false,
                0, 0, 0, 0L, null, Instant.now(), null);
    }
}
