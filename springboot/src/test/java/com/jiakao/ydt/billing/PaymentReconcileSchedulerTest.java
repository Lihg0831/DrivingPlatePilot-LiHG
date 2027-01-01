package com.jiakao.ydt.billing;

import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.ReconcileSummaryVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.PaymentReconcileScheduler;
import com.jiakao.ydt.billing.service.PaymentReconcileService;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentReconcileSchedulerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-30T10:30:00Z");

    private BizPaymentTransactionMapper txMapper;
    private BizTuitionOrderMapper orderMapper;
    private PaymentGatewayRouter gatewayRouter;
    private PaymentSettlementService settlementService;
    private PaymentReconcileService reconcileService;
    private Clock clock;

    @BeforeEach
    void setUp() {
        txMapper = mock(BizPaymentTransactionMapper.class);
        orderMapper = mock(BizTuitionOrderMapper.class);
        gatewayRouter = mock(PaymentGatewayRouter.class);
        settlementService = mock(PaymentSettlementService.class);
        clock = Clock.fixed(FIXED_NOW, SHANGHAI);

        reconcileService = new PaymentReconcileService(
                txMapper, orderMapper, gatewayRouter, settlementService, clock);
    }

    @Test
    void runReconcileCompensatesPaidClosedTxsAndClosesExpiredOrders() {
        LocalDateTime now = LocalDateTime.now(clock);

        BizPaymentTransaction txPaid = new BizPaymentTransaction();
        txPaid.setId(1L);
        txPaid.setOutTradeNo("PAY_COMP_1");
        txPaid.setProvider("ALIPAY_SANDBOX");
        txPaid.setAmount(new BigDecimal("2000.00"));
        txPaid.setStatus("WAIT_BUYER_PAY");

        BizPaymentTransaction txClosed = new BizPaymentTransaction();
        txClosed.setId(2L);
        txClosed.setOutTradeNo("PAY_CLOSED_2");
        txClosed.setProvider("ALIPAY_SANDBOX");
        txClosed.setAmount(new BigDecimal("1500.00"));
        txClosed.setStatus("WAIT_BUYER_PAY");

        BizPaymentTransaction txPending = new BizPaymentTransaction();
        txPending.setId(3L);
        txPending.setOutTradeNo("PAY_PEND_3");
        txPending.setProvider("LOCAL_MOCK");
        txPending.setAmount(new BigDecimal("1000.00"));
        txPending.setStatus("WAIT_BUYER_PAY");

        when(txMapper.selectPendingReconcile(any(), any(), anyInt()))
                .thenReturn(List.of(txPaid, txClosed, txPending));

        PaymentGateway alipayGw = mock(PaymentGateway.class);
        PaymentGateway mockGw = mock(PaymentGateway.class);
        when(gatewayRouter.resolveForExistingProvider("ALIPAY_SANDBOX")).thenReturn(alipayGw);
        when(gatewayRouter.resolveForExistingProvider("LOCAL_MOCK")).thenReturn(mockGw);

        when(alipayGw.queryTrade("PAY_COMP_1")).thenReturn(new TradeQueryResult(
                true, "PAID", "PAY_COMP_1", "ALI_2001", new BigDecimal("2000.00"), now.minusMinutes(3), "TRADE_SUCCESS"));
        when(alipayGw.queryTrade("PAY_CLOSED_2")).thenReturn(new TradeQueryResult(
                true, "CLOSED", "PAY_CLOSED_2", null, null, null, "TRADE_CLOSED"));
        when(mockGw.queryTrade("PAY_PEND_3")).thenReturn(new TradeQueryResult(
                true, "PENDING", "PAY_PEND_3", null, null, null, "WAIT_BUYER_PAY"));

        BizPaymentTransaction settledPaid = new BizPaymentTransaction();
        settledPaid.setOutTradeNo("PAY_COMP_1");
        settledPaid.setStatus("SUCCESS");
        settledPaid.setReconcileStatus("COMPENSATED");
        when(settlementService.confirmPaymentSucceeded(
                eq("PAY_COMP_1"), eq("ALI_2001"), eq(new BigDecimal("2000.00")), any(), eq(true), any(), eq("COMPENSATED")))
                .thenReturn(settledPaid);

        BizTuitionOrder expired1 = new BizTuitionOrder();
        expired1.setId(50L);
        BizTuitionOrder expired2 = new BizTuitionOrder();
        expired2.setId(51L);
        when(orderMapper.selectExpiredUnpaidOrders(any(), anyInt())).thenReturn(List.of(expired1, expired2));
        when(settlementService.closeExpiredOrderIfStillUnpaid(50L)).thenReturn(true);
        when(settlementService.closeExpiredOrderIfStillUnpaid(51L)).thenReturn(false);

        ReconcileSummaryVO summary = reconcileService.runReconcile();
        assertThat(summary.getCheckedTxCount()).isEqualTo(3);
        assertThat(summary.getCompensatedCount()).isEqualTo(1);
        assertThat(summary.getClosedTxCount()).isEqualTo(1);
        assertThat(summary.getMismatchCount()).isEqualTo(0);
        assertThat(summary.getExpiredOrdersClosedCount()).isEqualTo(1);

        verify(settlementService).markTransactionFailedOrClosed("PAY_CLOSED_2", "CLOSED");
        verify(txMapper).updateById(txPending);
    }

    @Test
    void manualReconcileRequiresAdminAndSchedulerRespectsReconcileEnabledFlag() throws Exception {
        SecurityUser schoolUser = new SecurityUser(200L, "sch", "pwd", Roles.SCHOOL, 1L, true);
        assertThatThrownBy(() -> reconcileService.runManualReconcile(schoolUser))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        Method manualMethod = PaymentReconcileService.class.getDeclaredMethod("runManualReconcile", SecurityUser.class);
        AuditLog audit = manualMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("BILLING");
        assertThat(audit.action()).isEqualTo("PAYMENT_RECONCILE_RUN");

        ConditionalOnProperty cond = PaymentReconcileScheduler.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(cond).isNotNull();
        assertThat(cond.prefix()).isEqualTo("app.payment");
        assertThat(cond.name()).containsExactly("reconcile-enabled");
        assertThat(cond.havingValue()).isEqualTo("true");

        PaymentProperties props = new PaymentProperties();
        assertThat(props.isReconcileEnabled()).isFalse();

        PaymentReconcileService mockService = mock(PaymentReconcileService.class);
        PaymentReconcileScheduler scheduler = new PaymentReconcileScheduler(mockService, props);
        scheduler.scheduledReconcile();
        verify(mockService, never()).runReconcile();

        props.setReconcileEnabled(true);
        when(mockService.runReconcile()).thenReturn(new ReconcileSummaryVO(0, 0, 0, 0, 0, LocalDateTime.now(clock)));
        scheduler.scheduledReconcile();
        verify(mockService, times(1)).runReconcile();
    }
}
