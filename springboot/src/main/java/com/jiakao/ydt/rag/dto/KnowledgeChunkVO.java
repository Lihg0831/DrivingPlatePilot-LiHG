package com.jiakao.ydt.rag.dto;

import com.jiakao.ydt.entity.BizKnowledgeChunk;

/**
 * Preview item for one parsed text chunk of a knowledge document.
 */
public record KnowledgeChunkVO(
        Long id,
        Long docId,
        Integer chunkIndex,
        String vectorId,
        String heading,
        String content,
        Integer charCount,
        Boolean indexed
) {

    public static KnowledgeChunkVO from(BizKnowledgeChunk entity) {
        return new KnowledgeChunkVO(
                entity.getId(),
                entity.getDocId(),
                entity.getChunkIndex(),
                entity.getVectorId(),
                entity.getHeading(),
                entity.getContent(),
                entity.getCharCount(),
                entity.getIndexed());
    }
}
