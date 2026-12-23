package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;

import java.util.Collection;
import java.util.List;

/**
 * Vector storage boundary so business services do not depend on Milvus SDK types.
 */
public interface RagVectorStore {

    void ensureReady();

    default RagHealthInfo checkHealth() {
        return new RagHealthInfo(true, "已就绪", null, null);
    }

    void deleteAll(Integer subject);

    void deleteByIds(Collection<String> ids);

    /**
     * Removes stale records only after a complete rebuild has produced all
     * current documents. Implementations must keep existing data until this
     * call succeeds so a failed rebuild never leaves an empty subject.
     */
    default void deleteBySubjectExcept(Integer subject, Collection<String> keepIds) {
        // Storage implementations that do not support stale-record cleanup
        // remain safe because rebuilds still upsert stable document ids.
    }

    void upsert(List<VectorRecord> records);

    List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit);
}
