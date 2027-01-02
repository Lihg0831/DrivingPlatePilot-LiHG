package com.jiakao.ydt.compliance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.DataExportTaskVO;
import com.jiakao.ydt.compliance.entity.BizDataExportTask;
import com.jiakao.ydt.compliance.mapper.BizDataExportTaskMapper;
import com.jiakao.ydt.compliance.mapper.SysLegalDocumentMapper;
import com.jiakao.ydt.compliance.mapper.SysUserConsentLogMapper;
import com.jiakao.ydt.compliance.service.ConsentService;
import com.jiakao.ydt.compliance.service.DataExportService;
import com.jiakao.ydt.compliance.service.LegalDocumentService;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.storage.FileStorageController;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import com.jiakao.ydt.storage.StoredObjectData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataExportServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-02T10:00:00Z"), ZoneOffset.UTC);

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void exportsMaskedJsonZipWith24hSignedUrlAndEnforcesOwnerOnlyAttachmentDownload() throws Exception {
        Map<String, byte[]> objectStore = new ConcurrentHashMap<>();
        ObjectStorageService storage = new ObjectStorageService() {
            @Override
            public String providerName() { return PROVIDER_LOCAL; }
            @Override
            public void putObject(String key, byte[] content, String contentType) { objectStore.put(key, content); }
            @Override
            public StoredObjectData getObject(String key) {
                byte[] bytes = objectStore.get(key);
                return bytes == null ? null : new StoredObjectData(bytes, "application/zip", bytes.length);
            }
            @Override
            public void deleteObject(String key) { objectStore.remove(key); }
            @Override
            public boolean exists(String key) { return objectStore.containsKey(key); }
        };

        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);
        Map<Long, SysMediaFile> mediaDb = new ConcurrentHashMap<>();
        AtomicLong mediaSeq = new AtomicLong(700L);
        when(mediaFileMapper.insert(any(SysMediaFile.class))).thenAnswer(inv -> {
            SysMediaFile f = inv.getArgument(0);
            f.setId(mediaSeq.incrementAndGet());
            mediaDb.put(f.getId(), f);
            return 1;
        });
        when(mediaFileMapper.selectById(any())).thenAnswer(inv -> mediaDb.get(inv.getArgument(0)));

        StorageProperties storageProps = new StorageProperties();
        storageProps.setUrlSigningSecret("test-compliance-secret-at-least-32-chars-0123456");
        MediaUrlSigner signer = new MediaUrlSigner(storageProps.getUrlSigningSecret(), 900L, 7200L, FIXED_CLOCK);
        MediaFileValidator validator = new MediaFileValidator();
        MediaStorageService mediaStorageService = new MediaStorageService(
                storageProps, storage, validator, signer, mediaFileMapper, null, null, null, FIXED_CLOCK);

        // User upload of ZIP still strictly rejected (CR-4)
        assertThatThrownBy(() -> validator.validate(
                "COMPLIANCE_EXPORT", new byte[]{'P', 'K', 0x03, 0x04, 0x14, 0x00}, "x.zip", "STUDENT", false, null))
                .isInstanceOf(BusinessException.class);

        BizDataExportTaskMapper taskMapper = mock(BizDataExportTaskMapper.class);
        when(taskMapper.insert(any(BizDataExportTask.class))).thenAnswer(inv -> {
            inv.<BizDataExportTask>getArgument(0).setId(88L);
            return 1;
        });

        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUser user = new SysUser();
        user.setId(10L);
        user.setUsername("stu10");
        user.setPassword("$2a$10$SUPER_SECRET_BCRYPT_HASH");
        user.setNickname("张三");
        user.setPhone("13800138888");
        user.setEmail("zhangsan@example.com");
        user.setRoleCode("STUDENT");
        user.setTokenVersion(7);
        when(userMapper.selectById(10L)).thenReturn(user);

        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysStudent st = new SysStudent();
        st.setId(20L);
        st.setUserId(10L);
        st.setSchoolId(3L);
        st.setIdCardNo("42010220000101999X");
        st.setIdCardCipher("ENC_CIPHER_SECRET_VALUE");
        st.setIdCardHash("BLIND_INDEX_HMAC_SECRET");
        st.setIdCardMasked("4201**********999X");
        st.setEnrollDate(LocalDate.of(2026, 12, 1));
        st.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(st);

        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        when(coachMapper.selectOne(any())).thenReturn(null);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        when(schoolMapper.selectOne(any())).thenReturn(null);

        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizEnrollment en = new BizEnrollment();
        en.setId(30L);
        en.setSchoolId(3L);
        en.setApplicantName("张三");
        en.setPhone("13800138888");
        en.setIdCardCipher("ENC_ENROLL_SECRET");
        en.setIdCardHash("HASH_ENROLL_SECRET");
        en.setIdCardMasked("4201**********999X");
        en.setStatus("APPROVED");
        when(enrollmentMapper.selectList(any())).thenReturn(List.of(en));

        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        BizAppointment appt = new BizAppointment();
        appt.setId(40L);
        appt.setSubjectType("SUBJECT2");
        appt.setStatus("BOOKED");
        when(apptMapper.selectList(any())).thenReturn(List.of(appt));

        BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);
        BizTraining tr = new BizTraining();
        tr.setId(50L);
        tr.setSubjectType("SUBJECT2");
        tr.setScore(95);
        when(trainingMapper.selectList(any())).thenReturn(List.of(tr));

        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        BizMockExam me = new BizMockExam();
        me.setId(60L);
        me.setUserId(10L);
        me.setSubject(1);
        me.setScore(98);
        when(mockExamMapper.selectList(any())).thenReturn(List.of(me));

        SysLegalDocumentMapper docMapper = mock(SysLegalDocumentMapper.class);
        SysUserConsentLogMapper consentLogMapper = mock(SysUserConsentLogMapper.class);
        ComplianceProperties props = new ComplianceProperties();
        ConsentService consentService = new ConsentService(
                new LegalDocumentService(docMapper, FIXED_CLOCK), consentLogMapper, props, FIXED_CLOCK);

        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        DataExportService exportService = new DataExportService(
                taskMapper, userMapper, studentMapper, coachMapper, schoolMapper,
                enrollmentMapper, mock(BizTuitionOrderMapper.class),
                apptMapper, trainingMapper, mockExamMapper,
                consentService, mediaStorageService, props, om, FIXED_CLOCK);

        DataExportTaskVO vo = exportService.exportMyData(10L);
        assertThat(vo.status()).isEqualTo(DataExportService.STATUS_READY);
        assertThat(vo.mediaFileId()).isEqualTo(701L);
        assertThat(vo.downloadUrl()).startsWith("/api/files/private/701?exp=");
        assertThat(vo.expiresAt()).isEqualTo(LocalDateTime.of(2027, 1, 3, 10, 0));

        // Verify 24h TTL on signed URL
        long exp = Long.parseLong(vo.downloadUrl().split("exp=")[1].split("&")[0]);
        assertThat(exp - FIXED_CLOCK.instant().getEpochSecond()).isEqualTo(86400L);
        String sig = vo.downloadUrl().split("sig=")[1];

        // Inspect ZIP entries & ensure zero secrets leaked
        SysMediaFile storedFile = mediaDb.get(701L);
        byte[] zipBytes = objectStore.get(storedFile.getObjectKey());
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(entries.keySet()).containsExactlyInAnyOrder(
                "profile.json", "enrollments.json", "appointments.json",
                "trainings.json", "mock_exams.json", "consents.json");
        String allContent = String.join("\n", entries.values());
        assertThat(allContent)
                .doesNotContain("SUPER_SECRET_BCRYPT_HASH")
                .doesNotContain("ENC_CIPHER_SECRET_VALUE")
                .doesNotContain("BLIND_INDEX_HMAC_SECRET")
                .doesNotContain("ENC_ENROLL_SECRET")
                .doesNotContain("HASH_ENROLL_SECRET")
                .doesNotContain("42010220000101999X")
                .doesNotContain("13800138888")
                .doesNotContain("tokenVersion")
                .contains("138****8888")
                .contains("4201**********999X");

        // FileStorageController enforces owner-only download & attachment disposition
        FileStorageController controller = new FileStorageController(mediaStorageService, mock(ChatIdentityResolver.class));

        SecurityContextHolder.clearContext();
        assertThat(controller.getPrivateFile(701L, exp, sig, null, null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        SecurityUser otherUser = new SecurityUser();
        otherUser.setId(999L);
        otherUser.setRoleCode("STUDENT");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(otherUser, null, otherUser.getAuthorities()));
        assertThat(controller.getPrivateFile(701L, exp, sig, null, null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        SecurityUser owner = new SecurityUser();
        owner.setId(10L);
        owner.setRoleCode("STUDENT");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(owner, null, owner.getAuthorities()));
        ResponseEntity<byte[]> ownerResp = controller.getPrivateFile(701L, exp, sig, null, null);
        assertThat(ownerResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ownerResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment")
                .contains("ydt-personal-data-20270102100000.zip");
        assertThat(ownerResp.getBody()).isEqualTo(zipBytes);
    }
}
