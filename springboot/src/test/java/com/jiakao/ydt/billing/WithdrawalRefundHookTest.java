package com.jiakao.ydt.billing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.WithdrawalBillingHookImpl;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.dto.StudentEnrollRequest;
import com.jiakao.ydt.dto.StudentTransferHandleRequest;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizStudentTransferRequest;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizStudentTransferRequestMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.StudentPortalService;
import com.jiakao.ydt.service.StudentTransferService;
import com.jiakao.ydt.service.StudentWithdrawalBillingHook;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class WithdrawalRefundHookTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-30T12:00:00Z");

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
    }

    @Test
    void onStudentWithdrawnClosesPendingAndPartialPaidUnpaidBillsAndCreatesRefundsWithoutDuplicates() {
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        AlertNotificationService alertService = mock(AlertNotificationService.class);

        WithdrawalBillingHookImpl hook = new WithdrawalBillingHookImpl(
                orderMapper, billMapper, txMapper, refundMapper, alertService, Clock.fixed(FIXED_NOW, SHANGHAI));

        // Order 1: PENDING_PAY with UNPAID bill + WAIT_BUYER_PAY tx
        BizTuitionOrder pendingOrder = new BizTuitionOrder();
        pendingOrder.setId(10L);
        pendingOrder.setSchoolId(1L);
        pendingOrder.setStudentUserId(101L);
        pendingOrder.setStatus("PENDING_PAY");
        BizTuitionBill unpaidBill = new BizTuitionBill();
        unpaidBill.setId(100L);
        unpaidBill.setOrderId(10L);
        unpaidBill.setStatus("PAYING");
        BizPaymentTransaction openTx = new BizPaymentTransaction();
        openTx.setId(901L);
        openTx.setStatus("WAIT_BUYER_PAY");

        // Order 2: PARTIAL_PAID with Phase 1 PAID (no in-flight refund), Phase 2 PAID (already has in-flight refund), Phase 3 UNPAID
        BizTuitionOrder partialOrder = new BizTuitionOrder();
        partialOrder.setId(20L);
        partialOrder.setSchoolId(1L);
        partialOrder.setStudentUserId(101L);
        partialOrder.setStatus("PARTIAL_PAID");

        BizTuitionBill paidBillNoRefund = new BizTuitionBill();
        paidBillNoRefund.setId(201L);
        paidBillNoRefund.setOrderId(20L);
        paidBillNoRefund.setPaidAmount(new BigDecimal("1000.00"));
        paidBillNoRefund.setRefundedAmount(new BigDecimal("200.00"));
        paidBillNoRefund.setStatus("PARTIAL_REFUNDED");

        BizTuitionBill paidBillWithInFlight = new BizTuitionBill();
        paidBillWithInFlight.setId(202L);
        paidBillWithInFlight.setOrderId(20L);
        paidBillWithInFlight.setPaidAmount(new BigDecimal("1500.00"));
        paidBillWithInFlight.setRefundedAmount(BigDecimal.ZERO);
        paidBillWithInFlight.setStatus("PAID");

        BizTuitionBill phase3Unpaid = new BizTuitionBill();
        phase3Unpaid.setId(203L);
        phase3Unpaid.setOrderId(20L);
        phase3Unpaid.setStatus("UNPAID");

        BizPaymentTransaction successTx201 = new BizPaymentTransaction();
        successTx201.setId(902L);
        successTx201.setStatus("SUCCESS");

        when(orderMapper.selectActiveOrdersByStudentSchoolForUpdate(101L, 1L))
                .thenReturn(List.of(pendingOrder, partialOrder));
        when(billMapper.selectByOrderIdForUpdate(10L)).thenReturn(List.of(unpaidBill));
        when(txMapper.selectOpenByOrderIdForUpdate(10L)).thenReturn(List.of(openTx));
        when(billMapper.selectByOrderIdForUpdate(20L))
                .thenReturn(List.of(paidBillNoRefund, paidBillWithInFlight, phase3Unpaid));
        when(txMapper.selectOpenByOrderIdForUpdate(20L)).thenReturn(List.of());
        when(refundMapper.countInFlightByBillId(201L)).thenReturn(0L);
        when(refundMapper.countInFlightByBillId(202L)).thenReturn(1L);
        when(txMapper.selectLatestSuccessByBillId(201L)).thenReturn(successTx201);

        hook.onStudentWithdrawn(101L, 1L, 888L);

        assertThat(pendingOrder.getStatus()).isEqualTo("CLOSED");
        assertThat(partialOrder.getStatus()).isEqualTo("PARTIAL_PAID");
        assertThat(unpaidBill.getStatus()).isEqualTo("CLOSED");
        assertThat(phase3Unpaid.getStatus()).isEqualTo("CLOSED");
        assertThat(openTx.getStatus()).isEqualTo("CLOSED");

        ArgumentCaptor<BizRefundRequest> rfCap = ArgumentCaptor.forClass(BizRefundRequest.class);
        verify(refundMapper, times(1)).insert(rfCap.capture());
        BizRefundRequest generated = rfCap.getValue();
        assertThat(generated.getBillId()).isEqualTo(201L);
        assertThat(generated.getPaymentTxId()).isEqualTo(902L);
        assertThat(generated.getTransferRequestId()).isEqualTo(888L);
        assertThat(generated.getRefundAmount()).isEqualByComparingTo("800.00");
        assertThat(generated.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void onStudentWithdrawnHandlesFullPaidAndPartialRefundedOrders() {
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);

        WithdrawalBillingHookImpl hook = new WithdrawalBillingHookImpl(
                orderMapper, billMapper, txMapper, refundMapper, null, Clock.fixed(FIXED_NOW, SHANGHAI));

        BizTuitionOrder paidOrder = new BizTuitionOrder();
        paidOrder.setId(40L);
        paidOrder.setSchoolId(1L);
        paidOrder.setStudentUserId(101L);
        paidOrder.setStatus("PAID");

        BizTuitionBill paidBill = new BizTuitionBill();
        paidBill.setId(401L);
        paidBill.setOrderId(40L);
        paidBill.setPaidAmount(new BigDecimal("3600.00"));
        paidBill.setRefundedAmount(BigDecimal.ZERO);
        paidBill.setStatus("PAID");

        BizPaymentTransaction tx401 = new BizPaymentTransaction();
        tx401.setId(941L);
        tx401.setStatus("SUCCESS");

        BizTuitionOrder partialRefundedOrder = new BizTuitionOrder();
        partialRefundedOrder.setId(41L);
        partialRefundedOrder.setSchoolId(1L);
        partialRefundedOrder.setStudentUserId(101L);
        partialRefundedOrder.setStatus("PARTIAL_REFUNDED");

        BizTuitionBill partialBill = new BizTuitionBill();
        partialBill.setId(411L);
        partialBill.setOrderId(41L);
        partialBill.setPaidAmount(new BigDecimal("2000.00"));
        partialBill.setRefundedAmount(new BigDecimal("500.00"));
        partialBill.setStatus("PARTIAL_REFUNDED");

        BizTuitionBill unpaidTailBill = new BizTuitionBill();
        unpaidTailBill.setId(412L);
        unpaidTailBill.setOrderId(41L);
        unpaidTailBill.setStatus("UNPAID");

        BizPaymentTransaction tx411 = new BizPaymentTransaction();
        tx411.setId(942L);
        tx411.setStatus("SUCCESS");

        when(orderMapper.selectActiveOrdersByStudentSchoolForUpdate(101L, 1L))
                .thenReturn(List.of(paidOrder, partialRefundedOrder));
        when(billMapper.selectByOrderIdForUpdate(40L)).thenReturn(List.of(paidBill));
        when(txMapper.selectOpenByOrderIdForUpdate(40L)).thenReturn(List.of());
        when(refundMapper.countInFlightByBillId(401L)).thenReturn(0L);
        when(txMapper.selectLatestSuccessByBillId(401L)).thenReturn(tx401);

        when(billMapper.selectByOrderIdForUpdate(41L)).thenReturn(List.of(partialBill, unpaidTailBill));
        when(txMapper.selectOpenByOrderIdForUpdate(41L)).thenReturn(List.of());
        when(refundMapper.countInFlightByBillId(411L)).thenReturn(0L);
        when(txMapper.selectLatestSuccessByBillId(411L)).thenReturn(tx411);

        hook.onStudentWithdrawn(101L, 1L, 999L);

        assertThat(paidOrder.getStatus()).isEqualTo("PAID");
        assertThat(partialRefundedOrder.getStatus()).isEqualTo("PARTIAL_REFUNDED");
        assertThat(unpaidTailBill.getStatus()).isEqualTo("CLOSED");

        ArgumentCaptor<BizRefundRequest> rfCap = ArgumentCaptor.forClass(BizRefundRequest.class);
        verify(refundMapper, times(2)).insert(rfCap.capture());
        assertThat(rfCap.getAllValues())
                .extracting(BizRefundRequest::getBillId, BizRefundRequest::getRefundAmount, BizRefundRequest::getTransferRequestId)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(401L, new BigDecimal("3600.00"), 999L),
                        org.assertj.core.groups.Tuple.tuple(411L, new BigDecimal("1500.00"), 999L));
    }

    @Test
    void closeCompetingUnpaidOrdersHandlesNullExcludeOrderIdSafely() {
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);

        WithdrawalBillingHookImpl hook = new WithdrawalBillingHookImpl(
                orderMapper, billMapper, txMapper, refundMapper, null, Clock.fixed(FIXED_NOW, SHANGHAI));

        BizTuitionOrder competing = new BizTuitionOrder();
        competing.setId(30L);
        competing.setStatus("PENDING_PAY");
        BizTuitionBill b = new BizTuitionBill();
        b.setId(300L);
        b.setStatus("UNPAID");
        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setId(930L);
        tx.setStatus("WAIT_BUYER_PAY");

        when(orderMapper.selectOtherUnpaidOrdersByStudentForUpdate(101L, -1L)).thenReturn(List.of(competing));
        when(billMapper.selectByOrderIdForUpdate(30L)).thenReturn(List.of(b));
        when(txMapper.selectOpenByOrderIdForUpdate(30L)).thenReturn(List.of(tx));

        hook.closeCompetingUnpaidOrders(101L, null);

        verify(orderMapper).selectOtherUnpaidOrdersByStudentForUpdate(101L, -1L);
        assertThat(competing.getStatus()).isEqualTo("CLOSED");
        assertThat(b.getStatus()).isEqualTo("CLOSED");
        assertThat(tx.getStatus()).isEqualTo("CLOSED");
    }

    @Test
    void transferServiceAndPortalServiceInvokeBillingHookOnWithdrawAndFreeEnroll() {
        BizStudentTransferRequestMapper transferMapper = mock(BizStudentTransferRequestMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        BizExamRegistrationMapper examRegMapper = mock(BizExamRegistrationMapper.class);
        StudentWithdrawalBillingHook hook = mock(StudentWithdrawalBillingHook.class);

        // Preserve 9-arg constructor
        assertThat(new StudentTransferService(
                transferMapper, studentMapper, userMapper, coachMapper, schoolMapper,
                appointmentMapper, examRegMapper, null, null)).isNotNull();

        StudentTransferService transferService = new StudentTransferService(
                transferMapper, studentMapper, userMapper, coachMapper, schoolMapper,
                appointmentMapper, examRegMapper, null, null, hook);

        BizStudentTransferRequest req = new BizStudentTransferRequest();
        req.setId(77L);
        req.setSchoolId(10L);
        req.setStudentId(1001L);
        req.setStudentUserId(101L);
        req.setRequestType("WITHDRAW");
        req.setStatus("PENDING");
        when(transferMapper.selectByIdForUpdate(77L)).thenReturn(req);

        SysStudent st = new SysStudent();
        st.setId(1001L);
        st.setUserId(101L);
        st.setSchoolId(10L);
        st.setLearningStage(2);
        when(studentMapper.selectById(1001L)).thenReturn(st);
        when(appointmentMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        when(examRegMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);

        SecurityUser school = new SecurityUser(200L, "sch", "pwd", Roles.SCHOOL, 10L, true);
        StudentTransferHandleRequest handleReq = new StudentTransferHandleRequest();
        handleReq.setDecision("APPROVE");
        transferService.handleRequest(school, 77L, handleReq);

        verify(hook).onStudentWithdrawn(101L, 10L, 77L);

        // Free portal enrollment closes competing PENDING_PAY orders
        BizReviewMapper revMapper = mock(BizReviewMapper.class);
        BizEnrollmentMapper enrMapper = mock(BizEnrollmentMapper.class);
        AuthService authService = mock(AuthService.class);
        StudentPortalService portalService = new StudentPortalService(
                userMapper, schoolMapper, coachMapper, studentMapper, revMapper, enrMapper, authService);
        portalService.setWithdrawalBillingHook(hook);

        SysUser u = new SysUser();
        u.setId(101L);
        u.setUsername("stu101");
        u.setRoleCode(Roles.STUDENT);
        SysSchool s = new SysSchool();
        s.setId(10L);
        s.setStatus(1);
        SysCoach c = new SysCoach();
        c.setId(20L);
        c.setSchoolId(10L);
        SysStudent unenrolled = new SysStudent();
        unenrolled.setId(1001L);
        unenrolled.setUserId(101L);
        when(userMapper.selectById(101L)).thenReturn(u);
        when(schoolMapper.selectById(10L)).thenReturn(s);
        when(coachMapper.selectById(20L)).thenReturn(c);
        when(studentMapper.selectOne(any())).thenReturn(unenrolled);

        StudentEnrollRequest enrollReq = new StudentEnrollRequest();
        enrollReq.setSchoolId(10L);
        enrollReq.setCoachId(20L);
        enrollReq.setPhone("13900001111");
        portalService.enroll(101L, enrollReq);

        verify(hook).closeCompetingUnpaidOrders(101L, null);
    }
}
