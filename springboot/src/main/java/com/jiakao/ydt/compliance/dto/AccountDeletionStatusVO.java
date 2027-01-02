package com.jiakao.ydt.compliance.dto;

import java.time.LocalDateTime;

public record AccountDeletionStatusVO(
        String status,
        Long requestId,
        LocalDateTime cooldownUntil,
        String verifiedByChannel,
        String reason,
        LocalDateTime executedAt,
        LocalDateTime createdAt,
        boolean canCancel,
        boolean phoneBound,
        boolean emailBound,
        String maskedPhone,
        String maskedEmail
) {
}
