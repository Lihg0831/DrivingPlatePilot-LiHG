package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;

import java.util.List;

/**
 * Storage boundary for general uploaded document chunks (isolated from question vectors).
 */
public interface DocumentVectorStore {

    void ensureReady();

    void upsert(List<DocumentVectorRecord> records);

    void deleteByDocId(Long docId);

    List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit);
}
