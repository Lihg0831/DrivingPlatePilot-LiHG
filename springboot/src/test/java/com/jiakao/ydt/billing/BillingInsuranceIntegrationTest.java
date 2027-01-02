package com.jiakao.ydt.billing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.RefundReviewRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderCreateRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.event.TuitionOrderRefundedEvent;
import com.jiakao.ydt.billing.gateway.AlipaySdkPaymentGateway;
import com.jiakao.ydt.billing.gateway.LocalSandboxMockPaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.RefundExecResult;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.billing.service.RefundService;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.billing.service.TuitionOrderService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingInsuranceIntegrationTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T06:00:00Z");

    @TempDir
    Path tempDir;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionOrder.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionBill.class);
        TableInfoHelper.initTableInfo(assistant, BizSchoolLedger.class);
    }

    @Test
    void insurancePremiumAddsToPhase1BillExcludesFromSchoolLedgerAndPublishesPaidAndRefundEvents() {
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        BizSchoolLedgerMapper ledgerMapper = mock(BizSchoolLedgerMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        BizTrainingAgreementMapper agreementMapper = mock(BizTrainingAgreementMapper.class);
        BizAgreementTemplateMapper templateMapper = mock(BizAgreementTemplateMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);

        ObjectMapper objectMapper = new ObjectMapper();
        PaymentProperties props = new PaymentProperties();
        props.setPlatformFeeRate(new BigDecimal("0.0500"));
        Clock clock = Clock.fixed(FIXED_NOW, SHANGHAI);

        StorageProperties sp = new StorageProperties();
        sp.setLocalRoot(tempDir.toString());
        LocalDiskObjectStorageService disk = new LocalDiskObjectStorageService(tempDir.toString());

        TrainingPackageService packageService = new TrainingPackageService(
                packageMapper, schoolMapper, templateMapper, objectMapper);
        TrainingAgreementService agreementService = new TrainingAgreementService(
                templateMapper, agreementMapper, schoolMapper, mediaFileMapper,
                disk, sp, PiiCryptoService.noKeyFallback(), objectMapper, clock);
        TuitionOrderService orderService = new TuitionOrderService(
                orderMapper, billMapper, txMapper, packageMapper, agreementMapper,
                schoolMapper, studentMapper, coachMapper, userMapper,
                packageService, agreementService, props, clock);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("启航驾校");
        school.setStatus(1);
        school.setAuditStatus("APPROVED");
        when(schoolMapper.selectById(1L)).thenReturn(school);

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(10L);
        pkg.setSchoolId(1L);
        pkg.setPackageCode("C1-INS");
        pkg.setName("C1 经济分期班");
        pkg.setLicenseType("C1");
        pkg.setTrainingMode("STANDARD");
        pkg.setPrice(new BigDecimal("3000.00"));
        pkg.setAllowInstallment(1);
        pkg.setInstallmentPlanJson("[{\"phaseNo\":1,\"title\":\"首期\",\"ratio\":0.5,\"dueDays\":0},{\"phaseNo\":2,\"title\":\"尾款\",\"ratio\":0.5,\"dueDays\":30}]");
        pkg.setInsuranceOptional(1);
        pkg.setInsurancePremiumCents(9900);
        pkg.setInsuranceCoverageCents(50000);
        pkg.setStatus("ACTIVE");
        pkg.setDeleted(0);
        when(packageMapper.selectById(10L)).thenReturn(pkg);

        SysStudent st = new SysStudent();
        st.setId(77L);
        st.setUserId(88L);
        st.setSchoolId(1L);
        when(studentMapper.selectOne(any())).thenReturn(st);

        AtomicLong idGen = new AtomicLong(100);
        doAnswer(inv -> {
            BizTuitionOrder o = inv.getArgument(0);
            o.setId(idGen.incrementAndGet());
            return 1;
        }).when(orderMapper).insert(any(BizTuitionOrder.class));
        List<BizTuitionBill> insertedBills = new ArrayList<>();
        doAnswer(inv -> {
            BizTuitionBill b = inv.getArgument(0);
            b.setId(idGen.incrementAndGet());
            insertedBills.add(b);
            return 1;
        }).when(billMapper).insert(any(BizTuitionBill.class));

        SecurityUser studentActor = new SecurityUser(88L, "stu88", "", Roles.STUDENT, 1L, true);
        TuitionOrderCreateRequest req = new TuitionOrderCreateRequest();
        req.setPackageId(10L);
        req.setApplicantName("王同学");
        req.setPhone("13800138000");
        req.setPaymentMode("INSTALLMENT");
        req.setAgreedToTerms(true);
        req.setInsuranceSelected(true);

        TuitionOrderVO created = orderService.createOrder(studentActor, req, "127.0.0.1");
        assertThat(created.getInsuranceSelected()).isEqualTo(1);
        assertThat(created.getInsurancePolicyId()).isNull(); // NOT issued before payment
        assertThat(created.getTotalAmount()).isEqualByComparingTo("3099.00");
        assertThat(insertedBills).hasSize(2);
        assertThat(insertedBills.get(0).getAmount()).isEqualByComparingTo("1599.00"); // 1500 tuition + 99 insurance
        assertThat(insertedBills.get(1).getAmount()).isEqualByComparingTo("1500.00");

        // Now settle Phase 1 bill (1599.00): BizSchoolLedger must receive ONLY 1500.00 tuition gross (99.00 excluded)!
        BizTuitionOrder order = new BizTuitionOrder();
        order.setId(created.getId());
        order.setOrderNo(created.getOrderNo());
        order.setSchoolId(1L);
        order.setPackageId(10L);
        order.setPackageName(pkg.getName());
        order.setLicenseType("C1");
        order.setStudentUserId(88L);
        order.setStudentId(77L);
        order.setTotalAmount(new BigDecimal("3099.00"));
        order.setPaidAmount(BigDecimal.ZERO);
        order.setRefundedAmount(BigDecimal.ZERO);
        order.setPlatformFeeRate(new BigDecimal("0.0500"));
        order.setStatus("PENDING_PAY");
        order.setAutoEnrolled(1);
        order.setInsuranceSelected(1);

        BizTuitionBill bill1 = insertedBills.get(0);
        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setId(500L);
        tx.setOutTradeNo("PAY500");
        tx.setOrderId(order.getId());
        tx.setBillId(bill1.getId());
        tx.setSchoolId(1L);
        tx.setStudentUserId(88L);
        tx.setProvider("LOCAL_MOCK");
        tx.setAmount(new BigDecimal("1599.00"));
        tx.setStatus("WAIT_BUYER_PAY");

        when(txMapper.selectByOutTradeNo("PAY500")).thenReturn(tx);
        when(txMapper.selectByOutTradeNoForUpdate("PAY500")).thenReturn(tx);
        when(orderMapper.selectByIdForUpdate(order.getId())).thenReturn(order);
        when(billMapper.selectByIdForUpdate(bill1.getId())).thenReturn(bill1);
        when(billMapper.selectByOrderIdForUpdate(order.getId())).thenReturn(insertedBills);

        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        AlipaySdkPaymentGateway alipayGw = mock(AlipaySdkPaymentGateway.class);
        LocalSandboxMockPaymentGateway mockGw = mock(LocalSandboxMockPaymentGateway.class);
        PaymentGatewayRouter router = new PaymentGatewayRouter(props, alipayGw, mockGw);

        PaymentSettlementService settlementService = new PaymentSettlementService(
                orderMapper, billMapper, txMapper, refundMapper, ledgerMapper, agreementMapper,
                studentMapper, userMapper, coachMapper, schoolMapper, enrollmentMapper,
                router, props, null, PiiCryptoService.noKeyFallback(), publisher,
                mock(AlertNotificationService.class), null, packageMapper, clock);

        settlementService.confirmPaymentSucceeded(
                "PAY500", "GW500", new BigDecimal("1599.00"), LocalDateTime.now(clock), true, "{}", "MATCHED");

        ArgumentCaptor<BizSchoolLedger> ledgerCap = ArgumentCaptor.forClass(BizSchoolLedger.class);
        verify(ledgerMapper).insert(ledgerCap.capture());
        BizSchoolLedger income = ledgerCap.getValue();
        // 1599.00 - 99.00 = 1500.00 tuition gross; 5% fee = 75.00; school_net = 1425.00
        assertThat(income.getGrossAmount()).isEqualByComparingTo("1500.00");
        assertThat(income.getPlatformFeeAmount()).isEqualByComparingTo("75.00");
        assertThat(income.getSchoolNetAmount()).isEqualByComparingTo("1425.00");

        ArgumentCaptor<Object> eventCap = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(eventCap.capture());
        assertThat(eventCap.getValue()).isInstanceOf(TuitionOrderPaidEvent.class);
        TuitionOrderPaidEvent paidEvt = (TuitionOrderPaidEvent) eventCap.getValue();
        assertThat(paidEvt.insuranceSelected()).isEqualTo(1);
        assertThat(paidEvt.insurancePremiumYuan()).isEqualByComparingTo("99.00");

        // Full refund publishes TuitionOrderRefundedEvent
        BizRefundRequest refund = new BizRefundRequest();
        refund.setId(700L);
        refund.setRefundNo("RF700");
        refund.setOrderId(order.getId());
        refund.setBillId(bill1.getId());
        refund.setPaymentTxId(500L);
        refund.setSchoolId(1L);
        refund.setStudentUserId(88L);
        refund.setRefundAmount(new BigDecimal("1599.00"));
        refund.setStatus("PENDING");

        order.setPaidAmount(new BigDecimal("1599.00"));
        bill1.setPaidAmount(new BigDecimal("1599.00"));
        bill1.setStatus("PAID");

        when(refundMapper.selectById(700L)).thenReturn(refund);
        when(refundMapper.selectByIdForUpdate(700L)).thenReturn(refund);
        when(txMapper.selectByIdForUpdate(500L)).thenReturn(tx);
        when(ledgerMapper.selectIncomeByPaymentTxId(500L)).thenReturn(income);
        when(mockGw.refund(any())).thenReturn(new RefundExecResult(true, "GW_RF_700", "Y", null));

        RefundService refundService = new RefundService(
                refundMapper, orderMapper, billMapper, txMapper, ledgerMapper, router,
                schoolMapper, userMapper, mock(AlertNotificationService.class), publisher, clock);
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        RefundReviewRequest revReq = new RefundReviewRequest();
        revReq.setDecision("APPROVE");
        refundService.reviewRefund(admin, 700L, revReq);

        ArgumentCaptor<Object> refundEvtCap = ArgumentCaptor.forClass(Object.class);
        verify(publisher, org.mockito.Mockito.atLeastOnce()).publishEvent(refundEvtCap.capture());
        assertThat(refundEvtCap.getAllValues())
                .anySatisfy(e -> assertThat(e).isInstanceOf(TuitionOrderRefundedEvent.class));
    }
}
