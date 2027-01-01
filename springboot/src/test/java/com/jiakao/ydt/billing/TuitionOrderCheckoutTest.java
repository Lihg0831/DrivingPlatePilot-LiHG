package com.jiakao.ydt.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.controller.TuitionOrderController;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.TuitionOrderCreateRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.billing.service.TuitionOrderService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TuitionOrderCheckoutTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @TempDir
    Path tempDir;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createOrderSplitsInstallmentsLocksFeeRateSignsAgreementAndDoesNotMutateEnrollment() {
        Fixture f = new Fixture(tempDir);
        SecurityUser studentActor = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);

        SysSchool school = approvedSchool(1L, "阳光驾校");
        when(f.schoolMapper.selectById(1L)).thenReturn(school);

        BizTrainingPackage pkg = activeInstallmentPackage(10L, 1L, new BigDecimal("3333.33"));
        when(f.packageMapper.selectById(10L)).thenReturn(pkg);

        SysCoach coach = new SysCoach();
        coach.setId(5L);
        coach.setSchoolId(1L);
        coach.setUserId(50L);
        coach.setAuditStatus("APPROVED");
        when(f.coachMapper.selectById(5L)).thenReturn(coach);

        SysUser coachUser = new SysUser();
        coachUser.setId(50L);
        coachUser.setUsername("coach5");
        coachUser.setNickname("张教练");
        coachUser.setStatus(1);
        when(f.userMapper.selectById(50L)).thenReturn(coachUser);

        SysStudent student = new SysStudent();
        student.setId(77L);
        student.setUserId(88L);
        student.setSchoolId(null);
        student.setIdCardMasked("3301**********1234");
        when(f.studentMapper.selectOne(any())).thenReturn(student);

        TuitionOrderCreateRequest req = new TuitionOrderCreateRequest();
        req.setPackageId(10L);
        req.setCoachId(5L);
        req.setApplicantName("王小明");
        req.setPhone("13800138000");
        req.setEmail("stu@example.com");
        req.setPaymentMode("INSTALLMENT");
        req.setAgreedToTerms(true);

        TuitionOrderVO vo = f.orderService.createOrder(studentActor, req, "198.51.100.8");

        assertThat(vo.getStatus()).isEqualTo("PENDING_PAY");
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("3333.33");
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("0.00");
        assertThat(vo.getPlatformFeeRate()).isEqualByComparingTo("0.0250");
        assertThat(vo.getAutoEnrolled()).isEqualTo(0);
        assertThat(vo.getEnrollmentId()).isNull();
        assertThat(vo.getCoachName()).isEqualTo("张教练");
        assertThat(vo.getAgreementId()).isNotNull();
        assertThat(vo.getAgreement()).isNotNull();
        assertThat(vo.getAgreement().getArchiveFileId()).isNotNull();

        // 3333.33 * 0.30 = 999.999 -> DOWN 999.99; phase 2 absorbs 3333.33 - 999.99 = 2333.34
        assertThat(vo.getBills()).hasSize(2);
        assertThat(vo.getBills().get(0).getPhaseNo()).isEqualTo(1);
        assertThat(vo.getBills().get(0).getAmount()).isEqualByComparingTo("999.99");
        assertThat(vo.getBills().get(0).getDueDate()).isEqualTo(LocalDate.of(2026, 12, 30));
        assertThat(vo.getBills().get(1).getPhaseNo()).isEqualTo(2);
        assertThat(vo.getBills().get(1).getAmount()).isEqualByComparingTo("2333.34");
        assertThat(vo.getBills().get(1).getDueDate()).isEqualTo(LocalDate.of(2027, 1, 29));

        // Checkout must NEVER mutate sys_student.school_id
        verify(f.studentMapper, never()).updateById(any());
        verify(f.studentMapper, never()).update(any(), any());
    }

    @Test
    void createOrderEnforcesAgreedToTermsRoleAndDifferentSchoolGuard() {
        Fixture f = new Fixture(tempDir);
        SecurityUser schoolActor = new SecurityUser(10L, "school1", "", Roles.SCHOOL, 1L, true);
        SecurityUser studentActor = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);

        TuitionOrderCreateRequest req = new TuitionOrderCreateRequest();
        req.setPackageId(10L);
        req.setApplicantName("王小明");
        req.setPhone("13800138000");
        req.setPaymentMode("FULL");
        req.setAgreedToTerms(false);

        assertThatThrownBy(() -> f.orderService.createOrder(schoolActor, req, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        assertThatThrownBy(() -> f.orderService.createOrder(studentActor, req, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // Already enrolled at school 2 -> forbid checkout for school 1 package
        req.setAgreedToTerms(true);
        when(f.packageMapper.selectById(10L)).thenReturn(activeInstallmentPackage(10L, 1L, new BigDecimal("3000.00")));
        when(f.schoolMapper.selectById(1L)).thenReturn(approvedSchool(1L, "阳光驾校"));
        SysStudent enrolledElsewhere = new SysStudent();
        enrolledElsewhere.setId(77L);
        enrolledElsewhere.setUserId(88L);
        enrolledElsewhere.setSchoolId(2L);
        when(f.studentMapper.selectOne(any())).thenReturn(enrolledElsewhere);

        assertThatThrownBy(() -> f.orderService.createOrder(studentActor, req, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
    }

    @Test
    void cancelOrderAcquiresCanonicalLocksRejectsPaidOrdersAndClosesBillsAndTxs() {
        Fixture f = new Fixture(tempDir);
        SecurityUser studentActor = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);
        SecurityUser otherStudent = new SecurityUser(89L, "stu89", "", Roles.STUDENT, null, true);

        BizTuitionOrder paidOrder = new BizTuitionOrder();
        paidOrder.setId(500L);
        paidOrder.setOrderNo("ORD500");
        paidOrder.setSchoolId(1L);
        paidOrder.setStudentUserId(88L);
        paidOrder.setPaidAmount(new BigDecimal("1000.00"));
        paidOrder.setStatus("PARTIAL_PAID");
        when(f.orderMapper.selectByIdForUpdate(500L)).thenReturn(paidOrder);

        assertThatThrownBy(() -> f.orderService.cancelOrder(studentActor, 500L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        BizTuitionOrder unpaidOrder = new BizTuitionOrder();
        unpaidOrder.setId(501L);
        unpaidOrder.setOrderNo("ORD501");
        unpaidOrder.setSchoolId(1L);
        unpaidOrder.setStudentUserId(88L);
        unpaidOrder.setPaidAmount(BigDecimal.ZERO);
        unpaidOrder.setStatus("PENDING_PAY");

        BizTuitionBill b1 = new BizTuitionBill();
        b1.setId(601L);
        b1.setOrderId(501L);
        b1.setPhaseNo(1);
        b1.setStatus("PAYING");
        BizTuitionBill b2 = new BizTuitionBill();
        b2.setId(602L);
        b2.setOrderId(501L);
        b2.setPhaseNo(2);
        b2.setStatus("UNPAID");

        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setId(701L);
        tx.setOrderId(501L);
        tx.setBillId(601L);
        tx.setStatus("WAIT_BUYER_PAY");

        when(f.orderMapper.selectByIdForUpdate(501L)).thenReturn(unpaidOrder);
        when(f.billMapper.selectByOrderIdForUpdate(501L)).thenReturn(List.of(b1, b2));
        when(f.paymentTxMapper.selectOpenByOrderIdForUpdate(501L)).thenReturn(List.of(tx));
        when(f.schoolMapper.selectById(1L)).thenReturn(approvedSchool(1L, "阳光驾校"));

        assertThatThrownBy(() -> f.orderService.cancelOrder(otherStudent, 501L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        org.mockito.Mockito.clearInvocations(f.orderMapper, f.billMapper, f.paymentTxMapper);
        TuitionOrderVO cancelled = f.orderService.cancelOrder(studentActor, 501L);
        assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
        assertThat(b1.getStatus()).isEqualTo("CLOSED");
        assertThat(b2.getStatus()).isEqualTo("CLOSED");
        assertThat(tx.getStatus()).isEqualTo("CLOSED");

        // Canonical lock acquisition order: order -> bills -> txs
        InOrder lockOrder = inOrder(f.orderMapper, f.billMapper, f.paymentTxMapper);
        lockOrder.verify(f.orderMapper).selectByIdForUpdate(501L);
        lockOrder.verify(f.billMapper).selectByOrderIdForUpdate(501L);
        lockOrder.verify(f.paymentTxMapper).selectOpenByOrderIdForUpdate(501L);
    }

    @Test
    void orderControllerEnforcesRateLimitAndAuditLog() throws Exception {
        TuitionOrderService orderService = mock(TuitionOrderService.class);
        PublicRateLimitGuard guard = mock(PublicRateLimitGuard.class);
        TuitionOrderController controller = new TuitionOrderController(orderService, guard);

        SecurityUser student = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        TuitionOrderVO stubVo = new TuitionOrderVO();
        stubVo.setId(900L);
        stubVo.setOrderNo("ORD900");
        when(orderService.createOrder(any(), any(), any())).thenReturn(stubVo);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        String body = """
                {
                  "packageId": 10,
                  "applicantName": "王小明",
                  "phone": "13800138000",
                  "paymentMode": "FULL",
                  "agreedToTerms": true
                }
                """;
        String resp = mvc.perform(post("/billing/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(resp).contains("\"orderNo\":\"ORD900\"");
        verify(guard).checkBillingOrderCreate(88L);

        AuditLog createAudit = TuitionOrderController.class
                .getMethod("createOrder", TuitionOrderCreateRequest.class, HttpServletRequest.class)
                .getAnnotation(AuditLog.class);
        assertThat(createAudit).isNotNull();
        assertThat(createAudit.module()).isEqualTo("BILLING");
        assertThat(createAudit.action()).isEqualTo("TUITION_ORDER_CREATE");

        AuditLog cancelAudit = TuitionOrderController.class
                .getMethod("cancelOrder", Long.class)
                .getAnnotation(AuditLog.class);
        assertThat(cancelAudit).isNotNull();
        assertThat(cancelAudit.module()).isEqualTo("BILLING");
        assertThat(cancelAudit.action()).isEqualTo("TUITION_ORDER_CANCEL");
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

    private static BizTrainingPackage activeInstallmentPackage(Long id, Long schoolId, BigDecimal price) {
        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(id);
        pkg.setSchoolId(schoolId);
        pkg.setPackageCode("C1_INS");
        pkg.setName("C1 分期精品班");
        pkg.setLicenseType("C1");
        pkg.setTrainingMode("STANDARD");
        pkg.setPrice(price);
        pkg.setAllowInstallment(1);
        pkg.setInstallmentPlanJson("[{\"phaseNo\":1,\"title\":\"第1期定金\",\"ratio\":0.30,\"dueDays\":0},"
                + "{\"phaseNo\":2,\"title\":\"第2期尾款\",\"ratio\":0.70,\"dueDays\":30}]");
        pkg.setStatus("ACTIVE");
        pkg.setDeleted(0);
        return pkg;
    }

    private static class Fixture {
        final BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        final BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        final BizPaymentTransactionMapper paymentTxMapper = mock(BizPaymentTransactionMapper.class);
        final BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        final BizTrainingAgreementMapper agreementMapper = mock(BizTrainingAgreementMapper.class);
        final BizAgreementTemplateMapper templateMapper = mock(BizAgreementTemplateMapper.class);
        final SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        final SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        final SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        final SysUserMapper userMapper = mock(SysUserMapper.class);
        final SysMediaFileMapper mediaMapper = mock(SysMediaFileMapper.class);
        final TrainingPackageService packageService;
        final TrainingAgreementService agreementService;
        final TuitionOrderService orderService;

        Fixture(Path tempDir) {
            ObjectMapper objectMapper = new ObjectMapper();
            Clock clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), SHANGHAI);
            PaymentProperties props = new PaymentProperties();
            props.setPlatformFeeRate(new BigDecimal("0.0250"));
            props.setOrderExpireMinutes(30);

            AtomicLong seq = new AtomicLong(100);
            doAnswer(inv -> {
                BizTuitionOrder o = inv.getArgument(0);
                o.setId(seq.incrementAndGet());
                return 1;
            }).when(orderMapper).insert(any(BizTuitionOrder.class));
            doAnswer(inv -> {
                BizTuitionBill b = inv.getArgument(0);
                b.setId(seq.incrementAndGet());
                return 1;
            }).when(billMapper).insert(any(BizTuitionBill.class));
            doAnswer(inv -> {
                BizTrainingAgreement a = inv.getArgument(0);
                a.setId(seq.incrementAndGet());
                return 1;
            }).when(agreementMapper).insert(any(BizTrainingAgreement.class));
            doAnswer(inv -> {
                com.jiakao.ydt.entity.SysMediaFile mf = inv.getArgument(0);
                mf.setId(seq.incrementAndGet());
                return 1;
            }).when(mediaMapper).insert(any(com.jiakao.ydt.entity.SysMediaFile.class));

            this.packageService = new TrainingPackageService(
                    packageMapper, schoolMapper, templateMapper, objectMapper);
            this.agreementService = new TrainingAgreementService(
                    templateMapper, agreementMapper, schoolMapper, mediaMapper,
                    new LocalDiskObjectStorageService(tempDir.toString()),
                    new StorageProperties(), PiiCryptoService.noKeyFallback(), objectMapper, clock);
            this.orderService = new TuitionOrderService(
                    orderMapper, billMapper, paymentTxMapper, packageMapper, agreementMapper,
                    schoolMapper, studentMapper, coachMapper, userMapper,
                    packageService, agreementService, props, clock);
        }
    }
}
