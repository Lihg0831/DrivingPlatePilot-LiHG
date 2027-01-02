package com.jiakao.ydt.compliance.dto;

import java.time.LocalDateTime;

public record LegalDocumentVO(
        Long id,
        String docType,
        String version,
        String title,
        String contentMd,
        boolean isMajor,
        boolean isCurrent,
        boolean builtInFallback,
        LocalDateTime effectiveAt,
        LocalDateTime createdAt
) {
}
