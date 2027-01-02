package com.jiakao.ydt.billing.service;

import com.jiakao.ydt.billing.dto.ReconcileSummaryVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * 支付对账补单与超时关单核心服务（包 3 §4.7 / AC-S3-08）。
 */
@Slf4j
@Service
public class PaymentReconcileService {

    public static final String METRIC_RECONCILE_FAILURES = "ydt.payment.reconcile.failures";

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int BATCH_LIMIT = 50;

    private final BizPaymentTransactionMapper txMapper;
    private final BizTuitionOrderMapper orderMapper;
    private final PaymentGatewayRouter paymentGatewayRouter;
    private final PaymentSettlementService settlementService;
    private final Clock clock;
    @Nullable
    private final MeterRegistry meterRegistry;

    @Autowired
    public PaymentReconcileService(
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentSettlementService settlementService,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(txMapper, orderMapper, paymentGatewayRouter, settlementService,
                Clock.system(SHANGHAI_ZONE),
                meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable());
    }

    public PaymentReconcileService(
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentSettlementService settlementService) {
        this(txMapper, orderMapper, paymentGatewayRouter, settlementService, Clock.system(SHANGHAI_ZONE), null);
    }

    public PaymentReconcileService(
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentSettlementService settlementService,
            Clock clock) {
        this(txMapper, orderMapper, paymentGatewayRouter, settlementService, clock, null);
    }

    public PaymentReconcileService(
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentSettlementService settlementService,
            Clock clock,
            @Nullable MeterRegistry meterRegistry) {
        this.txMapper = Objects.requireNonNull(txMapper, "txMapper");
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.paymentGatewayRouter = Objects.requireNonNull(paymentGatewayRouter, "paymentGatewayRouter");
        this.settlementService = Objects.requireNonNull(settlementService, "settlementService");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        this.meterRegistry = meterRegistry;
        if (this.meterRegistry != null) {
            Counter.builder(METRIC_RECONCILE_FAILURES)
                    .description("Payment reconciliation mismatches and failures")
                    .tag("reason", "MISMATCH")
                    .register(this.meterRegistry);
            Counter.builder(METRIC_RECONCILE_FAILURES)
                    .description("Payment reconciliation mismatches and failures")
                    .tag("reason", "TX_ERROR")
                    .register(this.meterRegistry);
        }
    }

    @AuditLog(
            module = "BILLING",
            action = "PAYMENT_RECONCILE_RUN",
            resourceType = "PAYMENT_RECONCILE",
            summary = "管理员手动触发支付对账与超时关单")
    public ReconcileSummaryVO runManualReconcile(SecurityUser su) {
        if (su == null || !Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可手动触发支付对账");
        }
        return runReconcile();
    }

    public ReconcileSummaryVO runReconcile() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime since = now.minusHours(24);
        LocalDateTime before = now.minusMinutes(2);

        int checkedTxCount = 0;
        int compensatedCount = 0;
        int closedTxCount = 0;
        int mismatchCount = 0;

        List<BizPaymentTransaction> pendingTxs = txMapper.selectPendingReconcile(since, before, BATCH_LIMIT);
        if (pendingTxs != null) {
            for (BizPaymentTransaction tx : pendingTxs) {
                if (tx == null || tx.getOutTradeNo() == null) {
                    continue;
                }
                checkedTxCount++;
                try {
                    PaymentGateway gw = paymentGatewayRouter.resolveForExistingProvider(tx.getProvider());
                    TradeQueryResult qr = gw.queryTrade(tx.getOutTradeNo());
                    if (qr != null && qr.found()) {
                        if ("PAID".equals(qr.tradeStatus())) {
                            BigDecimal buyerAmt = qr.buyerAmount() != null ? qr.buyerAmount() : tx.getAmount();
                            BizPaymentTransaction settled = settlementService.confirmPaymentSucceeded(
                                    tx.getOutTradeNo(),
                                    qr.gatewayTradeNo(),
                                    buyerAmt,
                                    qr.paidAt(),
                                    true,
                                    "{\"source\":\"RECONCILE\"}",
                                    "COMPENSATED");
                            if ("MISMATCH".equals(settled.getReconcileStatus())) {
                                mismatchCount++;
                                recordReconcileFailure("MISMATCH");
                            } else {
                                compensatedCount++;
                            }
                            continue;
                        } else if ("CLOSED".equals(qr.tradeStatus())) {
                            settlementService.markTransactionFailedOrClosed(tx.getOutTradeNo(), "CLOSED");
                            closedTxCount++;
                            continue;
                        }
                    }
                    tx.setLastReconciledAt(now);
                    tx.setUpdateTime(now);
                    txMapper.updateById(tx);
                } catch (Throwable ex) {
                    recordReconcileFailure("TX_ERROR");
                    log.warn("reconcile_tx_error outTradeNo={} errorType={}",
                            tx.getOutTradeNo(), ex.getClass().getSimpleName());
                }
            }
        }

        int expiredOrdersClosedCount = 0;
        List<BizTuitionOrder> expiredOrders = orderMapper.selectExpiredUnpaidOrders(now, BATCH_LIMIT);
        if (expiredOrders != null) {
            for (BizTuitionOrder order : expiredOrders) {
                if (order == null || order.getId() == null) {
                    continue;
                }
                try {
                    if (settlementService.closeExpiredOrderIfStillUnpaid(order.getId())) {
                        expiredOrdersClosedCount++;
                    }
                } catch (Throwable ex) {
                    recordReconcileFailure("ORDER_CLOSE_ERROR");
                    log.warn("reconcile_close_order_error orderId={} errorType={}",
                            order.getId(), ex.getClass().getSimpleName());
                }
            }
        }

        return new ReconcileSummaryVO(
                checkedTxCount,
                compensatedCount,
                closedTxCount,
                mismatchCount,
                expiredOrdersClosedCount,
                now);
    }

    private void recordReconcileFailure(String reason) {
        if (meterRegistry == null) {
            return;
        }
        try {
            Counter.builder(METRIC_RECONCILE_FAILURES)
                    .description("Payment reconciliation mismatches and failures")
                    .tag("reason", reason)
                    .register(meterRegistry)
                    .increment();
        } catch (RuntimeException ignored) {
        }
    }
}
