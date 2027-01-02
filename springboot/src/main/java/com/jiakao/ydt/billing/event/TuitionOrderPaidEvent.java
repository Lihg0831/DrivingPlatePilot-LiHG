package com.jiakao.ydt.billing.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 学费账单支付成功入账后发布的领域事件（供保险等下游领域解耦监听）。
 */
public record TuitionOrderPaidEvent(
        Long orderId,
        String orderNo,
        Long schoolId,
        Long packageId,
        Long studentUserId,
        Long studentId,
        String licenseType,
        Integer insuranceSelected,
        BigDecimal insurancePremiumYuan,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        LocalDateTime paidAt) {
}
