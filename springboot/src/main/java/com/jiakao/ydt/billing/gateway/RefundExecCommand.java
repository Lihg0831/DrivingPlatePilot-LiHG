package com.jiakao.ydt.billing.gateway;

import java.math.BigDecimal;

public record RefundExecCommand(
        String outTradeNo,
        String gatewayTradeNo,
        String refundNo,
        BigDecimal refundAmount,
        String reason
) {
}
