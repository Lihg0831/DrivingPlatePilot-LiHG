package com.jiakao.ydt.insurance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.event.TuitionOrderRefundedEvent;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.insurance.dto.InsuranceClaimReviewRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimSubmitRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimVO;
import com.jiakao.ydt.insurance.dto.InsurancePolicyCreateRequest;
import com.jiakao.ydt.insurance.dto.InsurancePolicyVO;
import com.jiakao.ydt.insurance.dto.InsuranceQuoteVO;
import com.jiakao.ydt.insurance.entity.BizInsuranceClaim;
import com.jiakao.ydt.insurance.entity.BizInsurancePolicy;
import com.jiakao.ydt.insurance.mapper.BizInsuranceClaimMapper;
import com.jiakao.ydt.insurance.mapper.BizInsurancePolicyMapper;
import com.jiakao.ydt.insurance.service.InsuranceService;
import com.jiakao.ydt.insurance.spi.LocalMockInsuranceGateway;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.storage.MediaStorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExamInsuranceServiceTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T06:00:00Z");

    private BizInsurancePolicyMapper policyMapper;
    private BizInsuranceClaimMapper claimMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private BizExamRegistrationMapper examRegMapper;
    private BizTuitionOrderMapper tuitionOrderMapper;
    private BizTrainingPackageMapper packageMapper;
    private SysMediaFileMapper mediaFileMapper;
    private MediaStorageService mediaStorageService;
    private AlertNotificationService alertService;
    private LocalMockInsuranceGateway gateway;
    private InsuranceService insuranceService;

    @BeforeAll
    static void initMybatisTables() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, BizInsurancePolicy.class);
        TableInfoHelper.initTableInfo(assistant, BizInsuranceClaim.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionOrder.class);
    }

    @BeforeEach
    void setUp() {
        policyMapper = mock(BizInsurancePolicyMapper.class);
        claimMapper = mock(BizInsuranceClaimMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        examRegMapper = mock(BizExamRegistrationMapper.class);
        tuitionOrderMapper = mock(BizTuitionOrderMapper.class);
        packageMapper = mock(BizTrainingPackageMapper.class);
        mediaFileMapper = mock(SysMediaFileMapper.class);
        mediaStorageService = mock(MediaStorageService.class);
        alertService = mock(AlertNotificationService.class);
        Clock clock = Clock.fixed(FIXED_NOW, SHANGHAI);
        gateway = new LocalMockInsuranceGateway(clock);

        AtomicLong polId = new AtomicLong(10L);
        doAnswer(inv -> {
            BizInsurancePolicy p = inv.getArgument(0);
            p.setId(polId.incrementAndGet());
            return 1;
        }).when(policyMapper).insert(any(BizInsurancePolicy.class));

        AtomicLong clmId = new AtomicLong(200L);
        doAnswer(inv -> {
            BizInsuranceClaim c = inv.getArgument(0);
            c.setId(clmId.incrementAndGet());
            return 1;
        }).when(claimMapper).insert(any(BizInsuranceClaim.class));

        insuranceService = new InsuranceService(
                policyMapper,
                claimMapper,
                gateway,
                studentMapper,
                userMapper,
                examRegMapper,
                tuitionOrderMapper,
                packageMapper,
                mediaFileMapper,
                mediaStorageService,
                alertService,
                clock);
    }

    @Test
    void standalonePurchaseRequiresExplicitConsentBlocksRetroactiveExamAndSupportsIdempotency() {
        SecurityUser studentActor = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        SysStudent st = new SysStudent();
        st.setId(10L);
        st.setUserId(1001L);
        when(studentMapper.selectOne(any())).thenReturn(st);

        InsuranceQuoteVO quote = insuranceService.getQuote(studentActor, "SUBJECT2");
        assertThat(quote.getProviderCode()).isEqualTo("LOCAL_MOCK");
        assertThat(quote.getPremiumYuan()).isEqualByComparingTo("99.00");

        // Must reject unchecked agreedToTerms
        InsurancePolicyCreateRequest unchecked = new InsurancePolicyCreateRequest();
        unchecked.setSubject("SUBJECT2");
        unchecked.setAgreedToTerms(false);
        unchecked.setPaymentConfirmed(true);
        assertThatThrownBy(() -> insuranceService.purchasePolicy(studentActor, unchecked))
                .isInstanceOf(BusinessException.class);

        // Must reject FAILED exam registration (no retroactive insurance)
        BizExamRegistration failedReg = new BizExamRegistration();
        failedReg.setId(50L);
        failedReg.setStudentId(10L);
        failedReg.setExamSubject("SUBJECT2");
        failedReg.setStatus("FAILED");
        when(examRegMapper.selectById(50L)).thenReturn(failedReg);

        InsurancePolicyCreateRequest retro = new InsurancePolicyCreateRequest();
        retro.setExamRegId(50L);
        retro.setAgreedToTerms(true);
        retro.setPaymentConfirmed(true);
        assertThatThrownBy(() -> insuranceService.purchasePolicy(studentActor, retro))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许追溯补购");

        // Valid purchase for APPROVED registration
        BizExamRegistration approvedReg = new BizExamRegistration();
        approvedReg.setId(51L);
        approvedReg.setStudentId(10L);
        approvedReg.setExamSubject("SUBJECT2");
        approvedReg.setStatus("APPROVED");
        when(examRegMapper.selectById(51L)).thenReturn(approvedReg);
        when(policyMapper.selectOne(any())).thenReturn(null);
        when(policyMapper.selectCount(any())).thenReturn(0L);

        InsurancePolicyCreateRequest valid = new InsurancePolicyCreateRequest();
        valid.setExamRegId(51L);
        valid.setSubject("SUBJECT2");
        valid.setIdempotencyKey("KEY-51");
        valid.setAgreedToTerms(true);
        valid.setPaymentConfirmed(true);

        InsurancePolicyVO issued = insuranceService.purchasePolicy(studentActor, valid);
        assertThat(issued.getStatus()).isEqualTo("ACTIVE");
        assertThat(issued.getPolicyNo()).startsWith("POL");

        // Idempotent replay with same key returns existing without inserting twice
        BizInsurancePolicy persisted = new BizInsurancePolicy();
        persisted.setId(issued.getId());
        persisted.setPolicyNo(issued.getPolicyNo());
        persisted.setStudentId(10L);
        persisted.setStudentUserId(1001L);
        persisted.setSubject("SUBJECT2");
        persisted.setStatus("ACTIVE");
        persisted.setIdempotencyKey("KEY-51");
        when(policyMapper.selectOne(any())).thenReturn(persisted);

        InsurancePolicyVO replay = insuranceService.purchasePolicy(studentActor, valid);
        assertThat(replay.getPolicyNo()).isEqualTo(issued.getPolicyNo());
        verify(policyMapper).insert(any(BizInsurancePolicy.class));
    }

    @Test
    void orderPaidEventIssuesPolicyAndFullRefundEventCancelsPolicy() {
        SysStudent st = new SysStudent();
        st.setId(10L);
        st.setUserId(1001L);
        when(studentMapper.selectOne(any())).thenReturn(st);
        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(2L);
        pkg.setInsurancePremiumCents(9900);
        pkg.setInsuranceCoverageCents(60000);
        when(packageMapper.selectById(2L)).thenReturn(pkg);
        when(policyMapper.selectOne(any())).thenReturn(null);

        TuitionOrderPaidEvent paidEvent = new TuitionOrderPaidEvent(
                88L, "ORD88", 5L, 2L, 1001L, 10L, "C1", 1,
                new BigDecimal("99.00"), new BigDecimal("3379.00"), new BigDecimal("3379.00"),
                LocalDateTime.now());
        insuranceService.issuePolicyFromPaidOrder(paidEvent);

        ArgumentCaptor<BizInsurancePolicy> polCap = ArgumentCaptor.forClass(BizInsurancePolicy.class);
        verify(policyMapper).insert(polCap.capture());
        BizInsurancePolicy inserted = polCap.getValue();
        assertThat(inserted.getOrderId()).isEqualTo(88L);
        assertThat(inserted.getCoverageCents()).isEqualTo(60000);
        assertThat(inserted.getIdempotencyKey()).isEqualTo("ORDER_88");
        verify(tuitionOrderMapper).update(any(), any());

        // Full refund cancels ACTIVE policy
        when(policyMapper.selectOne(any())).thenReturn(inserted);
        when(claimMapper.selectCount(any())).thenReturn(0L);
        insuranceService.cancelPolicyFromOrderRefund(
                new TuitionOrderRefundedEvent(88L, "ORD88", 1001L, true, LocalDateTime.now()));
        assertThat(inserted.getStatus()).isEqualTo("CANCELLED");
        verify(policyMapper).updateById(inserted);
    }

    @Test
    void failedExamAutoGeneratesTodoClaimIdempotentlyAndSupportsEvidenceSubmitAndAdminReview() {
        SysStudent st = new SysStudent();
        st.setId(10L);
        st.setUserId(1001L);
        when(studentMapper.selectById(10L)).thenReturn(st);

        BizInsurancePolicy activePolicy = new BizInsurancePolicy();
        activePolicy.setId(11L);
        activePolicy.setPolicyNo("POL123");
        activePolicy.setStudentId(10L);
        activePolicy.setStudentUserId(1001L);
        activePolicy.setSubject("ALL");
        activePolicy.setCoverageCents(50000);
        activePolicy.setStatus("ACTIVE");
        activePolicy.setExpiresAt(LocalDateTime.now(Clock.fixed(FIXED_NOW, SHANGHAI)).plusDays(90));
        when(policyMapper.selectList(any())).thenReturn(List.of(activePolicy));
        when(claimMapper.selectOne(any())).thenReturn(null);

        ExamResultRecordedEvent failedEvent = new ExamResultRecordedEvent(
                50L, 5L, 10L, "SUBJECT2", "FAILED", 70, LocalDate.of(2027, 1, 2));
        insuranceService.handleFailedExamAutoClaim(failedEvent);

        ArgumentCaptor<BizInsuranceClaim> clmCap = ArgumentCaptor.forClass(BizInsuranceClaim.class);
        verify(claimMapper).insert(clmCap.capture());
        BizInsuranceClaim todoClaim = clmCap.getValue();
        assertThat(todoClaim.getStatus()).isEqualTo("TODO");
        assertThat(todoClaim.getClaimCents()).isEqualTo(50000);
        verify(alertService).emitSystemAlert(any());

        // Duplicate DB key on race condition is safely swallowed
        when(claimMapper.insert(any(BizInsuranceClaim.class))).thenThrow(new DuplicateKeyException("uk_claim_policy_exam"));
        insuranceService.handleFailedExamAutoClaim(failedEvent);

        // Student submits evidence
        todoClaim.setId(201L);
        when(claimMapper.selectById(201L)).thenReturn(todoClaim);
        when(policyMapper.selectById(11L)).thenReturn(activePolicy);
        SysMediaFile media = new SysMediaFile();
        media.setId(900L);
        media.setUploaderUserId(1001L);
        media.setMimeType("image/png");
        media.setDeleted(0);
        when(mediaFileMapper.selectById(900L)).thenReturn(media);
        when(mediaStorageService.buildSignedPrivateUrl(900L)).thenReturn("/api/files/private/900?sig=ok");

        SecurityUser studentActor = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        InsuranceClaimSubmitRequest subReq = new InsuranceClaimSubmitRequest();
        subReq.setEvidenceMediaId(900L);
        subReq.setNote("补考费缴费凭证");

        InsuranceClaimVO submitted = insuranceService.submitClaim(studentActor, 201L, subReq);
        assertThat(submitted.getStatus()).isEqualTo("SUBMITTED");
        assertThat(submitted.getEvidenceMediaId()).isEqualTo(900L);

        // Admin reviews claim -> PAID & marks policy CLAIMED
        SecurityUser adminActor = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        InsuranceClaimReviewRequest revReq = new InsuranceClaimReviewRequest();
        revReq.setDecision("PAID");
        revReq.setReviewerNote("核验通过并打款");
        InsuranceClaimVO paid = insuranceService.reviewClaim(adminActor, 201L, revReq);
        assertThat(paid.getStatus()).isEqualTo("PAID");
        assertThat(activePolicy.getStatus()).isEqualTo("CLAIMED");
        verify(policyMapper).updateById(activePolicy);
    }

    @Test
    void unpaidOrderDoesNotTriggerPolicyIssuance() {
        TuitionOrderPaidEvent noInsuranceEvent = new TuitionOrderPaidEvent(
                89L, "ORD89", 5L, 2L, 1001L, 10L, "C1", 0,
                BigDecimal.ZERO, new BigDecimal("3280.00"), new BigDecimal("3280.00"),
                LocalDateTime.now());
        insuranceService.issuePolicyFromPaidOrder(noInsuranceEvent);
        verify(policyMapper, never()).insert(any());
    }
}
