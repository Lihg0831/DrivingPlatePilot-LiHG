package com.jiakao.ydt.compliance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.AccountDeletionRequest;
import com.jiakao.ydt.compliance.dto.AccountDeletionStatusVO;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeRequest;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeVO;
import com.jiakao.ydt.compliance.entity.BizAccountDeletionRequest;
import com.jiakao.ydt.compliance.mapper.BizAccountDeletionRequestMapper;
import com.jiakao.ydt.compliance.service.AccountDeletionScheduler;
import com.jiakao.ydt.compliance.service.AccountDeletionService;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.insurance.mapper.BizInsuranceClaimMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.VerificationChannel;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.sms.service.SmsOtpService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountDeletionTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-02T09:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initMyBatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, BizAccountDeletionRequest.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, BizTuitionOrder.class);
        TableInfoHelper.initTableInfo(assistant, BizEnrollment.class);
        TableInfoHelper.initTableInfo(assistant, BizChatMessage.class);
    }

    @Test
    void blocksAdminUnboundSchoolWithUnsettledLedgerOrActiveStudentsAndStudentObligations() {
        BizAccountDeletionRequestMapper reqMapper = mock(BizAccountDeletionRequestMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        BizSchoolLedgerMapper ledgerMapper = mock(BizSchoolLedgerMapper.class);
        BizInsuranceClaimMapper claimMapper = mock(BizInsuranceClaimMapper.class);
        SmsOtpService smsOtpService = mock(SmsOtpService.class);

        AccountDeletionService service = new AccountDeletionService(
                reqMapper, userMapper, studentMapper, coachMapper, schoolMapper, enrollmentMapper,
                orderMapper, billMapper, refundMapper, ledgerMapper, claimMapper, null,
                smsOtpService, null, new SecurityStateStore(), null, null,
                new BCryptPasswordEncoder(), new ComplianceProperties(), FIXED_CLOCK);

        // 1. Admin blocked
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setRoleCode(Roles.ADMIN);
        admin.setPhone("13800000001");
        admin.setStatus(1);
        when(userMapper.selectById(1L)).thenReturn(admin);

        AccountDeletionRequest req = new AccountDeletionRequest();
        req.setChannel("SMS_OTP");
        req.setCode("123456");
        assertThatThrownBy(() -> service.requestDeletion(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("管理员账号不支持自助注销");

        // 2. Unbound phone & email blocked
        SysUser unbound = new SysUser();
        unbound.setId(2L);
        unbound.setRoleCode(Roles.STUDENT);
        unbound.setStatus(1);
        when(userMapper.selectById(2L)).thenReturn(unbound);
        assertThatThrownBy(() -> service.requestDeletion(2L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("绑定手机号或邮箱");

        // 3. School with unsettled ledger blocked
        SysUser schoolUser = new SysUser();
        schoolUser.setId(3L);
        schoolUser.setRoleCode(Roles.SCHOOL);
        schoolUser.setSchoolId(30L);
        schoolUser.setPhone("13800000003");
        schoolUser.setStatus(1);
        when(userMapper.selectById(3L)).thenReturn(schoolUser);
        SysSchool school = new SysSchool();
        school.setId(30L);
        when(schoolMapper.selectOne(any())).thenReturn(school);
        when(ledgerMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(3L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未结清的分账台账");

        // 4. School with active students blocked
        when(ledgerMapper.selectCount(any())).thenReturn(0L);
        when(studentMapper.selectCount(any())).thenReturn(2L);
        assertThatThrownBy(() -> service.requestDeletion(3L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("在读未结业学员");

        // 5. Student with unpaid bill blocked
        SysUser student = new SysUser();
        student.setId(4L);
        student.setRoleCode(Roles.STUDENT);
        student.setPhone("13800000004");
        student.setStatus(1);
        when(userMapper.selectById(4L)).thenReturn(student);
        when(reqMapper.selectOne(any())).thenReturn(null);
        when(billMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(4L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未支付的学费账单");

        // 6. Student with active refund blocked
        when(billMapper.selectCount(any())).thenReturn(0L);
        when(refundMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(4L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("退款申请");

        // 7. Student with active claim blocked
        when(refundMapper.selectCount(any())).thenReturn(0L);
        when(claimMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(4L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("考试险理赔");
    }

    @Test
    void supportsEmailOtpRequestCancelAndDueCooldownIdempotentAnonymization() {
        BizAccountDeletionRequestMapper reqMapper = mock(BizAccountDeletionRequestMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        BizInsuranceClaimMapper claimMapper = mock(BizInsuranceClaimMapper.class);
        BizChatMessageMapper chatMsgMapper = mock(BizChatMessageMapper.class);
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        ChatSessionEvictor chatSessionEvictor = mock(ChatSessionEvictor.class);

        AtomicReference<String> capturedOtp = new AtomicReference<>();
        VerificationChannelRouter channelRouter = new VerificationChannelRouter(null, null, true) {
            @Override
            public void sendEmailCode(VerificationMessage msg) {
                capturedOtp.set(msg.code());
            }
        };

        AccountDeletionService service = new AccountDeletionService(
                reqMapper, userMapper, studentMapper, coachMapper, schoolMapper, enrollmentMapper,
                orderMapper, billMapper, refundMapper, null, claimMapper, chatMsgMapper,
                null, channelRouter, new SecurityStateStore(), refreshTokenService, chatSessionEvictor,
                new BCryptPasswordEncoder(), new ComplianceProperties(), FIXED_CLOCK);

        SysUser studentUser = new SysUser();
        studentUser.setId(55L);
        studentUser.setUsername("stu55");
        studentUser.setNickname("李同学");
        studentUser.setPhone("13900000055");
        studentUser.setEmail("stu55@example.com");
        studentUser.setRoleCode(Roles.STUDENT);
        studentUser.setTokenVersion(2);
        studentUser.setStatus(1);
        when(userMapper.selectById(55L)).thenReturn(studentUser);

        SysStudent st = new SysStudent();
        st.setId(505L);
        st.setUserId(55L);
        st.setIdCardHash("hash55");
        when(studentMapper.selectOne(any())).thenReturn(st);

        DeletionSendCodeRequest sendReq = new DeletionSendCodeRequest();
        sendReq.setChannel("EMAIL_OTP");
        DeletionSendCodeVO sendVO = service.sendDeletionCode(55L, sendReq, "127.0.0.1");
        assertThat(sendVO.channel()).isEqualTo("EMAIL_OTP");
        assertThat(sendVO.maskedTarget()).isEqualTo("st***@example.com");
        assertThat(capturedOtp.get()).matches("\\d{6}");

        when(reqMapper.selectOne(any())).thenReturn(null);
        when(billMapper.selectCount(any())).thenReturn(0L);
        when(refundMapper.selectCount(any())).thenReturn(0L);
        when(claimMapper.selectCount(any())).thenReturn(0L);
        AtomicReference<BizAccountDeletionRequest> storedReq = new AtomicReference<>();
        when(reqMapper.insert(any(BizAccountDeletionRequest.class))).thenAnswer(inv -> {
            BizAccountDeletionRequest r = inv.getArgument(0);
            r.setId(901L);
            storedReq.set(r);
            return 1;
        });

        AccountDeletionRequest delReq = new AccountDeletionRequest();
        delReq.setChannel("EMAIL_OTP");
        delReq.setCode(capturedOtp.get());
        delReq.setReason("不再使用");
        AccountDeletionStatusVO requested = service.requestDeletion(55L, delReq);
        assertThat(requested.status()).isEqualTo("PENDING_COOLDOWN");
        assertThat(requested.cooldownUntil()).isEqualTo(LocalDateTime.of(2027, 1, 9, 9, 0));
        assertThat(requested.canCancel()).isTrue();

        // Cancel during cooldown
        when(reqMapper.selectOne(any())).thenReturn(storedReq.get());
        AccountDeletionStatusVO cancelled = service.cancelDeletion(55L);
        assertThat(cancelled.status()).isEqualTo("CANCELLED");

        // Re-set to due PENDING_COOLDOWN and run scheduler
        BizAccountDeletionRequest due = new BizAccountDeletionRequest();
        due.setId(902L);
        due.setUserId(55L);
        due.setStatus(AccountDeletionService.STATUS_PENDING_COOLDOWN);
        due.setCooldownUntil(LocalDateTime.of(2027, 1, 2, 8, 59));
        when(reqMapper.selectList(any())).thenReturn(List.of(due));
        when(reqMapper.selectById(902L)).thenReturn(due);
        when(orderMapper.selectList(any())).thenReturn(List.of());

        AccountDeletionScheduler scheduler = new AccountDeletionScheduler(reqMapper, service, FIXED_CLOCK);
        int processed = scheduler.processDueDeletions();
        assertThat(processed).isEqualTo(1);
        assertThat(due.getStatus()).isEqualTo("COMPLETED");
        assertThat(due.getExecutedAt()).isEqualTo(LocalDateTime.of(2027, 1, 2, 9, 0));

        verify(userMapper).update(isNull(), any());
        verify(studentMapper).update(isNull(), any());
        verify(coachMapper).update(isNull(), any());
        verify(orderMapper).update(isNull(), any());
        verify(chatMsgMapper).update(isNull(), any());
        verify(refreshTokenService).revokeAllForUser(55L);
        verify(chatSessionEvictor).evictIdentity("USER:55", "账号已注销");

        // Idempotent second execution returns false and does not re-anonymize
        assertThat(service.anonymizeUserAccount(due)).isFalse();
        verify(refreshTokenService, times(1)).revokeAllForUser(55L);
    }
}
