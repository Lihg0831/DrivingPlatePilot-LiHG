package com.jiakao.ydt.security.crypto;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.EnrollmentController;
import com.jiakao.ydt.controller.UserController;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.UserCommandService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * AC-S1-08: 身份证 AES-256-GCM+AAD 密文落库、HMAC-SHA256 盲索引、4+4 脱敏、无主密钥降级与幂等回填测试。
 */
class PiiCryptoServiceTest {

    private static final String MASTER_KEY_1 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String MASTER_KEY_2 = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptsWithAes256GcmAadComputesDeterministicBlindIndexAndMasksFront4Back4() {
        PiiCryptoService service = new PiiCryptoService(MASTER_KEY_1, false);
        assertThat(service.isMasterKeyConfigured()).isTrue();

        PiiCryptoService.ProtectedIdCard p1 = service.protectIdCard("11010120001212123x", PiiCryptoService.AAD_STUDENT);
        PiiCryptoService.ProtectedIdCard p2 = service.protectIdCard("11010120001212123X", PiiCryptoService.AAD_STUDENT);

        assertThat(p1.masked()).isEqualTo("1101**********123X");
        assertThat(p1.cipher()).startsWith("ENC:v1:");
        assertThat(p1.cipher().split(":")).hasSize(4);
        assertThat(p1.cipher()).isNotEqualTo(p2.cipher()); // random 12-byte GCM IV
        assertThat(p1.hash()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(p1.hash()).isEqualTo(p2.hash()); // deterministic HMAC-SHA256 blind index

        // Round-trip decrypt with matching AAD succeeds
        assertThat(service.decryptIdCard(p1.cipher(), PiiCryptoService.AAD_STUDENT))
                .isEqualTo("11010120001212123X");

        // Wrong AAD must be rejected by GCM auth tag
        assertThatThrownBy(() -> service.decryptIdCard(p1.cipher(), PiiCryptoService.AAD_ENROLLMENT))
                .isInstanceOf(BusinessException.class);

        // Tampered ciphertext must be rejected
        String tampered = p1.cipher().substring(0, p1.cipher().length() - 2) + "AA";
        assertThatThrownBy(() -> service.decryptIdCard(tampered, PiiCryptoService.AAD_STUDENT))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void fallsBackToAgentModelMasterKeyWhenPiiMasterKeyIsBlank() {
        AgentModelConfigProperties agentProps = new AgentModelConfigProperties();
        agentProps.setMasterKey(MASTER_KEY_2);

        PiiCryptoService service = new PiiCryptoService("", true, agentProps);
        assertThat(service.isMasterKeyConfigured()).isTrue();

        PiiCryptoService.ProtectedIdCard p = service.protectIdCard("420102199901011234", PiiCryptoService.AAD_ENROLLMENT);
        assertThat(p.masked()).isEqualTo("4201**********1234");
        assertThat(service.decryptIdCard(p.cipher(), PiiCryptoService.AAD_ENROLLMENT))
                .isEqualTo("420102199901011234");
    }

    @Test
    void devModeWithoutMasterKeyReturnsMaskedOnlyAndFailFastThrowsWhenRequired() {
        PiiCryptoService devService = new PiiCryptoService("", false, new AgentModelConfigProperties());
        assertThat(devService.isMasterKeyConfigured()).isFalse();

        PiiCryptoService.ProtectedIdCard p = devService.protectIdCard("11010120001212123x", PiiCryptoService.AAD_STUDENT);
        assertThat(p.cipher()).isNull();
        assertThat(p.hash()).isNull();
        assertThat(p.masked()).isEqualTo("1101**********123X");
        assertThat(devService.blindIndex("11010120001212123X")).isNull();

        // Resolving masked falls back to legacy plaintext masking
        assertThat(devService.resolveMasked(null, "420102199901011234")).isEqualTo("4201**********1234");
        assertThat(devService.resolveMasked("4201**********1234", "4201**********1234")).isEqualTo("4201**********1234");

        // Fail-fast when pii-require-master-key=true
        assertThatThrownBy(() -> new PiiCryptoService("", true, new AgentModelConfigProperties()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("主密钥");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enrollmentControllerAndUserCommandServiceEncryptIdCardsOnWriteAndMaskLegacyOnRead() {
        PiiCryptoService crypto = new PiiCryptoService(MASTER_KEY_1, false);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        EnrollmentController enrollmentCtrl = new EnrollmentController(enrollmentMapper, crypto);

        SecurityUser school = new SecurityUser(30L, "school10", "", Roles.SCHOOL, 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(school, null, school.getAuthorities()));

        EnrollmentController.EnrollBody body = new EnrollmentController.EnrollBody();
        body.setApplicantName("王五");
        body.setPhone("13900139000");
        body.setIdCard("42010219990101123x");
        enrollmentCtrl.create(body);

        ArgumentCaptor<BizEnrollment> enrollCaptor = ArgumentCaptor.forClass(BizEnrollment.class);
        verify(enrollmentMapper).insert(enrollCaptor.capture());
        BizEnrollment inserted = enrollCaptor.getValue();
        assertThat(inserted.getIdCard()).isEqualTo("4201**********123X");
        assertThat(inserted.getIdCardMasked()).isEqualTo("4201**********123X");
        assertThat(inserted.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(inserted.getIdCardHash()).hasSize(64);
        assertThat(crypto.decryptIdCard(inserted.getIdCardCipher(), PiiCryptoService.AAD_ENROLLMENT))
                .isEqualTo("42010219990101123X");

        // Legacy plaintext row read via page is masked on the fly
        BizEnrollment legacyRow = new BizEnrollment();
        legacyRow.setId(99L);
        legacyRow.setSchoolId(10L);
        legacyRow.setIdCard("110101199808081234");
        when(enrollmentMapper.selectPage(any(), any()))
                .thenReturn(new Page<BizEnrollment>(1, 10, 1).setRecords(List.of(legacyRow)));
        Page<BizEnrollment> page = enrollmentCtrl.page(1, 10, null).getData();
        assertThat(page.getRecords().get(0).getIdCard()).isEqualTo("1101**********1234");
        assertThat(page.getRecords().get(0).getIdCardMasked()).isEqualTo("1101**********1234");

        // UserCommandService.createStudent encrypts ID card
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("$2a$encoded");
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(88L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));

        UserCommandService userCmd = new UserCommandService(
                userMapper, coachMapper, studentMapper, encoder, null, crypto, null);
        UserController.CreateStudentBody stuBody = new UserController.CreateStudentBody();
        stuBody.setUsername("stu_pii");
        stuBody.setPassword("pass123");
        stuBody.setIdCardNo("31010120010101999x");
        userCmd.createStudent(school, stuBody);

        ArgumentCaptor<SysStudent> stuCaptor = ArgumentCaptor.forClass(SysStudent.class);
        verify(studentMapper).insert(stuCaptor.capture());
        assertThat(stuCaptor.getValue().getIdCardNo()).isEqualTo("3101**********999X");
        assertThat(stuCaptor.getValue().getIdCardMasked()).isEqualTo("3101**********999X");
        assertThat(stuCaptor.getValue().getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(stuCaptor.getValue().getIdCardHash()).hasSize(64);
    }

    @Test
    void backfillBatchEncryptsLegacyPlaintextRowsIdempotentlyAndCapsAt500() {
        PiiCryptoService crypto = new PiiCryptoService(MASTER_KEY_1, false);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        PiiBackfillService backfillService = new PiiBackfillService(studentMapper, enrollmentMapper, crypto);

        SysStudent legacyStudent = new SysStudent();
        legacyStudent.setId(10L);
        legacyStudent.setIdCardNo("11010120001212123x");

        SysStudent alreadyMaskedStudent = new SysStudent();
        alreadyMaskedStudent.setId(11L);
        alreadyMaskedStudent.setIdCardNo("4201**********1234");
        alreadyMaskedStudent.setIdCardMasked("4201**********1234");

        BizEnrollment legacyEnrollment = new BizEnrollment();
        legacyEnrollment.setId(20L);
        legacyEnrollment.setIdCard("420100200001011234");

        when(studentMapper.selectList(any())).thenReturn(List.of(legacyStudent, alreadyMaskedStudent));
        when(enrollmentMapper.selectList(any())).thenReturn(List.of(legacyEnrollment));

        PiiBackfillService.PiiBackfillResultVO res = backfillService.backfillBatch(9999);

        assertThat(res.studentsScanned()).isEqualTo(2);
        assertThat(res.studentsMigrated()).isEqualTo(1);
        assertThat(res.enrollmentsScanned()).isEqualTo(1);
        assertThat(res.enrollmentsMigrated()).isEqualTo(1);
        assertThat(res.totalMigrated()).isEqualTo(2);
        assertThat(res.hasMore()).isFalse();

        assertThat(legacyStudent.getIdCardNo()).isEqualTo("1101**********123X");
        assertThat(legacyStudent.getIdCardMasked()).isEqualTo("1101**********123X");
        assertThat(legacyStudent.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(legacyStudent.getIdCardHash()).hasSize(64);
        assertThat(crypto.decryptIdCard(legacyStudent.getIdCardCipher(), PiiCryptoService.AAD_STUDENT))
                .isEqualTo("11010120001212123X");

        assertThat(legacyEnrollment.getIdCard()).isEqualTo("4201**********1234");
        assertThat(legacyEnrollment.getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(legacyEnrollment.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(legacyEnrollment.getIdCardHash()).hasSize(64);
        assertThat(crypto.decryptIdCard(legacyEnrollment.getIdCardCipher(), PiiCryptoService.AAD_ENROLLMENT))
                .isEqualTo("420100200001011234");

        // Already masked student was skipped (idempotent)
        verify(studentMapper, times(1)).updateById(legacyStudent);
        verify(studentMapper, never()).updateById(alreadyMaskedStudent);
        verify(enrollmentMapper, times(1)).updateById(legacyEnrollment);

        // Without master key, backfill fails clearly
        PiiCryptoService noKey = new PiiCryptoService("", false);
        PiiBackfillService noKeyBackfill = new PiiBackfillService(studentMapper, enrollmentMapper, noKey);
        assertThatThrownBy(() -> noKeyBackfill.backfillBatch(100))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("主密钥");
    }
}
