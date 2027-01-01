package com.jiakao.ydt.billing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.controller.PaymentController;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.LedgerSettleRequest;
import com.jiakao.ydt.billing.dto.MockCashierConfirmRequest;
import com.jiakao.ydt.billing.dto.PaymentLaunchRequest;
import com.jiakao.ydt.billing.dto.RefundCreateRequest;
import com.jiakao.ydt.billing.dto.RefundReviewRequest;
import com.jiakao.ydt.billing.dto.TrainingPackageSaveRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderCreateRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderVO;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.AlipaySdkPaymentGateway;
import com.jiakao.ydt.billing.gateway.LocalSandboxMockPaymentGateway;
import com.jiakao.ydt.billing.gateway.NotifyVerifyResult;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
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
import com.jiakao.ydt.billing.service.PaymentCallbackService;
import com.jiakao.ydt.billing.service.PaymentReconcileService;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.billing.service.RefundService;
import com.jiakao.ydt.billing.service.SchoolLedgerService;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.billing.service.TuitionOrderService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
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
import com.jiakao.ydt.service.StudentWithdrawalBillingHook;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Gate 2 Empirical Challenger regression tests for Package 3:
 * cross-school & cross-student IDOR, odd-price installment rounding & phase boundaries,
 * double out_trade_no & post-cancel/closed settlement anomalies, refund/ledger math boundaries,
 * and Alipay notify / MockCashier security gates.
 */
class Pkg3EdgeCaseChallengerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-30T10:00:00Z");

    @TempDir
    Path tempDir;

    private BizTrainingPackageMapper pkgMapper;
    private BizAgreementTemplateMapper tplMapper;
    private BizTrainingAgreementMapper agrMapper;
    private BizTuitionOrderMapper orderMapper;
    private BizTuitionBillMapper billMapper;
    private BizPaymentTransactionMapper txMapper;
    private BizRefundRequestMapper refundMapper;
    private BizSchoolLedgerMapper ledgerMapper;
    private SysSchoolMapper schoolMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private SysMediaFileMapper mediaMapper;
    private BizEnrollmentMapper enrollmentMapper;
    private PaymentProperties paymentProperties;
    private AlipaySdkPaymentGateway alipayGateway;
    private LocalSandboxMockPaymentGateway mockGateway;
    private PaymentGatewayRouter gatewayRouter;
    private TrainingPackageService packageService;
    private TrainingAgreementService agreementService;
    private TuitionOrderService orderService;
    private PaymentSettlementService settlementService;
    private PaymentCallbackService callbackService;
    private RefundService refundService;
    private SchoolLedgerService ledgerService;
    private Clock clock;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizTrainingPackage.class);
        TableInfoHelper.initTableInfo(assistant, BizAgreementTemplate.class);
        TableInfoHelper.initTableInfo(assistant, BizTrainingAgreement.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionOrder.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionBill.class);
        TableInfoHelper.initTableInfo(assistant, BizPaymentTransaction.class);
        TableInfoHelper.initTableInfo(assistant, BizRefundRequest.class);
        TableInfoHelper.initTableInfo(assistant, BizSchoolLedger.class);
    }

    @BeforeEach
    void setUp() {
        pkgMapper = mock(BizTrainingPackageMapper.class);
        tplMapper = mock(BizAgreementTemplateMapper.class);
        agrMapper = mock(BizTrainingAgreementMapper.class);
        orderMapper = mock(BizTuitionOrderMapper.class);
        billMapper = mock(BizTuitionBillMapper.class);
        txMapper = mock(BizPaymentTransactionMapper.class);
        refundMapper = mock(BizRefundRequestMapper.class);
        ledgerMapper = mock(BizSchoolLedgerMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        mediaMapper = mock(SysMediaFileMapper.class);
        enrollmentMapper = mock(BizEnrollmentMapper.class);

        clock = Clock.fixed(FIXED_NOW, SHANGHAI);
        paymentProperties = new PaymentProperties();
        paymentProperties.setProvider("mock");
        paymentProperties.setPlatformFeeRate(new BigDecimal("0.0500"));
        paymentProperties.setOrderExpireMinutes(30);
        paymentProperties.getMock().setEnabled(true);
        paymentProperties.getMock().setSecret("challenger-mock-secret-32-bytes-key-0123");

        alipayGateway = mock(AlipaySdkPaymentGateway.class);
        mockGateway = spy(new LocalSandboxMockPaymentGateway(paymentProperties, "", txMapper, clock));
        gatewayRouter = spy(new PaymentGatewayRouter(paymentProperties, alipayGateway, mockGateway));

        ObjectMapper objectMapper = new ObjectMapper();
        packageService = new TrainingPackageService(pkgMapper, schoolMapper, tplMapper, objectMapper);
        agreementService = new TrainingAgreementService(
                tplMapper, agrMapper, schoolMapper, mediaMapper,
                new LocalDiskObjectStorageService(tempDir.toString()),
                new StorageProperties(), PiiCryptoService.noKeyFallback(), objectMapper, clock);
        orderService = new TuitionOrderService(
                orderMapper, billMapper, txMapper, pkgMapper, agrMapper,
                schoolMapper, studentMapper, coachMapper, userMapper,
                packageService, agreementService, paymentProperties, clock);
        settlementService = new PaymentSettlementService(
                orderMapper, billMapper, txMapper, refundMapper, ledgerMapper, agrMapper,
                studentMapper, userMapper, coachMapper, schoolMapper, enrollmentMapper,
                gatewayRouter, paymentProperties, null, PiiCryptoService.noKeyFallback(),
                mock(ApplicationEventPublisher.class), mock(AlertNotificationService.class),
                mock(StudentWithdrawalBillingHook.class), clock);
        callbackService = new PaymentCallbackService(
                gatewayRouter, paymentProperties, settlementService, txMapper,
                orderMapper, billMapper, schoolMapper, null, clock);
        refundService = new RefundService(
                refundMapper, orderMapper, billMapper, txMapper, ledgerMapper,
                gatewayRouter, schoolMapper, userMapper, mock(AlertNotificationService.class), clock);
        ledgerService = new SchoolLedgerService(
                ledgerMapper, orderMapper, billMapper, schoolMapper, clock);
    }

    @Test
    void crossSchoolIdorBlockedAcrossPackagesTemplatesOrdersAgreementsRefundsAndLedger() {
        SecurityUser schoolA = new SecurityUser(1001L, "schoolA", "", Roles.SCHOOL, 1L, true);

        SysSchool sch1 = approvedSchool(1L, "驾校A");
        when(schoolMapper.selectById(1L)).thenReturn(sch1);

        // School B's package (schoolId=2)
        BizTrainingPackage pkgB = new BizTrainingPackage();
        pkgB.setId(20L);
        pkgB.setSchoolId(2L);
        pkgB.setPackageCode("B_STD");
        pkgB.setName("驾校B标准班");
        pkgB.setPrice(new BigDecimal("3000.00"));
        pkgB.setStatus("ACTIVE");
        pkgB.setDeleted(0);
        when(pkgMapper.selectById(20L)).thenReturn(pkgB);

        TrainingPackageSaveRequest pkgEditReq = new TrainingPackageSaveRequest();
        pkgEditReq.setPackageCode("B_STD");
        pkgEditReq.setName("篡改");
        pkgEditReq.setPrice(new BigDecimal("1.00"));

        assertThatThrownBy(() -> packageService.updatePackage(schoolA, 20L, pkgEditReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> packageService.updatePackageStatus(schoolA, 20L, "INACTIVE"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> packageService.deletePackage(schoolA, 20L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot bind School B's agreement template to School A's package
        BizAgreementTemplate tplB = new BizAgreementTemplate();
        tplB.setId(30L);
        tplB.setSchoolId(2L);
        tplB.setTitle("驾校B模板");
        tplB.setVersion("v1");
        tplB.setContentHtml("<p>B</p>");
        when(tplMapper.selectById(30L)).thenReturn(tplB);

        TrainingPackageSaveRequest bindForeignTplReq = new TrainingPackageSaveRequest();
        bindForeignTplReq.setPackageCode("A_NEW");
        bindForeignTplReq.setName("驾校A班型");
        bindForeignTplReq.setPrice(new BigDecimal("3200.00"));
        bindForeignTplReq.setAgreementTemplateId(30L);
        when(pkgMapper.selectCount(any())).thenReturn(0L);
        assertThatThrownBy(() -> packageService.createPackage(schoolA, bindForeignTplReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot edit School B's template or platform default template (schoolId=0)
        com.jiakao.ydt.billing.dto.AgreementTemplateSaveRequest tplSaveReq =
                new com.jiakao.ydt.billing.dto.AgreementTemplateSaveRequest();
        tplSaveReq.setTitle("篡改协议");
        tplSaveReq.setVersion("v9");
        tplSaveReq.setContentHtml("<p>tampered</p>");
        assertThatThrownBy(() -> agreementService.updateTemplate(schoolA, 30L, tplSaveReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        BizAgreementTemplate platformTpl = new BizAgreementTemplate();
        platformTpl.setId(31L);
        platformTpl.setSchoolId(0L);
        when(tplMapper.selectById(31L)).thenReturn(platformTpl);
        assertThatThrownBy(() -> agreementService.updateTemplate(schoolA, 31L, tplSaveReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot view or download School B's signed agreement
        BizTrainingAgreement agrB = new BizTrainingAgreement();
        agrB.setId(40L);
        agrB.setAgreementNo("AGRB40");
        agrB.setSchoolId(2L);
        agrB.setStudentUserId(2002L);
        agrB.setContentHtml("<p>B</p>");
        when(agrMapper.selectById(40L)).thenReturn(agrB);
        assertThatThrownBy(() -> agreementService.getAgreement(schoolA, 40L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> agreementService.downloadArchive(schoolA, 40L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot view School B's order or sync School B's bill
        BizTuitionOrder orderB = buildOrder(50L, "ORD_B50", 2L, 2002L, "PENDING_PAY", new BigDecimal("3000.00"), BigDecimal.ZERO);
        BizTuitionBill billB = buildBill(500L, "BIL_B500", 50L, 2L, 2002L, 1, "全款", new BigDecimal("3000.00"), "PAYING");
        when(orderMapper.selectById(50L)).thenReturn(orderB);
        when(billMapper.selectById(500L)).thenReturn(billB);
        assertThatThrownBy(() -> orderService.getOrderDetail(schoolA, 50L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> callbackService.syncBillStatus(schoolA, 500L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot retry School B's failed refund
        BizRefundRequest rfB = new BizRefundRequest();
        rfB.setId(60L);
        rfB.setOrderId(50L);
        rfB.setBillId(500L);
        rfB.setSchoolId(2L);
        rfB.setStudentUserId(2002L);
        rfB.setStatus("FAILED");
        when(refundMapper.selectById(60L)).thenReturn(rfB);
        when(orderMapper.selectByIdForUpdate(50L)).thenReturn(orderB);
        when(billMapper.selectByIdForUpdate(500L)).thenReturn(billB);
        when(refundMapper.selectByIdForUpdate(60L)).thenReturn(rfB);
        assertThatThrownBy(() -> refundService.retryRefund(schoolA, 60L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // School A cannot list School B's ledger entries
        assertThatThrownBy(() -> ledgerService.listEntries(schoolA, 2L, null, null, 1, 10))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
    }

    @Test
    void crossStudentIdorBlockedAcrossOrdersBillsAgreementsAndRefunds() {
        SecurityUser studentB = new SecurityUser(2002L, "stuB", "", Roles.STUDENT, null, true);

        BizTuitionOrder orderA = buildOrder(51L, "ORD_A51", 1L, 2001L, "PAID", new BigDecimal("3000.00"), new BigDecimal("3000.00"));
        BizTuitionBill billA = buildBill(510L, "BIL_A510", 51L, 1L, 2001L, 1, "全款", new BigDecimal("3000.00"), "PAID");
        billA.setPaidAmount(new BigDecimal("3000.00"));

        when(orderMapper.selectById(51L)).thenReturn(orderA);
        when(billMapper.selectById(510L)).thenReturn(billA);
        when(orderMapper.selectByIdForUpdate(51L)).thenReturn(orderA);
        when(billMapper.selectByIdForUpdate(510L)).thenReturn(billA);

        assertThatThrownBy(() -> orderService.getOrderDetail(studentB, 51L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> settlementService.launchPay(studentB, 510L, new PaymentLaunchRequest()))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> callbackService.syncBillStatus(studentB, 510L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        RefundCreateRequest rfCreate = new RefundCreateRequest();
        rfCreate.setBillId(510L);
        rfCreate.setRefundAmount(new BigDecimal("100.00"));
        rfCreate.setReason("越权退费测试");
        assertThatThrownBy(() -> refundService.createRefund(studentB, rfCreate))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        BizRefundRequest rfA = new BizRefundRequest();
        rfA.setId(61L);
        rfA.setOrderId(51L);
        rfA.setBillId(510L);
        rfA.setSchoolId(1L);
        rfA.setStudentUserId(2001L);
        rfA.setStatus("PENDING");
        when(refundMapper.selectById(61L)).thenReturn(rfA);
        when(refundMapper.selectByIdForUpdate(61L)).thenReturn(rfA);
        assertThatThrownBy(() -> refundService.cancelRefund(studentB, 61L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        BizTrainingAgreement agrA = new BizTrainingAgreement();
        agrA.setId(41L);
        agrA.setAgreementNo("AGRA41");
        agrA.setSchoolId(1L);
        agrA.setStudentUserId(2001L);
        agrA.setContentHtml("<p>A</p>");
        when(agrMapper.selectById(41L)).thenReturn(agrA);
        assertThatThrownBy(() -> agreementService.downloadArchive(studentB, 41L))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
    }

    @Test
    void oddPrice3333Point33ThreePhaseInstallmentRoundingAndOrderPhaseBoundaries() {
        List<InstallmentPhaseConfig> plan303040 = List.of(
                new InstallmentPhaseConfig(1, "首期定金", new BigDecimal("0.30"), 0),
                new InstallmentPhaseConfig(2, "中期款", new BigDecimal("0.30"), 15),
                new InstallmentPhaseConfig(3, "尾款", new BigDecimal("0.40"), 30));
        List<BigDecimal> split303040 = packageService.computeInstallmentAmounts(new BigDecimal("3333.33"), plan303040);
        assertThat(split303040).containsExactly(
                new BigDecimal("999.99"),
                new BigDecimal("999.99"),
                new BigDecimal("1333.35"));
        assertThat(split303040.stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("3333.33");

        List<InstallmentPhaseConfig> planThirds = List.of(
                new InstallmentPhaseConfig(1, "第一期", new BigDecimal("0.3333"), 0),
                new InstallmentPhaseConfig(2, "第二期", new BigDecimal("0.3333"), 15),
                new InstallmentPhaseConfig(3, "第三期", new BigDecimal("0.3334"), 30));
        List<BigDecimal> splitThirds = packageService.computeInstallmentAmounts(new BigDecimal("3333.33"), planThirds);
        assertThat(splitThirds).containsExactly(
                new BigDecimal("1110.99"),
                new BigDecimal("1110.99"),
                new BigDecimal("1111.35"));
        assertThat(splitThirds.stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("3333.33");

        // End-to-end order creation with 3333.33 30/30/40
        AtomicLong seq = new AtomicLong(1000);
        doAnswer(inv -> { ((BizTuitionOrder) inv.getArgument(0)).setId(seq.incrementAndGet()); return 1; })
                .when(orderMapper).insert(any(BizTuitionOrder.class));
        doAnswer(inv -> { ((BizTuitionBill) inv.getArgument(0)).setId(seq.incrementAndGet()); return 1; })
                .when(billMapper).insert(any(BizTuitionBill.class));
        doAnswer(inv -> { ((BizTrainingAgreement) inv.getArgument(0)).setId(seq.incrementAndGet()); return 1; })
                .when(agrMapper).insert(any(BizTrainingAgreement.class));
        doAnswer(inv -> { ((com.jiakao.ydt.entity.SysMediaFile) inv.getArgument(0)).setId(seq.incrementAndGet()); return 1; })
                .when(mediaMapper).insert(any(com.jiakao.ydt.entity.SysMediaFile.class));

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(70L);
        pkg.setSchoolId(1L);
        pkg.setPackageCode("C1_3P");
        pkg.setName("C1 三期班");
        pkg.setLicenseType("C1");
        pkg.setTrainingMode("STANDARD");
        pkg.setPrice(new BigDecimal("3333.33"));
        pkg.setAllowInstallment(1);
        pkg.setInstallmentPlanJson("[{\"phaseNo\":1,\"title\":\"首期\",\"ratio\":0.30,\"dueDays\":0},"
                + "{\"phaseNo\":2,\"title\":\"中期\",\"ratio\":0.30,\"dueDays\":15},"
                + "{\"phaseNo\":3,\"title\":\"尾款\",\"ratio\":0.40,\"dueDays\":30}]");
        pkg.setStatus("ACTIVE");
        pkg.setDeleted(0);
        when(pkgMapper.selectById(70L)).thenReturn(pkg);
        when(schoolMapper.selectById(1L)).thenReturn(approvedSchool(1L, "驾校A"));

        SecurityUser stu = new SecurityUser(2001L, "stuA", "", Roles.STUDENT, null, true);
        TuitionOrderCreateRequest req = new TuitionOrderCreateRequest();
        req.setPackageId(70L);
        req.setApplicantName("李明");
        req.setPhone("13800138000");
        req.setPaymentMode("INSTALLMENT");
        req.setAgreedToTerms(true);

        TuitionOrderVO vo = orderService.createOrder(stu, req, "198.51.100.1");
        assertThat(vo.getBills()).hasSize(3);
        assertThat(vo.getBills().get(0).getAmount()).isEqualByComparingTo("999.99");
        assertThat(vo.getBills().get(1).getAmount()).isEqualByComparingTo("999.99");
        assertThat(vo.getBills().get(2).getAmount()).isEqualByComparingTo("1333.35");

        // Phase 3 blocked when Phase 2 is UNPAID even if Phase 1 is PAID
        BizTuitionOrder ord = buildOrder(80L, "ORD80", 1L, 2001L, "PARTIAL_PAID", new BigDecimal("3333.33"), new BigDecimal("999.99"));
        BizTuitionBill b2 = buildBill(802L, "BIL802", 80L, 1L, 2001L, 2, "中期", new BigDecimal("999.99"), "UNPAID");
        BizTuitionBill b3 = buildBill(803L, "BIL803", 80L, 1L, 2001L, 3, "尾款", new BigDecimal("1333.35"), "UNPAID");
        when(billMapper.selectById(803L)).thenReturn(b3);
        when(orderMapper.selectByIdForUpdate(80L)).thenReturn(ord);
        when(billMapper.selectByIdForUpdate(803L)).thenReturn(b3);
        when(billMapper.selectByOrderIdAndPhase(80L, 2)).thenReturn(b2);
        assertThatThrownBy(() -> settlementService.launchPay(stu, 803L, new PaymentLaunchRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("第 2 期");

        // Cannot cancel order after Phase 1 is paid
        assertThatThrownBy(() -> orderService.cancelOrder(stu, 80L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void twoOutTradeNosOnSameBillLateCallbackTriggersDuplicatePaidAndAnomalyRefundSkipsLedgerDeduct() {
        LocalDateTime now = LocalDateTime.now(clock);
        SecurityUser stu = new SecurityUser(2001L, "stuA", "", Roles.STUDENT, null, true);
        SecurityUser schoolA = new SecurityUser(1001L, "schA", "", Roles.SCHOOL, 1L, true);

        BizTuitionOrder order = buildOrder(90L, "ORD90", 1L, 2001L, "PENDING_PAY", new BigDecimal("1000.00"), BigDecimal.ZERO);
        order.setExpireTime(now.plusMinutes(25));
        order.setPackageName("C1 极速班");
        BizTuitionBill bill = buildBill(900L, "BIL900", 90L, 1L, 2001L, 1, "全款", new BigDecimal("1000.00"), "UNPAID");

        when(billMapper.selectById(900L)).thenReturn(bill);
        when(orderMapper.selectByIdForUpdate(90L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(900L)).thenReturn(bill);
        SysStudent st = new SysStudent();
        st.setId(500L);
        st.setUserId(2001L);
        st.setSchoolId(null);
        when(studentMapper.selectOne(any())).thenReturn(st);

        java.util.Map<String, BizPaymentTransaction> txByNo = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.Map<Long, BizPaymentTransaction> txById = new java.util.concurrent.ConcurrentHashMap<>();
        AtomicLong txSeq = new AtomicLong(9000);
        doAnswer(inv -> {
            BizPaymentTransaction t = inv.getArgument(0);
            t.setId(txSeq.incrementAndGet());
            txByNo.put(t.getOutTradeNo(), t);
            txById.put(t.getId(), t);
            return 1;
        }).when(txMapper).insert(any(BizPaymentTransaction.class));

        // Launch two different out_trade_nos on the same bill_id while PAYING
        String out1 = settlementService.launchPay(stu, 900L, new PaymentLaunchRequest()).getOutTradeNo();
        String out2 = settlementService.launchPay(stu, 900L, new PaymentLaunchRequest()).getOutTradeNo();
        assertThat(out1).isNotEqualTo(out2);
        BizPaymentTransaction tx1 = txByNo.get(out1);
        BizPaymentTransaction tx2 = txByNo.get(out2);

        when(txMapper.selectByOutTradeNo(out1)).thenReturn(tx1);
        when(txMapper.selectByOutTradeNoForUpdate(out1)).thenReturn(tx1);
        when(txMapper.selectByOutTradeNo(out2)).thenReturn(tx2);
        when(txMapper.selectByOutTradeNoForUpdate(out2)).thenReturn(tx2);
        when(txMapper.selectOpenByBillIdForUpdate(900L)).thenReturn(List.of(tx1, tx2));
        when(billMapper.selectByOrderIdForUpdate(90L)).thenReturn(List.of(bill));

        SysUser user = new SysUser();
        user.setId(2001L);
        user.setUsername("stuA");
        user.setRoleCode(Roles.STUDENT);
        when(userMapper.selectById(2001L)).thenReturn(user);
        doAnswer(inv -> { ((BizEnrollment) inv.getArgument(0)).setId(777L); return 1; })
                .when(enrollmentMapper).insert(any(BizEnrollment.class));

        // First payment succeeds: closes tx2, credits order once, auto-enrolls
        settlementService.confirmPaymentSucceeded(out1, "GW_1", new BigDecimal("1000.00"), now, true, "{}", "MATCHED");
        assertThat(tx1.getStatus()).isEqualTo("SUCCESS");
        assertThat(tx2.getStatus()).isEqualTo("CLOSED");
        assertThat(bill.getStatus()).isEqualTo("PAID");
        assertThat(order.getPaidAmount()).isEqualByComparingTo("1000.00");
        verify(ledgerMapper, times(1)).insert(any());

        // Second out_trade_no callback arrives late -> DUPLICATE_PAID anomaly refund, NO extra credit/ledger
        when(refundMapper.countActiveByPaymentTxId(tx2.getId())).thenReturn(0L);
        AtomicLong rfSeq = new AtomicLong(6000);
        final BizRefundRequest[] createdAnomalyRefund = new BizRefundRequest[1];
        doAnswer(inv -> {
            BizRefundRequest r = inv.getArgument(0);
            r.setId(rfSeq.incrementAndGet());
            createdAnomalyRefund[0] = r;
            return 1;
        }).when(refundMapper).insert(any(BizRefundRequest.class));

        BizPaymentTransaction lateTx2 = settlementService.confirmPaymentSucceeded(
                out2, "GW_2", new BigDecimal("1000.00"), now, true, "{}", "MATCHED");
        assertThat(lateTx2.getStatus()).isEqualTo("SUCCESS");
        assertThat(lateTx2.getReconcileStatus()).isEqualTo("DUPLICATE_PAID");
        assertThat(order.getPaidAmount()).isEqualByComparingTo("1000.00");
        verify(ledgerMapper, times(1)).insert(any());
        assertThat(createdAnomalyRefund[0]).isNotNull();
        assertThat(createdAnomalyRefund[0].getPaymentTxId()).isEqualTo(tx2.getId());

        // Replay of tx2 does NOT duplicate refund request
        settlementService.confirmPaymentSucceeded(out2, "GW_2", new BigDecimal("1000.00"), now, true, "{}", "MATCHED");
        verify(refundMapper, times(1)).insert(any());

        // Approving anomaly refund refunds via gateway WITHOUT deducting bill.refundedAmount or writing REFUND_DEDUCT ledger
        BizRefundRequest anomalyRf = createdAnomalyRefund[0];
        when(refundMapper.selectById(anomalyRf.getId())).thenReturn(anomalyRf);
        when(refundMapper.selectByIdForUpdate(anomalyRf.getId())).thenReturn(anomalyRf);
        when(txMapper.selectByIdForUpdate(tx2.getId())).thenReturn(tx2);

        RefundReviewRequest approve = new RefundReviewRequest();
        approve.setDecision("APPROVE");
        var reviewed = refundService.reviewRefund(schoolA, anomalyRf.getId(), approve);
        assertThat(reviewed.getStatus()).isEqualTo("REFUNDED");
        assertThat(bill.getRefundedAmount()).isEqualByComparingTo("0.00");
        assertThat(order.getRefundedAmount()).isEqualByComparingTo("0.00");
        assertThat(bill.getStatus()).isEqualTo("PAID");
        verify(ledgerMapper, times(1)).insert(any()); // still only the original TUITION_INCOME
    }

    @Test
    void latePaymentAfterCancelledOrderTriggersClosedOrderPaidAnomalyRefund() {
        LocalDateTime now = LocalDateTime.now(clock);
        BizTuitionOrder cancelledOrder = buildOrder(95L, "ORD95", 1L, 2001L, "CANCELLED", new BigDecimal("2000.00"), BigDecimal.ZERO);
        BizTuitionBill closedBill = buildBill(950L, "BIL950", 95L, 1L, 2001L, 1, "全款", new BigDecimal("2000.00"), "CLOSED");
        BizPaymentTransaction closedTx = new BizPaymentTransaction();
        closedTx.setId(9500L);
        closedTx.setOutTradeNo("PAY_LATE_95");
        closedTx.setOrderId(95L);
        closedTx.setBillId(950L);
        closedTx.setSchoolId(1L);
        closedTx.setStudentUserId(2001L);
        closedTx.setAmount(new BigDecimal("2000.00"));
        closedTx.setStatus("CLOSED");
        closedTx.setProvider("ALIPAY_SANDBOX");

        SysStudent unenrolled = new SysStudent();
        unenrolled.setId(500L);
        unenrolled.setUserId(2001L);
        unenrolled.setSchoolId(null);

        when(txMapper.selectByOutTradeNo("PAY_LATE_95")).thenReturn(closedTx);
        when(orderMapper.selectByIdForUpdate(95L)).thenReturn(cancelledOrder);
        when(billMapper.selectByIdForUpdate(950L)).thenReturn(closedBill);
        when(txMapper.selectByOutTradeNoForUpdate("PAY_LATE_95")).thenReturn(closedTx);
        when(studentMapper.selectOne(any())).thenReturn(unenrolled);
        when(refundMapper.countActiveByPaymentTxId(9500L)).thenReturn(0L);

        BizPaymentTransaction res = settlementService.confirmPaymentSucceeded(
                "PAY_LATE_95", "ALI_LATE_95", new BigDecimal("2000.00"), now, true, "{}", "MATCHED");
        assertThat(res.getStatus()).isEqualTo("SUCCESS");
        assertThat(res.getReconcileStatus()).isEqualTo("CLOSED_ORDER_PAID");
        assertThat(cancelledOrder.getPaidAmount()).isEqualByComparingTo("0.00");
        assertThat(cancelledOrder.getStatus()).isEqualTo("CANCELLED");
        verify(enrollmentMapper, never()).insert(any());
        verify(ledgerMapper, never()).insert(any());

        ArgumentCaptor<BizRefundRequest> rfCap = ArgumentCaptor.forClass(BizRefundRequest.class);
        verify(refundMapper).insert(rfCap.capture());
        assertThat(rfCap.getValue().getPaymentTxId()).isEqualTo(9500L);
        assertThat(rfCap.getValue().getRefundAmount()).isEqualByComparingTo("2000.00");
        assertThat(rfCap.getValue().getStatus()).isEqualTo("PENDING");
    }

    @Test
    void refundRejectsOverRefundableAmountAndLedgerRejectsNegativeNetAndCrossSchoolBatch() {
        SecurityUser stu = new SecurityUser(2001L, "stuA", "", Roles.STUDENT, null, true);
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);

        BizTuitionOrder order = buildOrder(96L, "ORD96", 1L, 2001L, "PARTIAL_REFUNDED", new BigDecimal("1000.00"), new BigDecimal("1000.00"));
        BizTuitionBill bill = buildBill(960L, "BIL960", 96L, 1L, 2001L, 1, "全款", new BigDecimal("1000.00"), "PARTIAL_REFUNDED");
        bill.setPaidAmount(new BigDecimal("1000.00"));
        bill.setRefundedAmount(new BigDecimal("400.00")); // remaining = 600.00

        when(billMapper.selectById(960L)).thenReturn(bill);
        when(orderMapper.selectByIdForUpdate(96L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(960L)).thenReturn(bill);
        when(refundMapper.countInFlightByBillId(960L)).thenReturn(0L);

        RefundCreateRequest overReq = new RefundCreateRequest();
        overReq.setBillId(960L);
        overReq.setRefundAmount(new BigDecimal("600.01"));
        overReq.setReason("超额退款测试");
        assertThatThrownBy(() -> refundService.createRefund(stu, overReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        RefundCreateRequest zeroReq = new RefundCreateRequest();
        zeroReq.setBillId(960L);
        zeroReq.setRefundAmount(BigDecimal.ZERO);
        zeroReq.setReason("零元退款测试");
        assertThatThrownBy(() -> refundService.createRefund(stu, zeroReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Negative net settlement rejected
        BizSchoolLedger inc = new BizSchoolLedger();
        inc.setId(1L);
        inc.setSchoolId(1L);
        inc.setSchoolNetAmount(new BigDecimal("100.00"));
        inc.setSettlementStatus("PENDING_SETTLEMENT");

        BizSchoolLedger negDeduct = new BizSchoolLedger();
        negDeduct.setId(2L);
        negDeduct.setSchoolId(1L);
        negDeduct.setSchoolNetAmount(new BigDecimal("-250.00"));
        negDeduct.setSettlementStatus("PENDING_SETTLEMENT");

        when(ledgerMapper.selectPendingBySchoolForUpdate(1L)).thenReturn(List.of(inc, negDeduct));
        LedgerSettleRequest negReq = new LedgerSettleRequest();
        negReq.setSchoolId(1L);
        assertThatThrownBy(() -> ledgerService.settle(admin, negReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("大于 0");

        // Cross-school ledgerIds batch rejected
        BizSchoolLedger otherSchoolLedger = new BizSchoolLedger();
        otherSchoolLedger.setId(3L);
        otherSchoolLedger.setSchoolId(2L);
        otherSchoolLedger.setSchoolNetAmount(new BigDecimal("500.00"));
        otherSchoolLedger.setSettlementStatus("PENDING_SETTLEMENT");

        when(ledgerMapper.selectByIdsForUpdate(List.of(1L, 3L))).thenReturn(List.of(inc, otherSchoolLedger));
        LedgerSettleRequest mixedReq = new LedgerSettleRequest();
        mixedReq.setLedgerIds(List.of(1L, 3L));
        assertThatThrownBy(() -> ledgerService.settle(admin, mixedReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("同一驾校");
    }

    @Test
    void alipayNotifyControllerReturnsPlainTextFailureAndMockCashierConfirmBlockedWhenAlipayActive() throws Exception {
        PaymentReconcileService reconcileService = mock(PaymentReconcileService.class);
        PaymentController controller = new PaymentController(settlementService, callbackService, reconcileService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        // 1. Invalid RSA2 signature -> HTTP 200 text/plain "failure"
        when(alipayGateway.verifyNotify(any())).thenReturn(
                new NotifyVerifyResult(false, "PAID", "PAY_BAD", "GW_BAD", "app1", new BigDecimal("100.00"), null, "{}"));
        mvc.perform(post("/payments/alipay/notify")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("out_trade_no", "PAY_BAD")
                        .param("sign", "invalid"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/plain;charset=UTF-8"))
                .andExpect(content().string("failure"));

        // 2. Valid signature but buyerAmount != tx.amount (MISMATCH) -> HTTP 200 text/plain "failure"
        BizTuitionOrder o = buildOrder(97L, "ORD97", 1L, 2001L, "PENDING_PAY", new BigDecimal("500.00"), BigDecimal.ZERO);
        BizTuitionBill b = buildBill(970L, "BIL970", 97L, 1L, 2001L, 1, "全款", new BigDecimal("500.00"), "PAYING");
        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setId(9700L);
        tx.setOutTradeNo("PAY_MIS_97");
        tx.setOrderId(97L);
        tx.setBillId(970L);
        tx.setSchoolId(1L);
        tx.setStudentUserId(2001L);
        tx.setAmount(new BigDecimal("500.00"));
        tx.setStatus("WAIT_BUYER_PAY");
        tx.setProvider("ALIPAY_SANDBOX");

        when(txMapper.selectByOutTradeNo("PAY_MIS_97")).thenReturn(tx);
        when(orderMapper.selectByIdForUpdate(97L)).thenReturn(o);
        when(billMapper.selectByIdForUpdate(970L)).thenReturn(b);
        when(txMapper.selectByOutTradeNoForUpdate("PAY_MIS_97")).thenReturn(tx);
        when(alipayGateway.verifyNotify(any())).thenReturn(
                new NotifyVerifyResult(true, "PAID", "PAY_MIS_97", "GW_97", "app1", new BigDecimal("0.01"), null, "{}"));

        mvc.perform(post("/payments/alipay/notify")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("out_trade_no", "PAY_MIS_97")
                        .param("total_amount", "0.01"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/plain;charset=UTF-8"))
                .andExpect(content().string("failure"));
        assertThat(tx.getReconcileStatus()).isEqualTo("MISMATCH");

        // 3. confirmMockCashier rejected (403) when Alipay is active (!isMockActive())
        doReturn(false).when(gatewayRouter).isMockActive();
        MockCashierConfirmRequest confirmReq = new MockCashierConfirmRequest();
        confirmReq.setOutTradeNo("PAY_ANY");
        confirmReq.setAmount(new BigDecimal("100.00"));
        confirmReq.setChannel("PC_PAGE");
        confirmReq.setExp(9999999999L);
        confirmReq.setSig("sig");
        confirmReq.setResult("SUCCESS");
        assertThatThrownBy(() -> callbackService.confirmMockCashier(null, confirmReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void postPolishXssSanitizerWithdrawalPaidOrderAndOpenRedirectGuards() throws Exception {
        // 1. Slash-separated event handlers, <svg>, and entity-encoded javascript URIs stripped
        String dirtyHtml = """
                <p>协议正文</p>
                <svg/onload=alert(1)>
                <img/src=x/onerror=alert(2)>
                <a href="&#106;avascript:alert(3)">link1</a>
                <a href="java&#x09;script:alert(4)">link2</a>
                <a href="javascript&colon;alert(5)">link3</a>
                """;
        String cleaned = TrainingAgreementService.sanitizeHtmlTemplate(dirtyHtml);
        assertThat(cleaned)
                .contains("<p>协议正文</p>")
                .doesNotContain("onload")
                .doesNotContain("onerror")
                .doesNotContain("<svg")
                .doesNotContainIgnoringCase("javascript:");

        // 2. Withdrawal hook covers PAID full orders and PARTIAL_REFUNDED installment orders
        com.jiakao.ydt.billing.service.WithdrawalBillingHookImpl hook =
                new com.jiakao.ydt.billing.service.WithdrawalBillingHookImpl(
                        orderMapper, billMapper, txMapper, refundMapper,
                        mock(AlertNotificationService.class), clock);

        BizTuitionOrder paidFullOrder = buildOrder(
                110L, "ORD110", 1L, 2001L, "PAID", new BigDecimal("3600.00"), new BigDecimal("3600.00"));
        BizTuitionBill fullPaidBill = buildBill(
                1100L, "BIL1100", 110L, 1L, 2001L, 1, "全款", new BigDecimal("3600.00"), "PAID");
        fullPaidBill.setPaidAmount(new BigDecimal("3600.00"));

        BizTuitionOrder partialRefundedOrder = buildOrder(
                111L, "ORD111", 1L, 2001L, "PARTIAL_REFUNDED", new BigDecimal("3000.00"), new BigDecimal("1000.00"));
        BizTuitionBill p1PartialRefunded = buildBill(
                1110L, "BIL1110", 111L, 1L, 2001L, 1, "首期", new BigDecimal("1000.00"), "PARTIAL_REFUNDED");
        p1PartialRefunded.setPaidAmount(new BigDecimal("1000.00"));
        p1PartialRefunded.setRefundedAmount(new BigDecimal("250.00"));
        BizTuitionBill p2Unpaid = buildBill(
                1111L, "BIL1111", 111L, 1L, 2001L, 2, "尾款", new BigDecimal("2000.00"), "UNPAID");

        BizPaymentTransaction successTx1100 = new BizPaymentTransaction();
        successTx1100.setId(9100L);
        successTx1100.setStatus("SUCCESS");
        BizPaymentTransaction successTx1110 = new BizPaymentTransaction();
        successTx1110.setId(9110L);
        successTx1110.setStatus("SUCCESS");

        when(orderMapper.selectActiveOrdersByStudentSchoolForUpdate(2001L, 1L))
                .thenReturn(List.of(paidFullOrder, partialRefundedOrder));
        when(billMapper.selectByOrderIdForUpdate(110L)).thenReturn(List.of(fullPaidBill));
        when(billMapper.selectByOrderIdForUpdate(111L)).thenReturn(List.of(p1PartialRefunded, p2Unpaid));
        when(txMapper.selectOpenByOrderIdForUpdate(110L)).thenReturn(List.of());
        when(txMapper.selectOpenByOrderIdForUpdate(111L)).thenReturn(List.of());
        when(refundMapper.countInFlightByBillId(1100L)).thenReturn(0L);
        when(refundMapper.countInFlightByBillId(1110L)).thenReturn(0L);
        when(txMapper.selectLatestSuccessByBillId(1100L)).thenReturn(successTx1100);
        when(txMapper.selectLatestSuccessByBillId(1110L)).thenReturn(successTx1110);

        hook.onStudentWithdrawn(2001L, 1L, 999L);

        assertThat(p2Unpaid.getStatus()).isEqualTo("CLOSED");
        assertThat(paidFullOrder.getStatus()).isEqualTo("PAID");
        assertThat(partialRefundedOrder.getStatus()).isEqualTo("PARTIAL_REFUNDED");

        ArgumentCaptor<BizRefundRequest> rfCap = ArgumentCaptor.forClass(BizRefundRequest.class);
        verify(refundMapper, times(2)).insert(rfCap.capture());
        List<BizRefundRequest> createdRefunds = rfCap.getAllValues();
        assertThat(createdRefunds).extracting(BizRefundRequest::getBillId).containsExactlyInAnyOrder(1100L, 1110L);
        assertThat(createdRefunds).extracting(BizRefundRequest::getRefundAmount)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactlyInAnyOrder(new BigDecimal("3600.00"), new BigDecimal("750.00"));

        // 3. Open-redirect returnUrl on launchPay falls back to configured returnUrl
        SecurityUser stu = new SecurityUser(2001L, "stuA", "", Roles.STUDENT, null, true);
        LocalDateTime now = LocalDateTime.now(clock);
        BizTuitionOrder openOrder = buildOrder(112L, "ORD112", 1L, 2001L, "PENDING_PAY", new BigDecimal("1000.00"), BigDecimal.ZERO);
        openOrder.setExpireTime(now.plusMinutes(20));
        BizTuitionBill openBill = buildBill(1120L, "BIL1120", 112L, 1L, 2001L, 1, "全款", new BigDecimal("1000.00"), "UNPAID");
        when(billMapper.selectById(1120L)).thenReturn(openBill);
        when(orderMapper.selectByIdForUpdate(112L)).thenReturn(openOrder);
        when(billMapper.selectByIdForUpdate(1120L)).thenReturn(openBill);
        when(studentMapper.selectOne(any())).thenReturn(null);

        doReturn(mockGateway).when(gatewayRouter).resolveActiveGateway();
        PaymentLaunchRequest evilLaunchReq = new PaymentLaunchRequest();
        evilLaunchReq.setChannel("PC_PAGE");
        evilLaunchReq.setReturnUrl("https://evil.com/phish?next=/app/billing");

        settlementService.launchPay(stu, 1120L, evilLaunchReq);
        ArgumentCaptor<com.jiakao.ydt.billing.gateway.PaymentCreateCommand> cmdCap =
                ArgumentCaptor.forClass(com.jiakao.ydt.billing.gateway.PaymentCreateCommand.class);
        verify(mockGateway).createPagePay(cmdCap.capture());
        assertThat(cmdCap.getValue().returnUrl()).isEqualTo(paymentProperties.getAlipay().getReturnUrl());
    }

    private static SysSchool approvedSchool(Long id, String name) {
        SysSchool s = new SysSchool();
        s.setId(id);
        s.setName(name);
        s.setShortName(name);
        s.setStatus(1);
        s.setAuditStatus("APPROVED");
        return s;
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
}
