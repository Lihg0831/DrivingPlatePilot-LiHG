package com.jiakao.ydt.billing.service;

import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.ReconcileSummaryVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时支付对账补单与超时关单调度器（默认受 app.payment.reconcile-enabled 保护）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.payment", name = "reconcile-enabled", havingValue = "true")
public class PaymentReconcileScheduler {

    private final PaymentReconcileService reconcileService;
    private final PaymentProperties paymentProperties;

    @Scheduled(
            fixedDelayString = "${app.payment.reconcile-interval-ms:120000}",
            initialDelay = 30000L)
    public void scheduledReconcile() {
        if (!paymentProperties.isReconcileEnabled()) {
            return;
        }
        try {
            ReconcileSummaryVO summary = reconcileService.runReconcile();
            if (summary.getCompensatedCount() > 0
                    || summary.getClosedTxCount() > 0
                    || summary.getMismatchCount() > 0
                    || summary.getExpiredOrdersClosedCount() > 0) {
                log.info("payment_reconcile_summary checked={} compensated={} closedTx={} mismatch={} expiredOrders={}",
                        summary.getCheckedTxCount(),
                        summary.getCompensatedCount(),
                        summary.getClosedTxCount(),
                        summary.getMismatchCount(),
                        summary.getExpiredOrdersClosedCount());
            }
        } catch (Throwable ex) {
            log.warn("payment_reconcile_scheduler_failed errorType={}", ex.getClass().getSimpleName());
        }
    }
}
