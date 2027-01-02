package com.jiakao.ydt.compliance.dto;

import java.time.LocalDateTime;

public record DataExportTaskVO(
        Long id,
        String status,
        Long mediaFileId,
        String downloadUrl,
        LocalDateTime expiresAt,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime completedAt
) {
}
