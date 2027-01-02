package com.jiakao.ydt.insurance.service;

import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.event.TuitionOrderRefundedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 账单支付成功与全额退款事件监听器（与 billing 模块单向事件解耦）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InsuranceBillingEventListener {

    private final InsuranceService insuranceService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTuitionOrderPaid(TuitionOrderPaidEvent event) {
        if (event == null) {
            return;
        }
        try {
            insuranceService.issuePolicyFromPaidOrder(event);
        } catch (Throwable ex) {
            log.warn("insurance_issue_from_paid_order_failed orderId={} err={}",
                    event.orderId(), ex.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTuitionOrderRefunded(TuitionOrderRefundedEvent event) {
        if (event == null) {
            return;
        }
        try {
            insuranceService.cancelPolicyFromOrderRefund(event);
        } catch (Throwable ex) {
            log.warn("insurance_cancel_on_refund_failed orderId={} err={}",
                    event.orderId(), ex.getClass().getSimpleName());
        }
    }
}
