package com.jiakao.ydt.compliance.dto;

import java.time.LocalDateTime;

public record ConsentLogVO(
        Long id,
        String docType,
        String version,
        String action,
        String ipHash,
        String uaSummary,
        LocalDateTime createdAt
) {
}
