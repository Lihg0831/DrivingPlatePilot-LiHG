package com.jiakao.ydt.billing;

import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.dto.LedgerSettleRequest;
import com.jiakao.ydt.billing.dto.LedgerSettleResultVO;
import com.jiakao.ydt.billing.dto.RefundCreateRequest;
import com.jiakao.ydt.billing.dto.RefundRequestVO;
import com.jiakao.ydt.billing.dto.RefundReviewRequest;
import com.jiakao.ydt.billing.dto.SchoolLedgerSummaryVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.RefundExecResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.RefundService;
import com.jiakao.ydt.billing.service.SchoolLedgerService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RefundAndSchoolLedgerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-30T11:00:00Z");

    private BizRefundRequestMapper refundMapper;
    private BizTuitionOrderMapper orderMapper;
    private BizTuitionBillMapper billMapper;
    private BizPaymentTransactionMapper txMapper;
    private BizSchoolLedgerMapper ledgerMapper;
    private PaymentGatewayRouter gatewayRouter;
    private SysSchoolMapper schoolMapper;
    private SysUserMapper userMapper;
    private AlertNotificationService alertService;
    private RefundService refundService;
    private SchoolLedgerService ledgerService;

    @BeforeEach
    void setUp() {
        refundMapper = mock(BizRefundRequestMapper.class);
        orderMapper = mock(BizTuitionOrderMapper.class);
        billMapper = mock(BizTuitionBillMapper.class);
        txMapper = mock(BizPaymentTransactionMapper.class);
        ledgerMapper = mock(BizSchoolLedgerMapper.class);
        gatewayRouter = mock(PaymentGatewayRouter.class);
        schoolMapper = mock(SysSchoolMapper.class);
        userMapper = mock(SysUserMapper.class);
        alertService = mock(AlertNotificationService.class);
        Clock clock = Clock.fixed(FIXED_NOW, SHANGHAI);

        refundService = new RefundService(
                refundMapper, orderMapper, billMapper, txMapper, ledgerMapper,
                gatewayRouter, schoolMapper, userMapper, alertService, clock);
        ledgerService = new SchoolLedgerService(
                ledgerMapper, orderMapper, billMapper, schoolMapper, clock);
    }

    @Test
    void refundCreateReviewWithCappedFeeDeductAndRetryFailureRecovery() {
        SecurityUser student = new SecurityUser(101L, "stu1", "pwd", Roles.STUDENT, null, true);
        SecurityUser schoolUser = new SecurityUser(201L, "sch1", "pwd", Roles.SCHOOL, 10L, true);
        SecurityUser otherSchool = new SecurityUser(202L, "sch2", "pwd", Roles.SCHOOL, 99L, true);

        BizTuitionOrder order = new BizTuitionOrder();
        order.setId(50L);
        order.setOrderNo("ORD50");
        order.setSchoolId(10L);
        order.setStudentUserId(101L);
        order.setPaidAmount(new BigDecimal("100.00"));
        order.setRefundedAmount(BigDecimal.ZERO);
        order.setPlatformFeeRate(new BigDecimal("0.0500"));
        order.setStatus("PAID");

        BizTuitionBill bill = new BizTuitionBill();
        bill.setId(500L);
        bill.setBillNo("BIL500");
        bill.setOrderId(50L);
        bill.setSchoolId(10L);
        bill.setStudentUserId(101L);
        bill.setPaidAmount(new BigDecimal("100.00"));
        bill.setRefundedAmount(BigDecimal.ZERO);
        bill.setStatus("PAID");

        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setId(900L);
        tx.setOutTradeNo("PAY500");
        tx.setGatewayTradeNo("GW500");
        tx.setProvider("ALIPAY_SANDBOX");
        tx.setAmount(new BigDecimal("100.00"));
        tx.setStatus("SUCCESS");

        when(billMapper.selectById(500L)).thenReturn(bill);
        when(orderMapper.selectByIdForUpdate(50L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(500L)).thenReturn(bill);
        when(refundMapper.countInFlightByBillId(500L)).thenReturn(0L);
        when(txMapper.selectLatestSuccessByBillId(500L)).thenReturn(tx);
        doAnswer(inv -> {
            BizRefundRequest r = inv.getArgument(0);
            r.setId(700L);
            return 1;
        }).when(refundMapper).insert(any(BizRefundRequest.class));

        RefundCreateRequest createReq = new RefundCreateRequest();
        createReq.setBillId(500L);
        createReq.setRefundAmount(new BigDecimal("60.00"));
        createReq.setReason("个人原因申请部分退费");

        RefundRequestVO created = refundService.createRefund(student, createReq);
        assertThat(created.getId()).isEqualTo(700L);
        assertThat(created.getStatus()).isEqualTo("PENDING");

        // Prepare review
        BizRefundRequest storedRefund = new BizRefundRequest();
        storedRefund.setId(700L);
        storedRefund.setRefundNo(created.getRefundNo());
        storedRefund.setOrderId(50L);
        storedRefund.setBillId(500L);
        storedRefund.setPaymentTxId(900L);
        storedRefund.setSchoolId(10L);
        storedRefund.setStudentUserId(101L);
        storedRefund.setRefundAmount(new BigDecimal("60.00"));
        storedRefund.setReason("个人原因申请部分退费");
        storedRefund.setStatus("PENDING");

        when(refundMapper.selectById(700L)).thenReturn(storedRefund);
        when(refundMapper.selectByIdForUpdate(700L)).thenReturn(storedRefund);
        when(txMapper.selectByIdForUpdate(900L)).thenReturn(tx);

        // Cross-school review blocked (403)
        RefundReviewRequest approveReq = new RefundReviewRequest();
        approveReq.setDecision("APPROVE");
        approveReq.setReviewRemark("同意退费");
        assertThatThrownBy(() -> refundService.reviewRefund(otherSchool, 700L, approveReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // First attempt: gateway fails -> status=FAILED, no ledger/bill mutation
        PaymentGateway gw = mock(PaymentGateway.class);
        when(gatewayRouter.resolveForExistingProvider("ALIPAY_SANDBOX")).thenReturn(gw);
        when(gw.refund(any())).thenReturn(new RefundExecResult(false, null, null, "SYSTEM_ERROR"));

        RefundRequestVO failedVo = refundService.reviewRefund(schoolUser, 700L, approveReq);
        assertThat(failedVo.getStatus()).isEqualTo("FAILED");
        assertThat(failedVo.getFailureReason()).contains("SYSTEM_ERROR");
        assertThat(bill.getRefundedAmount()).isEqualByComparingTo("0.00");
        verify(ledgerMapper, never()).insert(any());

        // Retry succeeds -> REFUNDED + fee cap check (origFee = 5.00, alreadyRefundedFee = 4.00, proportional=3.00 -> capped to 1.00!)
        BizSchoolLedger origIncome = new BizSchoolLedger();
        origIncome.setPlatformFeeAmount(new BigDecimal("5.00"));
        when(ledgerMapper.selectIncomeByPaymentTxId(900L)).thenReturn(origIncome);
        when(ledgerMapper.sumRefundedFeeByBillId(500L)).thenReturn(new BigDecimal("4.00"));
        when(gw.refund(any())).thenReturn(new RefundExecResult(true, "ALI_RF_700", "Y", null));

        RefundRequestVO retriedVo = refundService.retryRefund(schoolUser, 700L);
        assertThat(retriedVo.getStatus()).isEqualTo("REFUNDED");
        assertThat(retriedVo.getGatewayRefundNo()).isEqualTo("ALI_RF_700");
        assertThat(bill.getStatus()).isEqualTo("PARTIAL_REFUNDED");
        assertThat(bill.getRefundedAmount()).isEqualByComparingTo("60.00");
        assertThat(order.getStatus()).isEqualTo("PARTIAL_REFUNDED");

        InOrder lockOrder = inOrder(orderMapper, billMapper, refundMapper);
        lockOrder.verify(orderMapper).selectByIdForUpdate(50L);
        lockOrder.verify(billMapper).selectByIdForUpdate(500L);
        lockOrder.verify(refundMapper).selectByIdForUpdate(700L);

        ArgumentCaptor<BizSchoolLedger> deductCap = ArgumentCaptor.forClass(BizSchoolLedger.class);
        verify(ledgerMapper).insert(deductCap.capture());
        assertThat(deductCap.getValue().getEntryType()).isEqualTo("REFUND_DEDUCT");
        assertThat(deductCap.getValue().getGrossAmount()).isEqualByComparingTo("-60.00");
        assertThat(deductCap.getValue().getPlatformFeeAmount()).isEqualByComparingTo("-1.00");
        assertThat(deductCap.getValue().getSchoolNetAmount()).isEqualByComparingTo("-59.00");
    }

    @Test
    void schoolLedgerSummaryIsolationAndSettleValidation() throws Exception {
        SecurityUser schoolUser = new SecurityUser(201L, "sch1", "pwd", Roles.SCHOOL, 10L, true);
        SecurityUser admin = new SecurityUser(1L, "admin", "pwd", Roles.ADMIN, null, true);

        // School cannot view another school's ledger
        assertThatThrownBy(() -> ledgerService.getSummary(schoolUser, 99L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // School cannot settle
        LedgerSettleRequest settleReq = new LedgerSettleRequest();
        settleReq.setSchoolId(10L);
        assertThatThrownBy(() -> ledgerService.settle(schoolUser, settleReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Summary calculation
        BizSchoolLedger inc = new BizSchoolLedger();
        inc.setId(1L);
        inc.setSchoolId(10L);
        inc.setEntryType("TUITION_INCOME");
        inc.setGrossAmount(new BigDecimal("1000.00"));
        inc.setPlatformFeeAmount(new BigDecimal("50.00"));
        inc.setSchoolNetAmount(new BigDecimal("950.00"));
        inc.setSettlementStatus("PENDING_SETTLEMENT");

        BizSchoolLedger ded = new BizSchoolLedger();
        ded.setId(2L);
        ded.setSchoolId(10L);
        ded.setEntryType("REFUND_DEDUCT");
        ded.setGrossAmount(new BigDecimal("-1000.00"));
        ded.setPlatformFeeAmount(new BigDecimal("-50.00"));
        ded.setSchoolNetAmount(new BigDecimal("-950.00"));
        ded.setSettlementStatus("PENDING_SETTLEMENT");

        SysSchool sch = new SysSchool();
        sch.setId(10L);
        sch.setShortName("南湖驾校");
        when(schoolMapper.selectBatchIds(any())).thenReturn(List.of(sch));
        when(ledgerMapper.selectList(any())).thenReturn(List.of(inc, ded));

        SchoolLedgerSummaryVO summary = ledgerService.getSummary(schoolUser, null);
        assertThat(summary.getTotalGrossIncome()).isEqualByComparingTo("1000.00");
        assertThat(summary.getTotalRefundDeduct()).isEqualByComparingTo("1000.00");
        assertThat(summary.getPendingSettlementAmount()).isEqualByComparingTo("0.00");

        // Reject settle when net <= 0
        when(ledgerMapper.selectPendingBySchoolForUpdate(10L)).thenReturn(List.of(inc, ded));
        assertThatThrownBy(() -> ledgerService.settle(admin, settleReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("大于 0");

        // Succeed when net > 0
        ded.setGrossAmount(new BigDecimal("-400.00"));
        ded.setPlatformFeeAmount(new BigDecimal("-20.00"));
        ded.setSchoolNetAmount(new BigDecimal("-380.00"));
        settleReq.setSettlementRemark("2026年12月结款");
        LedgerSettleResultVO settled = ledgerService.settle(admin, settleReq);
        assertThat(settled.getSettledCount()).isEqualTo(2);
        assertThat(settled.getSettledNetAmount()).isEqualByComparingTo("570.00");
        assertThat(inc.getSettlementStatus()).isEqualTo("SETTLED");
        assertThat(ded.getSettlementStatus()).isEqualTo("SETTLED");
        assertThat(inc.getSettlementBatchNo()).startsWith("STL");

        Method settleMethod = SchoolLedgerService.class.getDeclaredMethod("settle", SecurityUser.class, LedgerSettleRequest.class);
        AuditLog audit = settleMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("BILLING");
        assertThat(audit.action()).isEqualTo("LEDGER_SETTLE");
    }
}
