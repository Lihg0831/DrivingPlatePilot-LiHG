package com.jiakao.ydt.rag.dto;

import com.jiakao.ydt.entity.BizKnowledgeDocument;

import java.time.LocalDateTime;

/**
 * Administrative view of an uploaded general knowledge document.
 */
public record KnowledgeDocumentVO(
        Long id,
        String title,
        String fileName,
        String fileType,
        Long fileSize,
        String category,
        Integer subject,
        Integer chunkSize,
        Integer chunkOverlap,
        Integer chunkCount,
        Integer indexedChunkCount,
        String status,
        Boolean enabled,
        String lastError,
        LocalDateTime createTime,
        LocalDateTime updateTime
) {

    public static KnowledgeDocumentVO from(BizKnowledgeDocument entity) {
        return new KnowledgeDocumentVO(
                entity.getId(),
                entity.getTitle(),
                entity.getFileName(),
                entity.getFileType(),
                entity.getFileSize(),
                entity.getCategory(),
                entity.getSubject(),
                entity.getChunkSize(),
                entity.getChunkOverlap(),
                entity.getChunkCount(),
                entity.getIndexedChunkCount(),
                entity.getStatus(),
                entity.getEnabled(),
                entity.getLastError(),
                entity.getCreateTime(),
                entity.getUpdateTime());
    }
}
