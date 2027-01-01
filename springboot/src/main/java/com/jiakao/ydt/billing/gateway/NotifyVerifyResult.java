package com.jiakao.ydt.billing.gateway;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record NotifyVerifyResult(
        boolean signatureValid,
        String tradeStatus,
        String outTradeNo,
        String gatewayTradeNo,
        String appId,
        BigDecimal buyerAmount,
        LocalDateTime paidAt,
        String sanitizedPayload
) {
}
