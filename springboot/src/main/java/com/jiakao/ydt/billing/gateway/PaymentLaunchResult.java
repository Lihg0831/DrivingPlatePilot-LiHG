package com.jiakao.ydt.billing.gateway;

import java.time.LocalDateTime;

public record PaymentLaunchResult(
        String providerCode,
        String channel,
        String payActionType,
        String payUrl,
        String formHtml,
        LocalDateTime expireAt
) {
}
