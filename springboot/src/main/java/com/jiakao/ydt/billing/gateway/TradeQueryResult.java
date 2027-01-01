package com.jiakao.ydt.billing.gateway;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TradeQueryResult(
        boolean found,
        String tradeStatus,
        String outTradeNo,
        String gatewayTradeNo,
        BigDecimal buyerAmount,
        LocalDateTime paidAt,
        String rawMessage
) {
}
