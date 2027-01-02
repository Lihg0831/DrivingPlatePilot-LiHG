package com.jiakao.ydt.ocr;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.EnrollmentController;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.entity.BizOcrTaskLog;
import com.jiakao.ydt.ocr.mapper.BizOcrTaskLogMapper;
import com.jiakao.ydt.ocr.provider.AliyunOcrAdapter;
import com.jiakao.ydt.ocr.provider.BaiduOcrAdapter;
import com.jiakao.ydt.ocr.provider.LocalMockOcrAdapter;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.ObjectStorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OcrSubmissionIntegrationTest {

    private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String TEST_PII_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "ocr-submit-test");
        assistant.setCurrentNamespace(OcrSubmissionIntegrationTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, BizEnrollment.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authServicePersistsOcrTaskIdAndRecordsSubmissionDiffForSchoolAndCoach() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        MediaStorageService mediaStorageService = mock(MediaStorageService.class);
        OcrService ocrService = mock(OcrService.class);

        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(101L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(201L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));
        doAnswer(inv -> {
            ((SysCoach) inv.getArgument(0)).setId(301L);
            return 1;
        }).when(coachMapper).insert(any(SysCoach.class));

        AuthService authService = new AuthService(
                userMapper, schoolMapper, studentMapper, coachMapper, reviewMapper,
                new BCryptPasswordEncoder(), new JwtUtils(TEST_JWT_SECRET, 120));
        ReflectionTestUtils.setField(authService, "mediaStorageService", mediaStorageService);
        ReflectionTestUtils.setField(authService, "ocrService", ocrService);

        RegisterSchoolRequest schoolReq = new RegisterSchoolRequest();
        schoolReq.setCity("武汉");
        schoolReq.setName("武汉启航驾驶培训有限公司");
        schoolReq.setShortName("启航驾校");
        schoolReq.setLicenseNo("91420100MA4K998877");
        schoolReq.setUsername("sch_ocr");
        schoolReq.setPassword("pass1234");
        schoolReq.setLicenseAttachmentFileId(11L);
        schoolReq.setLicenseAttachmentBindToken("tok-11");
        schoolReq.setOcrTaskId(901L);

        authService.registerSchool(schoolReq);

        ArgumentCaptor<SysSchool> schoolCaptor = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).insert(schoolCaptor.capture());
        assertThat(schoolCaptor.getValue().getOcrTaskId()).isEqualTo(901L);
        verify(ocrService).validateSubmissionOcrTask(
                eq(null), eq(901L), eq("BUSINESS_LICENSE"), eq(11L), eq(Set.of(11L)));
        verify(ocrService).recordSubmissionDiff(
                eq(null), eq(901L), eq("BUSINESS_LICENSE"), eq(11L), eq(Set.of(11L)),
                eq(Map.of("companyName", "武汉启航驾驶培训有限公司", "creditCode", "91420100MA4K998877")));

        SysSchool activeSchool = new SysSchool();
        activeSchool.setId(201L);
        activeSchool.setStatus(1);
        when(schoolMapper.selectById(201L)).thenReturn(activeSchool);

        RegisterCoachRequest coachReq = new RegisterCoachRequest();
        coachReq.setSchoolId(201L);
        coachReq.setUsername("coach_ocr");
        coachReq.setPassword("pass1234");
        coachReq.setLicenseNo("JZ-4201-20260088");
        coachReq.setLicenseAttachmentFileId(12L);
        coachReq.setLicenseAttachmentBindToken("tok-12");
        coachReq.setOcrTaskId(902L);

        authService.registerCoach(coachReq);

        ArgumentCaptor<SysCoach> coachCaptor = ArgumentCaptor.forClass(SysCoach.class);
        verify(coachMapper).insert(coachCaptor.capture());
        assertThat(coachCaptor.getValue().getOcrTaskId()).isEqualTo(902L);
        verify(ocrService).validateSubmissionOcrTask(
                eq(null), eq(902L), eq("COACH_LICENSE"), eq(12L), eq(Set.of(12L)));
        verify(ocrService).recordSubmissionDiff(
                eq(null), eq(902L), eq("COACH_LICENSE"), eq(12L), eq(Set.of(12L)),
                eq(Map.of("licenseNo", "JZ-4201-20260088")));
    }

    @Test
    void enrollmentCreateEncryptsIdCardBindsDocsAndRecordsOcrDiff() {
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        PiiCryptoService piiCrypto = new PiiCryptoService(TEST_PII_KEY, false);
        OcrService ocrService = mock(OcrService.class);

        doAnswer(inv -> {
            ((BizEnrollment) inv.getArgument(0)).setId(401L);
            return 1;
        }).when(enrollmentMapper).insert(any(BizEnrollment.class));

        SecurityUser schoolActor = new SecurityUser(10L, "sch10", "", Roles.SCHOOL, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolActor, null, schoolActor.getAuthorities()));

        EnrollmentController controller = new EnrollmentController(enrollmentMapper, piiCrypto, ocrService);
        EnrollmentController.EnrollBody body = new EnrollmentController.EnrollBody();
        body.setApplicantName("张明");
        body.setPhone("13800138000");
        body.setIdCard("420111199805161234");
        body.setIdCardFileId(51L);
        body.setMedicalCertFileId(52L);
        body.setOcrTaskId(903L);

        controller.create(body);

        ArgumentCaptor<BizEnrollment> enrollCaptor = ArgumentCaptor.forClass(BizEnrollment.class);
        verify(enrollmentMapper).insert(enrollCaptor.capture());
        BizEnrollment saved = enrollCaptor.getValue();
        assertThat(saved.getIdCard()).isEqualTo("4201**********1234");
        assertThat(saved.getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(saved.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(saved.getIdCardHash()).hasSize(64);
        assertThat(saved.getIdCardFileId()).isEqualTo(51L);
        assertThat(saved.getMedicalCertFileId()).isEqualTo(52L);
        assertThat(saved.getOcrTaskId()).isEqualTo(903L);

        verify(ocrService).validateSubmissionOcrTask(
                eq(schoolActor), eq(903L), eq("ID_CARD_FRONT"), eq(51L), eq(Set.of(51L, 52L)));
        verify(ocrService).bindEnrollmentDocuments(schoolActor, 401L, 51L, 52L);
        verify(ocrService).recordSubmissionDiff(
                eq(schoolActor), eq(903L), eq("ID_CARD_FRONT"), eq(51L), eq(Set.of(51L, 52L)),
                eq(Map.of("name", "张明", "idCardNo", "420111199805161234")));
    }

    @Test
    void rejectsCrossTenantOcrTaskIdHijackingOnEnrollmentAndOnboardingWithoutMutatingVictimDiffFlag() {
        BizOcrTaskLogMapper taskLogMapper = mock(BizOcrTaskLogMapper.class);
        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);
        ObjectStorageService storage = mock(ObjectStorageService.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);

        OcrProperties props = new OcrProperties();
        ObjectMapper om = new ObjectMapper();
        MediaUrlSigner signer = new MediaUrlSigner(
                "0123456789abcdef0123456789abcdef0123456789abcdef", 900L, 7200L, Clock.systemUTC());

        OcrService realOcrService = new OcrService(
                props,
                new AliyunOcrAdapter(props, om),
                new BaiduOcrAdapter(props, om),
                new LocalMockOcrAdapter(),
                taskLogMapper,
                mediaFileMapper,
                storage,
                new MediaFileValidator(),
                signer,
                null,
                null,
                schoolMapper,
                coachMapper,
                userMapper,
                enrollmentMapper,
                om,
                Clock.systemUTC());

        // Victim task 888 belongs to user 202 (file 666, ID_CARD_FRONT), diff flag currently 0
        BizOcrTaskLog victimIdLog = new BizOcrTaskLog();
        victimIdLog.setId(888L);
        victimIdLog.setUserId(202L);
        victimIdLog.setMediaFileId(666L);
        victimIdLog.setDocType("ID_CARD_FRONT");
        victimIdLog.setExtractedDiffFlag(0);
        victimIdLog.setExtractedSummaryMasked("{\"name\":{\"v\":\"受害人\",\"c\":96.4}}");
        when(taskLogMapper.selectById(888L)).thenReturn(victimIdLog);

        // Victim business license task 889 (onboarding anonymous, file 667)
        BizOcrTaskLog victimBizLog = new BizOcrTaskLog();
        victimBizLog.setId(889L);
        victimBizLog.setUserId(null);
        victimBizLog.setMediaFileId(667L);
        victimBizLog.setDocType("BUSINESS_LICENSE");
        victimBizLog.setExtractedDiffFlag(0);
        victimBizLog.setExtractedSummaryMasked("{\"companyName\":{\"v\":\"受害驾校\",\"c\":96.2}}");
        when(taskLogMapper.selectById(889L)).thenReturn(victimBizLog);

        // Attacker school (userId=101, schoolId=9) tries enrollment with idCardFileId=null + victim ocrTaskId=888
        SecurityUser attackerSchool = new SecurityUser(101L, "evil_school", "", Roles.SCHOOL, 9L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(attackerSchool, null, attackerSchool.getAuthorities()));

        EnrollmentController controller = new EnrollmentController(
                enrollmentMapper, new PiiCryptoService(TEST_PII_KEY, false), realOcrService);
        EnrollmentController.EnrollBody hijackBody = new EnrollmentController.EnrollBody();
        hijackBody.setApplicantName("篡改姓名");
        hijackBody.setPhone("13900000000");
        hijackBody.setIdCardFileId(null);
        hijackBody.setOcrTaskId(888L);

        assertThatThrownBy(() -> controller.create(hijackBody))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // Attacker school tries enrollment with own file 777 + victim ocrTaskId=888 -> still 403
        hijackBody.setIdCardFileId(777L);
        SysMediaFile ownFile = new SysMediaFile();
        ownFile.setId(777L);
        ownFile.setUploaderUserId(101L);
        ownFile.setSchoolId(9L);
        ownFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        ownFile.setBindStatus(MediaStorageService.BIND_PENDING);
        ownFile.setDeleted(0);
        when(mediaFileMapper.selectById(777L)).thenReturn(ownFile);

        assertThatThrownBy(() -> controller.create(hijackBody))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // DocType mismatch: attacker owns task 890 (BUSINESS_LICENSE) and tries to attach to enrollment (ID_CARD_FRONT) -> 400
        BizOcrTaskLog ownWrongType = new BizOcrTaskLog();
        ownWrongType.setId(890L);
        ownWrongType.setUserId(101L);
        ownWrongType.setMediaFileId(777L);
        ownWrongType.setDocType("BUSINESS_LICENSE");
        when(taskLogMapper.selectById(890L)).thenReturn(ownWrongType);
        hijackBody.setOcrTaskId(890L);
        assertThatThrownBy(() -> controller.create(hijackBody))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // Neither enrollment nor victim task log was mutated!
        verify(enrollmentMapper, never()).insert(any());
        verify(taskLogMapper, never()).updateById(any());
        assertThat(victimIdLog.getExtractedDiffFlag()).isZero();

        // Anonymous school onboarding tries to hijack victim ocrTaskId=889 without matching licenseAttachmentFileId -> 403
        SecurityContextHolder.clearContext();
        when(userMapper.selectCount(any())).thenReturn(0L);
        AuthService authService = new AuthService(
                userMapper, schoolMapper, studentMapper, coachMapper, reviewMapper,
                new BCryptPasswordEncoder(), new JwtUtils(TEST_JWT_SECRET, 120));
        ReflectionTestUtils.setField(authService, "ocrService", realOcrService);

        RegisterSchoolRequest evilOnboard = new RegisterSchoolRequest();
        evilOnboard.setCity("武汉");
        evilOnboard.setName("冒名驾校");
        evilOnboard.setShortName("冒名");
        evilOnboard.setLicenseNo("91420100MA4K000000");
        evilOnboard.setUsername("evil_onboard");
        evilOnboard.setPassword("pass1234");
        evilOnboard.setOcrTaskId(889L);

        assertThatThrownBy(() -> authService.registerSchool(evilOnboard))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // Anonymous onboarding with mismatched fileId 778 + victim ocrTaskId=889 -> 403
        evilOnboard.setLicenseAttachmentFileId(778L);
        evilOnboard.setLicenseAttachmentBindToken("some-token");
        assertThatThrownBy(() -> authService.registerSchool(evilOnboard))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        verify(schoolMapper, never()).insert(any());
        verify(taskLogMapper, never()).updateById(any());
        assertThat(victimBizLog.getExtractedDiffFlag()).isZero();
    }
}
