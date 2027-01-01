package com.jiakao.ydt.billing.gateway;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PaymentCreateCommand(
        String outTradeNo,
        BigDecimal amount,
        String subject,
        String body,
        LocalDateTime timeExpire,
        String returnUrl,
        String notifyUrl
) {
}
