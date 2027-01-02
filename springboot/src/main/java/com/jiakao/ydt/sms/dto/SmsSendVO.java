package com.jiakao.ydt.sms.dto;

public record SmsSendVO(
        String maskedPhone,
        int cooldownSeconds,
        String providerUsed,
        boolean degraded
) {
}
