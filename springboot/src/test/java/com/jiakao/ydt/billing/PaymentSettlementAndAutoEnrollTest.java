package com.jiakao.ydt.billing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.MockCashierConfirmRequest;
import com.jiakao.ydt.billing.dto.PaymentLaunchRequest;
import com.jiakao.ydt.billing.dto.PaymentLaunchVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.AlipaySdkPaymentGateway;
import com.jiakao.ydt.billing.gateway.LocalSandboxMockPaymentGateway;
import com.jiakao.ydt.billing.gateway.NotifyVerifyResult;
import com.jiakao.ydt.billing.gateway.PaymentCreateCommand;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.PaymentLaunchResult;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.PaymentCallbackService;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.service.StudentWithdrawalBillingHook;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentSettlementAndAutoEnrollTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-30T10:00:00Z");
    private static final String TEST_PII_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private BizTuitionOrderMapper orderMapper;
    private BizTuitionBillMapper billMapper;
    private BizPaymentTransactionMapper txMapper;
    private BizRefundRequestMapper refundMapper;
    private BizSchoolLedgerMapper ledgerMapper;
    private BizTrainingAgreementMapper agreementMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private BizEnrollmentMapper enrollmentMapper;
    private PaymentProperties paymentProperties;
    private AlipaySdkPaymentGateway alipayGateway;
    private LocalSandboxMockPaymentGateway mockGateway;
    private PaymentGatewayRouter gatewayRouter;
    private PiiCryptoService piiCryptoService;
    private ApplicationEventPublisher eventPublisher;
    private AlertNotificationService alertService;
    private StudentWithdrawalBillingHook withdrawalHook;
    private Clock clock;
    private PaymentSettlementService settlementService;
    private PaymentCallbackService callbackService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionOrder.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionBill.class);
        TableInfoHelper.initTableInfo(assistant, BizPaymentTransaction.class);
    }

    @BeforeEach
    void setUp() {
        orderMapper = mock(BizTuitionOrderMapper.class);
        billMapper = mock(BizTuitionBillMapper.class);
        txMapper = mock(BizPaymentTransactionMapper.class);
        refundMapper = mock(BizRefundRequestMapper.class);
        ledgerMapper = mock(BizSchoolLedgerMapper.class);
        agreementMapper = mock(BizTrainingAgreementMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        enrollmentMapper = mock(BizEnrollmentMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        alertService = mock(AlertNotificationService.class);
        withdrawalHook = mock(StudentWithdrawalBillingHook.class);
        clock = Clock.fixed(FIXED_NOW, SHANGHAI);

        paymentProperties = new PaymentProperties();
        paymentProperties.setProvider("mock");
        paymentProperties.setPlatformFeeRate(new BigDecimal("0.0500"));
        paymentProperties.getMock().setEnabled(true);
        paymentProperties.getMock().setSecret("mock-secret-key-32-bytes-minimum-123456");

        alipayGateway = mock(AlipaySdkPaymentGateway.class);
        mockGateway = spy(new LocalSandboxMockPaymentGateway(paymentProperties, "", txMapper, clock));
        gatewayRouter = spy(new PaymentGatewayRouter(paymentProperties, alipayGateway, mockGateway));
        piiCryptoService = new PiiCryptoService(TEST_PII_KEY, false);

        settlementService = new PaymentSettlementService(
                orderMapper, billMapper, txMapper, refundMapper, ledgerMapper, agreementMapper,
                studentMapper, userMapper, coachMapper, schoolMapper, enrollmentMapper,
                gatewayRouter, paymentProperties, null, piiCryptoService,
                eventPublisher, alertService, withdrawalHook, clock);

        callbackService = new PaymentCallbackService(
                gatewayRouter, paymentProperties, settlementService, txMapper,
                orderMapper, billMapper, schoolMapper, null, clock);
    }

    @Test
    void launchPayEnforcesLockOrderSequentialPhaseAndTimeExpireRules() {
        SecurityUser stu = new SecurityUser(101L, "stu1", "pwd", Roles.STUDENT, null, true);
        LocalDateTime now = LocalDateTime.now(clock);

        BizTuitionOrder order = buildOrder(10L, "ORD10", 1L, 101L, "PENDING_PAY", new BigDecimal("3000.00"), BigDecimal.ZERO);
        order.setExpireTime(now.plusMinutes(12)); // < 30m

        BizTuitionBill bill1 = buildBill(100L, "BIL100", 10L, 1L, 101L, 1, "首期定金", new BigDecimal("1000.00"), "UNPAID");
        BizTuitionBill bill2 = buildBill(101L, "BIL101", 10L, 1L, 101L, 2, "尾款", new BigDecimal("2000.00"), "UNPAID");

        when(billMapper.selectById(100L)).thenReturn(bill1);
        when(billMapper.selectById(101L)).thenReturn(bill2);
        when(orderMapper.selectByIdForUpdate(10L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(100L)).thenReturn(bill1);
        when(billMapper.selectByIdForUpdate(101L)).thenReturn(bill2);
        when(billMapper.selectByOrderIdAndPhase(10L, 1)).thenReturn(bill1);
        when(studentMapper.selectOne(any())).thenReturn(buildStudent(501L, 101L, null));

        // Phase 2 blocked before phase 1 PAID
        assertThatThrownBy(() -> settlementService.launchPay(stu, 101L, new PaymentLaunchRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("第 1 期");

        // Phase 1 on PENDING_PAY caps time_expire to min(now+30m, order.expireTime) = now+12m
        PaymentLaunchVO launch1 = settlementService.launchPay(stu, 100L, new PaymentLaunchRequest());
        assertThat(launch1.getExpireAt()).isEqualTo(now.plusMinutes(12));
        assertThat(bill1.getStatus()).isEqualTo("PAYING");

        InOrder lockOrder = inOrder(orderMapper, billMapper);
        lockOrder.verify(orderMapper).selectByIdForUpdate(10L);
        lockOrder.verify(billMapper).selectByIdForUpdate(100L);

        // Phase 2 on PARTIAL_PAID always uses now + 30m even if order.expireTime was earlier
        order.setStatus("PARTIAL_PAID");
        bill1.setStatus("PAID");
        order.setExpireTime(now.minusMinutes(5));
        PaymentLaunchVO launch2 = settlementService.launchPay(stu, 101L, new PaymentLaunchRequest());
        assertThat(launch2.getExpireAt()).isEqualTo(now.plusMinutes(30));

        // Expired phase 1 PENDING_PAY order closes order & bills and rejects
        BizTuitionOrder expiredOrder = buildOrder(11L, "ORD11", 1L, 101L, "PENDING_PAY", new BigDecimal("1000.00"), BigDecimal.ZERO);
        expiredOrder.setExpireTime(now.minusSeconds(1));
        BizTuitionBill expiredBill = buildBill(102L, "BIL102", 11L, 1L, 101L, 1, "全款", new BigDecimal("1000.00"), "UNPAID");
        when(billMapper.selectById(102L)).thenReturn(expiredBill);
        when(orderMapper.selectByIdForUpdate(11L)).thenReturn(expiredOrder);
        when(billMapper.selectByIdForUpdate(102L)).thenReturn(expiredBill);
        when(billMapper.selectByOrderIdForUpdate(11L)).thenReturn(List.of(expiredBill));
        when(txMapper.selectOpenByOrderIdForUpdate(11L)).thenReturn(List.of());

        assertThatThrownBy(() -> settlementService.launchPay(stu, 102L, new PaymentLaunchRequest()))
                .isInstanceOf(PaymentSettlementService.OrderExpiredException.class);
        assertThat(expiredOrder.getStatus()).isEqualTo("CLOSED");
        assertThat(expiredBill.getStatus()).isEqualTo("CLOSED");
    }

    @Test
    void confirmPaymentSucceededAutoEnrollsWritesLedgerClosesCompetingOrdersAndIsIdempotent() {
        LocalDateTime now = LocalDateTime.now(clock);
        BizTuitionOrder order = buildOrder(20L, "ORD20", 1L, 101L, "PENDING_PAY", new BigDecimal("3600.00"), BigDecimal.ZERO);
        order.setPackageName("C1 精品班");
        order.setCoachId(301L);
        order.setApplicantName("林同学");
        order.setPhone("13800138000");
        order.setEmail("lin@example.com");
        order.setPlatformFeeRate(new BigDecimal("0.0500"));
        order.setAgreementId(700L);

        BizTuitionBill bill = buildBill(200L, "BIL200", 20L, 1L, 101L, 1, "全款", new BigDecimal("3600.00"), "PAYING");
        BizPaymentTransaction tx = buildTx(900L, "PAY200", 20L, 200L, 1L, 101L, new BigDecimal("3600.00"), "WAIT_BUYER_PAY", "LOCAL_MOCK");
        BizPaymentTransaction siblingTx = buildTx(901L, "PAY200_OLD", 20L, 200L, 1L, 101L, new BigDecimal("3600.00"), "WAIT_BUYER_PAY", "LOCAL_MOCK");

        SysStudent student = buildStudent(501L, 101L, null);
        student.setIdCardNo("420100200001011234");
        student.setWithdrawStatus("WITHDRAWN");
        student.setWithdrawnAt(now.minusDays(5));

        SysUser user = new SysUser();
        user.setId(101L);
        user.setUsername("stu101");
        user.setRoleCode(Roles.STUDENT);

        SysCoach coach = new SysCoach();
        coach.setId(301L);
        coach.setSchoolId(1L);
        coach.setAuditStatus("APPROVED");

        BizTrainingAgreement agreement = new BizTrainingAgreement();
        agreement.setId(700L);
        agreement.setOrderId(20L);

        when(txMapper.selectByOutTradeNo("PAY200")).thenReturn(tx);
        when(orderMapper.selectByIdForUpdate(20L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(200L)).thenReturn(bill);
        when(txMapper.selectByOutTradeNoForUpdate("PAY200")).thenReturn(tx);
        when(txMapper.selectOpenByBillIdForUpdate(200L)).thenReturn(List.of(tx, siblingTx));
        when(billMapper.selectByOrderIdForUpdate(20L)).thenReturn(List.of(bill));
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(userMapper.selectById(101L)).thenReturn(user);
        when(coachMapper.selectById(301L)).thenReturn(coach);
        when(agreementMapper.selectById(700L)).thenReturn(agreement);
        when(ledgerMapper.selectIncomeByPaymentTxId(900L)).thenReturn(null);
        doAnswer(inv -> {
            BizEnrollment e = inv.getArgument(0);
            e.setId(888L);
            return 1;
        }).when(enrollmentMapper).insert(any(BizEnrollment.class));

        BizPaymentTransaction res = settlementService.confirmPaymentSucceeded(
                "PAY200", "GW_200", new BigDecimal("3600.00"), now, true, "{}", "MATCHED");

        // Canonical lock order verified
        InOrder lockOrder = inOrder(orderMapper, billMapper, txMapper);
        lockOrder.verify(orderMapper).selectByIdForUpdate(20L);
        lockOrder.verify(billMapper).selectByIdForUpdate(200L);
        lockOrder.verify(txMapper).selectByOutTradeNoForUpdate("PAY200");

        assertThat(res.getStatus()).isEqualTo("SUCCESS");
        assertThat(siblingTx.getStatus()).isEqualTo("CLOSED");
        assertThat(bill.getStatus()).isEqualTo("PAID");
        assertThat(order.getStatus()).isEqualTo("PAID");
        assertThat(order.getAutoEnrolled()).isEqualTo(1);
        assertThat(order.getEnrollmentId()).isEqualTo(888L);
        assertThat(agreement.getEnrollmentId()).isEqualTo(888L);
        assertThat(student.getSchoolId()).isEqualTo(1L);
        assertThat(student.getCoachId()).isEqualTo(301L);
        assertThat(student.getWithdrawStatus()).isNull();
        verify(studentMapper).update(isNull(), any(LambdaUpdateWrapper.class));
        verify(withdrawalHook).closeCompetingUnpaidOrders(101L, 20L);

        ArgumentCaptor<BizEnrollment> enrCap = ArgumentCaptor.forClass(BizEnrollment.class);
        verify(enrollmentMapper).insert(enrCap.capture());
        assertThat(enrCap.getValue().getOrderId()).isEqualTo(20L);
        assertThat(enrCap.getValue().getPackageName()).isEqualTo("C1 精品班");
        assertThat(enrCap.getValue().getStatus()).isEqualTo("APPROVED");
        assertThat(enrCap.getValue().getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(enrCap.getValue().getIdCardCipher()).startsWith("ENC:v1:");

        ArgumentCaptor<StudentCoachAssignedEvent> evCap = ArgumentCaptor.forClass(StudentCoachAssignedEvent.class);
        verify(eventPublisher).publishEvent(evCap.capture());
        assertThat(evCap.getValue().coachId()).isEqualTo(301L);

        ArgumentCaptor<BizSchoolLedger> ledgerCap = ArgumentCaptor.forClass(BizSchoolLedger.class);
        verify(ledgerMapper).insert(ledgerCap.capture());
        assertThat(ledgerCap.getValue().getEntryType()).isEqualTo("TUITION_INCOME");
        assertThat(ledgerCap.getValue().getGrossAmount()).isEqualByComparingTo("3600.00");
        assertThat(ledgerCap.getValue().getPlatformFeeAmount()).isEqualByComparingTo("180.00");
        assertThat(ledgerCap.getValue().getSchoolNetAmount()).isEqualByComparingTo("3420.00");

        // Idempotent replay does NOT duplicate enrollment or ledger
        settlementService.confirmPaymentSucceeded(
                "PAY200", "GW_200", new BigDecimal("3600.00"), now, true, "{}", "MATCHED");
        verify(enrollmentMapper, times(1)).insert(any());
        verify(ledgerMapper, times(1)).insert(any());
    }

    @Test
    void confirmPaymentAnomalyAndAmountMismatchNeverCreditOrderOrEnroll() {
        LocalDateTime now = LocalDateTime.now(clock);

        // 1. Amount mismatch
        BizTuitionOrder o1 = buildOrder(30L, "ORD30", 1L, 101L, "PENDING_PAY", new BigDecimal("1000.00"), BigDecimal.ZERO);
        BizTuitionBill b1 = buildBill(300L, "BIL300", 30L, 1L, 101L, 1, "全款", new BigDecimal("1000.00"), "PAYING");
        BizPaymentTransaction tx1 = buildTx(910L, "PAY300", 30L, 300L, 1L, 101L, new BigDecimal("1000.00"), "WAIT_BUYER_PAY", "ALIPAY_SANDBOX");
        when(txMapper.selectByOutTradeNo("PAY300")).thenReturn(tx1);
        when(orderMapper.selectByIdForUpdate(30L)).thenReturn(o1);
        when(billMapper.selectByIdForUpdate(300L)).thenReturn(b1);
        when(txMapper.selectByOutTradeNoForUpdate("PAY300")).thenReturn(tx1);

        BizPaymentTransaction mismatchRes = settlementService.confirmPaymentSucceeded(
                "PAY300", "GW300", new BigDecimal("0.01"), now, true, "{}", "MATCHED");
        assertThat(mismatchRes.getReconcileStatus()).isEqualTo("MISMATCH");
        assertThat(mismatchRes.getStatus()).isEqualTo("WAIT_BUYER_PAY");
        verify(ledgerMapper, never()).insert(any());
        verify(enrollmentMapper, never()).insert(any());

        // 2. DUPLICATE_PAID anomaly
        BizTuitionOrder o2 = buildOrder(31L, "ORD31", 1L, 101L, "PAID", new BigDecimal("1000.00"), new BigDecimal("1000.00"));
        BizTuitionBill b2 = buildBill(301L, "BIL301", 31L, 1L, 101L, 1, "全款", new BigDecimal("1000.00"), "PAID");
        BizPaymentTransaction tx2 = buildTx(911L, "PAY301_DUP", 31L, 301L, 1L, 101L, new BigDecimal("1000.00"), "WAIT_BUYER_PAY", "LOCAL_MOCK");
        when(txMapper.selectByOutTradeNo("PAY301_DUP")).thenReturn(tx2);
        when(orderMapper.selectByIdForUpdate(31L)).thenReturn(o2);
        when(billMapper.selectByIdForUpdate(301L)).thenReturn(b2);
        when(txMapper.selectByOutTradeNoForUpdate("PAY301_DUP")).thenReturn(tx2);
        when(refundMapper.countActiveByPaymentTxId(911L)).thenReturn(0L);
        when(studentMapper.selectOne(any())).thenReturn(buildStudent(501L, 101L, 1L));
        when(userMapper.selectList(any())).thenReturn(List.of());

        BizPaymentTransaction dupRes = settlementService.confirmPaymentSucceeded(
                "PAY301_DUP", "GW301", new BigDecimal("1000.00"), now, true, "{}", "MATCHED");
        assertThat(dupRes.getStatus()).isEqualTo("SUCCESS");
        assertThat(dupRes.getReconcileStatus()).isEqualTo("DUPLICATE_PAID");
        verify(ledgerMapper, never()).insert(any());
        ArgumentCaptor<BizRefundRequest> rfCap = ArgumentCaptor.forClass(BizRefundRequest.class);
        verify(refundMapper).insert(rfCap.capture());
        assertThat(rfCap.getValue().getPaymentTxId()).isEqualTo(911L);
        assertThat(rfCap.getValue().getStatus()).isEqualTo("PENDING");
        assertThat(rfCap.getValue().getRefundAmount()).isEqualByComparingTo("1000.00");

        // 3. SCHOOL_CONFLICT anomaly
        BizTuitionOrder o3 = buildOrder(32L, "ORD32", 2L, 101L, "PENDING_PAY", new BigDecimal("1000.00"), BigDecimal.ZERO);
        BizTuitionBill b3 = buildBill(302L, "BIL302", 32L, 2L, 101L, 1, "全款", new BigDecimal("1000.00"), "PAYING");
        BizPaymentTransaction tx3 = buildTx(912L, "PAY302_CONFLICT", 32L, 302L, 2L, 101L, new BigDecimal("1000.00"), "WAIT_BUYER_PAY", "LOCAL_MOCK");
        when(txMapper.selectByOutTradeNo("PAY302_CONFLICT")).thenReturn(tx3);
        when(orderMapper.selectByIdForUpdate(32L)).thenReturn(o3);
        when(billMapper.selectByIdForUpdate(302L)).thenReturn(b3);
        when(txMapper.selectByOutTradeNoForUpdate("PAY302_CONFLICT")).thenReturn(tx3);
        when(refundMapper.countActiveByPaymentTxId(912L)).thenReturn(0L);

        BizPaymentTransaction conflictRes = settlementService.confirmPaymentSucceeded(
                "PAY302_CONFLICT", "GW302", new BigDecimal("1000.00"), now, true, "{}", "MATCHED");
        assertThat(conflictRes.getReconcileStatus()).isEqualTo("SCHOOL_CONFLICT");
        assertThat(o3.getPaidAmount()).isEqualByComparingTo("0.00");
        verify(refundMapper, times(2)).insert(any());
    }

    @Test
    void alipayNotifyAndMockCashierEnforceSecurityGatesAndAuditLog() throws Exception {
        // 1. Alipay notify invalid signature -> failure
        when(alipayGateway.verifyNotify(any())).thenReturn(
                new NotifyVerifyResult(false, "PAID", "PAY_A", "GW_A", "app1", new BigDecimal("100.00"), null, "{}"));
        assertThat(callbackService.handleAlipayNotify(null, Map.of("out_trade_no", "PAY_A"))).isEqualTo("failure");

        // 2. Mock cashier blocked (403) when Alipay gateway is active
        doReturn(false).when(gatewayRouter).isMockActive();
        assertThatThrownBy(() -> callbackService.getMockCashierInfo(null, "PAY_M", new BigDecimal("100.00"), "PC_PAGE", 9999999999L, "sig"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // 3. Mock cashier blocks non-LOCAL_MOCK tx (403) even if mock is active
        doReturn(true).when(gatewayRouter).isMockActive();
        LocalDateTime now = LocalDateTime.now(clock);
        long exp = now.plusMinutes(10).atZone(SHANGHAI).toEpochSecond();
        String sig = mockGateway.signMockParams("PAY_ALI_TX", new BigDecimal("100.00"), "PC_PAGE", exp);
        BizPaymentTransaction aliTx = buildTx(950L, "PAY_ALI_TX", 40L, 400L, 1L, 101L, new BigDecimal("100.00"), "WAIT_BUYER_PAY", "ALIPAY_SANDBOX");
        when(txMapper.selectByOutTradeNo("PAY_ALI_TX")).thenReturn(aliTx);

        MockCashierConfirmRequest badProviderReq = new MockCashierConfirmRequest();
        badProviderReq.setOutTradeNo("PAY_ALI_TX");
        badProviderReq.setAmount(new BigDecimal("100.00"));
        badProviderReq.setChannel("PC_PAGE");
        badProviderReq.setExp(exp);
        badProviderReq.setSig(sig);
        badProviderReq.setResult("SUCCESS");

        assertThatThrownBy(() -> callbackService.confirmMockCashier(null, badProviderReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // 4. Mock cashier CANCEL marks tx CLOSED & keeps bill UNPAID
        BizTuitionOrder o = buildOrder(41L, "ORD41", 1L, 101L, "PENDING_PAY", new BigDecimal("500.00"), BigDecimal.ZERO);
        BizTuitionBill b = buildBill(401L, "BIL401", 41L, 1L, 101L, 1, "全款", new BigDecimal("500.00"), "PAYING");
        BizPaymentTransaction mockTx = buildTx(951L, "PAY_M_CANCEL", 41L, 401L, 1L, 101L, new BigDecimal("500.00"), "WAIT_BUYER_PAY", "LOCAL_MOCK");
        when(txMapper.selectByOutTradeNo("PAY_M_CANCEL")).thenReturn(mockTx);
        when(orderMapper.selectById(41L)).thenReturn(o);
        when(billMapper.selectById(401L)).thenReturn(b);
        when(orderMapper.selectByIdForUpdate(41L)).thenReturn(o);
        when(billMapper.selectByIdForUpdate(401L)).thenReturn(b);
        when(txMapper.selectByOutTradeNoForUpdate("PAY_M_CANCEL")).thenReturn(mockTx);
        when(txMapper.selectOpenByBillIdForUpdate(401L)).thenReturn(List.of(mockTx));

        String sigCancel = mockGateway.signMockParams("PAY_M_CANCEL", new BigDecimal("500.00"), "PC_PAGE", exp);
        MockCashierConfirmRequest cancelReq = new MockCashierConfirmRequest();
        cancelReq.setOutTradeNo("PAY_M_CANCEL");
        cancelReq.setAmount(new BigDecimal("500.00"));
        cancelReq.setChannel("PC_PAGE");
        cancelReq.setExp(exp);
        cancelReq.setSig(sigCancel);
        cancelReq.setResult("CANCEL");

        Map<String, Object> cancelOut = callbackService.confirmMockCashier(null, cancelReq);
        assertThat(cancelOut.get("txStatus")).isEqualTo("CLOSED");
        assertThat(cancelOut.get("billStatus")).isEqualTo("UNPAID");

        // 5. syncBillStatus has @AuditLog
        Method syncMethod = PaymentCallbackService.class.getDeclaredMethod("syncBillStatus", SecurityUser.class, Long.class);
        AuditLog audit = syncMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("BILLING");
    }

    @Test
    void resolveSafeReturnUrlValidatesUriSchemeHostAndDefaultPorts() {
        String fbHttps = "https://pay.example.com/app/billing";
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("https://pay.example.com:443/app/billing?ok=1", fbHttps))
                .isEqualTo("https://pay.example.com:443/app/billing?ok=1");
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("/app/billing?tab=orders", fbHttps))
                .isEqualTo("https://pay.example.com/app/billing?tab=orders");
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("https://pay.example.com.evil.com/app/billing", fbHttps))
                .isEqualTo(fbHttps);
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("http://pay.example.com/app/billing", fbHttps))
                .isEqualTo(fbHttps);
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("https://user@pay.example.com/app/billing", fbHttps))
                .isEqualTo(fbHttps);

        String fbHttp = "http://localhost:80/app/billing";
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("http://localhost/app/billing?ok=1", fbHttp))
                .isEqualTo("http://localhost/app/billing?ok=1");
        assertThat(PaymentSettlementService.resolveSafeReturnUrl("http://localhost:5173/app/billing", fbHttp))
                .isEqualTo(fbHttp);
    }

    private static BizTuitionOrder buildOrder(
            Long id, String orderNo, Long schoolId, Long studentUserId,
            String status, BigDecimal totalAmount, BigDecimal paidAmount) {
        BizTuitionOrder o = new BizTuitionOrder();
        o.setId(id);
        o.setOrderNo(orderNo);
        o.setSchoolId(schoolId);
        o.setStudentUserId(studentUserId);
        o.setStatus(status);
        o.setTotalAmount(totalAmount);
        o.setPaidAmount(paidAmount);
        o.setRefundedAmount(BigDecimal.ZERO);
        o.setAutoEnrolled(0);
        o.setPlatformFeeRate(BigDecimal.ZERO);
        return o;
    }

    private static BizTuitionBill buildBill(
            Long id, String billNo, Long orderId, Long schoolId, Long studentUserId,
            int phaseNo, String phaseTitle, BigDecimal amount, String status) {
        BizTuitionBill b = new BizTuitionBill();
        b.setId(id);
        b.setBillNo(billNo);
        b.setOrderId(orderId);
        b.setSchoolId(schoolId);
        b.setStudentUserId(studentUserId);
        b.setPhaseNo(phaseNo);
        b.setPhaseTitle(phaseTitle);
        b.setAmount(amount);
        b.setPaidAmount(BigDecimal.ZERO);
        b.setRefundedAmount(BigDecimal.ZERO);
        b.setStatus(status);
        return b;
    }

    private static BizPaymentTransaction buildTx(
            Long id, String outTradeNo, Long orderId, Long billId,
            Long schoolId, Long studentUserId, BigDecimal amount, String status, String provider) {
        BizPaymentTransaction t = new BizPaymentTransaction();
        t.setId(id);
        t.setOutTradeNo(outTradeNo);
        t.setOrderId(orderId);
        t.setBillId(billId);
        t.setSchoolId(schoolId);
        t.setStudentUserId(studentUserId);
        t.setAmount(amount);
        t.setStatus(status);
        t.setProvider(provider);
        t.setChannel("PC_PAGE");
        return t;
    }

    private static SysStudent buildStudent(Long id, Long userId, Long schoolId) {
        SysStudent s = new SysStudent();
        s.setId(id);
        s.setUserId(userId);
        s.setSchoolId(schoolId);
        return s;
    }
}
