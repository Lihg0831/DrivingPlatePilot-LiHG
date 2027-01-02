package com.jiakao.ydt.billing.event;

import java.time.LocalDateTime;

/**
 * 学费订单完成原路退款后发布的领域事件（供保险等下游领域解耦同步撤销保单）。
 */
public record TuitionOrderRefundedEvent(
        Long orderId,
        String orderNo,
        Long studentUserId,
        boolean fullRefund,
        LocalDateTime refundedAt) {
}
