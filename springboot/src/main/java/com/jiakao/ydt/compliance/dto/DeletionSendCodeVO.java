package com.jiakao.ydt.compliance.dto;

public record DeletionSendCodeVO(
        String channel,
        String maskedTarget,
        int cooldownSeconds,
        boolean degraded
) {
}
