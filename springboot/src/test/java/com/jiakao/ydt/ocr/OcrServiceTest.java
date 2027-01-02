package com.jiakao.ydt.ocr;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.dto.OcrAuditCompareVO;
import com.jiakao.ydt.ocr.dto.OcrRecognizeRequest;
import com.jiakao.ydt.ocr.dto.OcrRecognizeVO;
import com.jiakao.ydt.ocr.entity.BizOcrTaskLog;
import com.jiakao.ydt.ocr.mapper.BizOcrTaskLogMapper;
import com.jiakao.ydt.ocr.provider.AliyunOcrAdapter;
import com.jiakao.ydt.ocr.provider.BaiduOcrAdapter;
import com.jiakao.ydt.ocr.provider.LocalMockOcrAdapter;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StoredObjectData;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OcrServiceTest {

    private static final byte[] SAMPLE_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x32
    };

    private BizOcrTaskLogMapper ocrTaskLogMapper;
    private SysMediaFileMapper mediaFileMapper;
    private ObjectStorageService objectStorageService;
    private MediaUrlSigner urlSigner;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private BizEnrollmentMapper enrollmentMapper;
    private OcrService ocrService;
    private Clock fixedClock;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "ocr-service-test");
        assistant.setCurrentNamespace(OcrServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizOcrTaskLog.class);
        TableInfoHelper.initTableInfo(assistant, SysMediaFile.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, BizEnrollment.class);
    }

    @BeforeEach
    void setUp() {
        ocrTaskLogMapper = mock(BizOcrTaskLogMapper.class);
        mediaFileMapper = mock(SysMediaFileMapper.class);
        objectStorageService = mock(ObjectStorageService.class);
        fixedClock = Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC);
        urlSigner = new MediaUrlSigner("0123456789abcdef0123456789abcdef0123456789abcdef", 900L, 7200L, fixedClock);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        enrollmentMapper = mock(BizEnrollmentMapper.class);

        OcrProperties props = new OcrProperties();
        ObjectMapper objectMapper = new ObjectMapper();
        PublicRateLimitGuard rateLimitGuard = new PublicRateLimitGuard(
                new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());

        ocrService = new OcrService(
                props,
                new AliyunOcrAdapter(props, objectMapper),
                new BaiduOcrAdapter(props, objectMapper),
                new LocalMockOcrAdapter(),
                ocrTaskLogMapper,
                mediaFileMapper,
                objectStorageService,
                new MediaFileValidator(),
                urlSigner,
                null,
                rateLimitGuard,
                schoolMapper,
                coachMapper,
                userMapper,
                enrollmentMapper,
                objectMapper,
                fixedClock);

        doAnswer(inv -> {
            BizOcrTaskLog logRow = inv.getArgument(0);
            if (logRow.getId() == null) {
                logRow.setId(501L);
            }
            return 1;
        }).when(ocrTaskLogMapper).insert(any(BizOcrTaskLog.class));
    }

    @Test
    void rejectsAnonymousWithoutBindTokenAndBlocksIdorCrossUserRecognize() {
        OcrRecognizeRequest req = new OcrRecognizeRequest();
        req.setDocType("ID_CARD_FRONT");
        req.setMediaFileId(11L);

        assertThatThrownBy(() -> ocrService.recognize(req, null, new MockHttpServletRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(401));

        SysMediaFile otherFile = new SysMediaFile();
        otherFile.setId(11L);
        otherFile.setUploaderUserId(999L);
        otherFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        otherFile.setObjectKey("qualification_doc/2027/01/02/id.png");
        otherFile.setDeleted(0);
        when(mediaFileMapper.selectById(11L)).thenReturn(otherFile);

        SecurityUser attacker = new SecurityUser(101L, "stu101", "", Roles.STUDENT, null, true);
        assertThatThrownBy(() -> ocrService.recognize(req, attacker, new MockHttpServletRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        verifyNoInteractions(objectStorageService);
    }

    @Test
    void masksIdCardInOcrTaskLogRejectsDisguisedSvgAndEnforcesRateLimit() {
        SysMediaFile file = new SysMediaFile();
        file.setId(21L);
        file.setUploaderUserId(10L);
        file.setSchoolId(5L);
        file.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        file.setObjectKey("qualification_doc/2027/01/02/id_blur.png");
        file.setOriginalFilename("id_blur.png");
        file.setDeleted(0);
        when(mediaFileMapper.selectById(21L)).thenReturn(file);

        // 1) Disguised SVG payload must be rejected before OCR
        when(objectStorageService.getObject(file.getObjectKey()))
                .thenReturn(new StoredObjectData("<svg><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8), "image/png", 35));
        SecurityUser schoolUser = new SecurityUser(10L, "sch10", "", Roles.SCHOOL, 5L, true);
        OcrRecognizeRequest req = new OcrRecognizeRequest();
        req.setDocType("ID_CARD_FRONT");
        req.setMediaFileId(21L);

        assertThatThrownBy(() -> ocrService.recognize(req, schoolUser, new MockHttpServletRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // 2) Valid PNG succeeds, returns low-confidence highlight, masks ID card in DB log, and never touches business tables
        when(objectStorageService.getObject(file.getObjectKey()))
                .thenReturn(new StoredObjectData(SAMPLE_PNG, "image/png", SAMPLE_PNG.length));

        OcrRecognizeVO vo = ocrService.recognize(req, schoolUser, new MockHttpServletRequest());
        assertThat(vo.taskId()).isEqualTo(501L);
        assertThat(vo.degradedMock()).isTrue();
        assertThat(vo.hasLowConfidence()).isTrue();
        assertThat(vo.fields().get("name").needsReview()).isTrue();
        assertThat(vo.fields().get("idCardNo").value()).isEqualTo("420111199805161234");

        ArgumentCaptor<BizOcrTaskLog> logCaptor = ArgumentCaptor.forClass(BizOcrTaskLog.class);
        verify(ocrTaskLogMapper).insert(logCaptor.capture());
        String savedSummary = logCaptor.getValue().getExtractedSummaryMasked();
        assertThat(savedSummary)
                .contains("4201**********1234")
                .doesNotContain("420111199805161234");
        verifyNoInteractions(schoolMapper, coachMapper, enrollmentMapper);

        // 3) Remaining 5 calls succeed (1 + 5 = 6/min), 7th returns 429
        for (int i = 0; i < 4; i++) {
            ocrService.recognize(req, schoolUser, new MockHttpServletRequest());
        }
        assertThatThrownBy(() -> ocrService.recognize(req, schoolUser, new MockHttpServletRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));
    }

    @Test
    void onboardingRecognizeValidatesBindTokenAndRecordsDiffFlagAndAuditCompare() {
        LocalDateTime expiresAt = LocalDateTime.ofInstant(fixedClock.instant().plusSeconds(3600), ZoneOffset.UTC);
        SysMediaFile onboardingFile = new SysMediaFile();
        onboardingFile.setId(31L);
        onboardingFile.setUploaderUserId(null);
        onboardingFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        onboardingFile.setBindStatus(MediaStorageService.BIND_PENDING);
        onboardingFile.setObjectKey("qualification_doc/2027/01/02/license.png");
        onboardingFile.setOriginalFilename("license.png");
        onboardingFile.setExpiresAt(expiresAt);
        onboardingFile.setDeleted(0);
        when(mediaFileMapper.selectById(31L)).thenReturn(onboardingFile);
        when(objectStorageService.getObject(onboardingFile.getObjectKey()))
                .thenReturn(new StoredObjectData(SAMPLE_PNG, "image/png", SAMPLE_PNG.length));

        String validToken = urlSigner.generateOnboardingBindToken(
                31L, onboardingFile.getObjectKey(), MediaFileValidator.SCOPE_QUALIFICATION_DOC, expiresAt);

        OcrRecognizeRequest badReq = new OcrRecognizeRequest();
        badReq.setDocType("BUSINESS_LICENSE");
        badReq.setMediaFileId(31L);
        badReq.setOnboardingBindToken("forged-token");
        assertThatThrownBy(() -> ocrService.recognize(badReq, null, new MockHttpServletRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        OcrRecognizeRequest okReq = new OcrRecognizeRequest();
        okReq.setDocType("BUSINESS_LICENSE");
        okReq.setMediaFileId(31L);
        okReq.setOnboardingBindToken(validToken);
        OcrRecognizeVO vo = ocrService.recognize(okReq, null, new MockHttpServletRequest());
        assertThat(vo.fields().get("companyName").value()).isEqualTo("武汉启航机动车驾驶员培训有限公司");

        ArgumentCaptor<BizOcrTaskLog> okLogCaptor = ArgumentCaptor.forClass(BizOcrTaskLog.class);
        verify(ocrTaskLogMapper).insert(okLogCaptor.capture());

        // Record submission diff: modified name triggers extracted_diff_flag = 1
        BizOcrTaskLog persisted = okLogCaptor.getValue();
        persisted.setId(501L);
        when(ocrTaskLogMapper.selectById(501L)).thenReturn(persisted);

        ocrService.recordSubmissionDiff(null, 501L, "BUSINESS_LICENSE", 31L, Set.of(31L), Map.of(
                "companyName", "人工修改后的驾校名称",
                "creditCode", "91420100MA4K998877"));
        assertThat(persisted.getExtractedDiffFlag()).isEqualTo(1);
        verify(ocrTaskLogMapper).updateById(persisted);

        // Audit compare view for ADMIN highlights diff vs match
        SysSchool school = new SysSchool();
        school.setId(88L);
        school.setName("人工修改后的驾校名称");
        school.setLicenseNo("91420100MA4K998877");
        school.setLicenseAttachmentFileId(31L);
        when(schoolMapper.selectById(88L)).thenReturn(school);
        when(ocrTaskLogMapper.findSchoolOcrTaskId(88L)).thenReturn(501L);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        OcrAuditCompareVO compare = ocrService.compareForAudit(admin, "SCHOOL", 88L);
        assertThat(compare.images()).hasSize(1);
        assertThat(compare.images().get(0).url()).startsWith("/api/files/private/31?exp=");
        assertThat(compare.reviewerLabel()).isEqualTo("admin");
        assertThat(compare.items()).anySatisfy(item -> {
            if ("companyName".equals(item.fieldKey())) {
                assertThat(item.matched()).isFalse();
                assertThat(item.statusLabel()).isEqualTo("存疑");
            }
        });
        assertThat(compare.items()).anySatisfy(item -> {
            if ("creditCode".equals(item.fieldKey())) {
                assertThat(item.matched()).isTrue();
                assertThat(item.statusLabel()).isEqualTo("一致");
            }
        });

        // SCHOOL cannot audit another school's coach
        SysCoach otherCoach = new SysCoach();
        otherCoach.setId(66L);
        otherCoach.setSchoolId(99L);
        when(coachMapper.selectById(66L)).thenReturn(otherCoach);
        SecurityUser school5 = new SecurityUser(10L, "sch5", "", Roles.SCHOOL, 5L, true);
        assertThatThrownBy(() -> ocrService.compareForAudit(school5, "COACH", 66L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
    }

    @Test
    void bindEnrollmentDocumentsChecksCasUpdateAndRejectsAlreadyBoundToOtherEntity() {
        SecurityUser schoolActor = new SecurityUser(10L, "sch10", "", Roles.SCHOOL, 5L, true);

        SysMediaFile pendingFile = new SysMediaFile();
        pendingFile.setId(71L);
        pendingFile.setUploaderUserId(10L);
        pendingFile.setSchoolId(5L);
        pendingFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        pendingFile.setBindStatus(MediaStorageService.BIND_PENDING);
        pendingFile.setDeleted(0);
        when(mediaFileMapper.selectById(71L)).thenReturn(pendingFile);

        // CAS update returns 0 (race / expired) -> 400
        when(mediaFileMapper.bindPendingFile(eq(71L), eq(MediaFileValidator.SCOPE_QUALIFICATION_DOC),
                eq("ENROLLMENT"), eq(401L), any())).thenReturn(0);
        assertThatThrownBy(() -> ocrService.bindEnrollmentDocuments(schoolActor, 401L, 71L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // CAS update returns 1 -> succeeds
        when(mediaFileMapper.bindPendingFile(eq(71L), eq(MediaFileValidator.SCOPE_QUALIFICATION_DOC),
                eq("ENROLLMENT"), eq(401L), any())).thenReturn(1);
        ocrService.bindEnrollmentDocuments(schoolActor, 401L, 71L, null);

        // Already bound to a DIFFERENT enrollment -> 400
        SysMediaFile boundOther = new SysMediaFile();
        boundOther.setId(72L);
        boundOther.setUploaderUserId(10L);
        boundOther.setSchoolId(5L);
        boundOther.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        boundOther.setBindStatus(MediaStorageService.BIND_BOUND);
        boundOther.setOwnerRefType("ENROLLMENT");
        boundOther.setOwnerRefId(999L);
        boundOther.setDeleted(0);
        when(mediaFileMapper.selectById(72L)).thenReturn(boundOther);
        assertThatThrownBy(() -> ocrService.bindEnrollmentDocuments(schoolActor, 401L, 72L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // Already bound to the SAME enrollment -> idempotent pass
        boundOther.setOwnerRefId(401L);
        ocrService.bindEnrollmentDocuments(schoolActor, 401L, 72L, null);
    }

    @Test
    void auditLogAnnotationsPresentOnOcrService() throws Exception {
        Method m1 = OcrService.class.getMethod("recognize", OcrRecognizeRequest.class, SecurityUser.class,
                jakarta.servlet.http.HttpServletRequest.class);
        Method m2 = OcrService.class.getMethod("compareForAudit", SecurityUser.class, String.class, Long.class);
        assertThat(m1.getAnnotation(AuditLog.class).module()).isEqualTo("OCR");
        assertThat(m2.getAnnotation(AuditLog.class).module()).isEqualTo("OCR");
    }
}
