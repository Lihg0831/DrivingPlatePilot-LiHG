package com.jiakao.ydt.security.verify;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.PasswordResetCodeRequest;
import com.jiakao.ydt.dto.PasswordResetRequest;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.service.PasswordResetService;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Method;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PasswordResetAndMailChannelTest {

    private SysUserMapper userMapper;
    private PasswordEncoder passwordEncoder;
    private SecurityStateStore stateStore;
    private SvgCaptchaService captchaService;
    private PublicRateLimitGuard rateLimitGuard;
    private RefreshTokenService refreshTokenService;
    private ChatSessionEvictor chatSessionEvictor;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "pwd-reset-test");
        assistant.setCurrentNamespace(PasswordResetAndMailChannelTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        passwordEncoder = new BCryptPasswordEncoder();
        stateStore = new SecurityStateStore();
        captchaService = new SvgCaptchaService(stateStore, 180);
        rateLimitGuard = new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());
        refreshTokenService = mock(RefreshTokenService.class);
        chatSessionEvictor = mock(ChatSessionEvictor.class);
    }

    @Test
    void smtpChannelIsReadyWhenConfiguredAndSendsUtf8HtmlMimeMessage() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mime = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mime);

        SmtpEmailVerificationChannel smtp = new SmtpEmailVerificationChannel(
                mailSender, "123456@qq.com", "qq-auth-code-16", "123456@qq.com");
        DevLogVerificationChannel devLog = new DevLogVerificationChannel();
        VerificationChannelRouter router = new VerificationChannelRouter(smtp, devLog, true);

        assertThat(smtp.isReady()).isTrue();
        assertThat(router.resolveEmailChannel()).isSameAs(smtp);

        router.sendEmailCode(VerificationMessage.passwordResetCode("student@qq.com", "654321", 5));

        verify(mailSender).send(mime);
        assertThat(mime.getSubject()).contains("验证码");
        assertThat(mime.getAllRecipients()[0].toString()).isEqualTo("student@qq.com");
    }

    @Test
    void routerFallsBackToDevLogWhenUnconfiguredAndRejectsWhenFallbackDisabled() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        SmtpEmailVerificationChannel unconfiguredSmtp = new SmtpEmailVerificationChannel(mailSender, "", "", "");
        DevLogVerificationChannel devLog = new DevLogVerificationChannel();

        assertThat(unconfiguredSmtp.isReady()).isFalse();

        VerificationChannelRouter fallbackRouter = new VerificationChannelRouter(unconfiguredSmtp, devLog, true);
        assertThat(fallbackRouter.resolveEmailChannel()).isSameAs(devLog);
        fallbackRouter.sendEmailCode(VerificationMessage.passwordResetCode("u@qq.com", "123456", 5));
        verifyNoInteractions(mailSender);

        VerificationChannelRouter strictRouter = new VerificationChannelRouter(unconfiguredSmtp, devLog, false);
        assertThatThrownBy(strictRouter::resolveEmailChannel)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(500));

        AliyunSmsVerificationChannel smsChannel = new AliyunSmsVerificationChannel(false, "", "", "");
        assertThat(smsChannel.channelType()).isEqualTo("ALIYUN_SMS");
        assertThat(smsChannel.isReady()).isFalse();
    }

    @Test
    void resetFlowEnforcesCaptchaRateLimitMatchingEmailHashedCodeAttemptCapAndSessionRevocation() throws Exception {
        // Verify @AuditLog annotation exists on resetPassword
        Method resetMethod = PasswordResetService.class.getMethod("resetPassword", PasswordResetRequest.class, String.class);
        AuditLog auditLog = resetMethod.getAnnotation(AuditLog.class);
        assertThat(auditLog).isNotNull();
        assertThat(auditLog.module()).isEqualTo("AUTH");
        assertThat(auditLog.action()).isEqualTo("PASSWORD_RESET");

        AtomicReference<VerificationMessage> sentMessage = new AtomicReference<>();
        VerificationChannelRouter router = mock(VerificationChannelRouter.class);
        doAnswer(inv -> {
            sentMessage.set(inv.getArgument(0));
            return null;
        }).when(router).sendEmailCode(any());

        PasswordResetService service = new PasswordResetService(
                userMapper, passwordEncoder, stateStore, captchaService,
                rateLimitGuard, router, refreshTokenService, chatSessionEvictor, 300, 5);

        SysUser user = new SysUser();
        user.setId(55L);
        user.setUsername("stu55");
        user.setEmail("real55@qq.com");
        user.setPassword(passwordEncoder.encode("oldPass123"));
        user.setRoleCode(Roles.STUDENT);
        user.setStatus(1);
        user.setTokenVersion(3);
        when(userMapper.selectOne(any())).thenReturn(user);

        // 1) Invalid captcha rejected with 4011 WITHOUT consuming 60s email cooldown on real55@qq.com
        PasswordResetCodeRequest badCapReq = new PasswordResetCodeRequest();
        badCapReq.setUsername("stu55");
        badCapReq.setEmail("real55@qq.com");
        badCapReq.setCaptchaId("no-such-id");
        badCapReq.setCaptchaCode("999");
        assertThatThrownBy(() -> service.sendResetCode(badCapReq, "198.51.100.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.CAPTCHA_REQUIRED.getCode()));

        // 2) Mismatched email returns generic 400 without leaking real email
        var capMismatch = captchaService.generate();
        PasswordResetCodeRequest mismatchReq = new PasswordResetCodeRequest();
        mismatchReq.setUsername("stu55");
        mismatchReq.setEmail("wrong@qq.com");
        mismatchReq.setCaptchaId(capMismatch.getCaptchaId());
        mismatchReq.setCaptchaCode(stateStore.get("sec:captcha:" + capMismatch.getCaptchaId()).orElseThrow());
        assertThatThrownBy(() -> service.sendResetCode(mismatchReq, "198.51.100.2"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("账号或绑定邮箱不匹配，请核对后重试")
                .hasMessageNotContaining("real55@qq.com");

        // 3) Same email (real55@qq.com) immediately succeeds once valid SVG captcha is supplied
        var capOk = captchaService.generate();
        PasswordResetCodeRequest okCodeReq = new PasswordResetCodeRequest();
        okCodeReq.setUsername("stu55");
        okCodeReq.setEmail("REAL55@qq.com");
        okCodeReq.setCaptchaId(capOk.getCaptchaId());
        okCodeReq.setCaptchaCode(stateStore.get("sec:captcha:" + capOk.getCaptchaId()).orElseThrow());
        service.sendResetCode(okCodeReq, "198.51.100.1");

        // 3b) Immediate repeat within 60s for same email after valid captcha is rate-limited (429)
        var capRepeat = captchaService.generate();
        PasswordResetCodeRequest repeatReq = new PasswordResetCodeRequest();
        repeatReq.setUsername("stu55");
        repeatReq.setEmail("real55@qq.com");
        repeatReq.setCaptchaId(capRepeat.getCaptchaId());
        repeatReq.setCaptchaCode(stateStore.get("sec:captcha:" + capRepeat.getCaptchaId()).orElseThrow());
        assertThatThrownBy(() -> service.sendResetCode(repeatReq, "198.51.100.9"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        assertThat(sentMessage.get()).isNotNull();
        String code = sentMessage.get().code();
        assertThat(code).matches("\\d{6}");
        String storedHash = stateStore.get(PasswordResetService.codeKey("stu55", "real55@qq.com")).orElseThrow();
        assertThat(storedHash).isEqualTo(RefreshTokenService.sha256Hex(code)).isNotEqualTo(code);

        // 4) Weak newPassword (< 8 or digits-only) rejected
        PasswordResetRequest weakReq = new PasswordResetRequest();
        weakReq.setUsername("stu55");
        weakReq.setEmail("real55@qq.com");
        weakReq.setCode(code);
        weakReq.setNewPassword("12345678");
        assertThatThrownBy(() -> service.resetPassword(weakReq, "198.51.100.3"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("8");

        // 5) 5 wrong code attempts invalidate stored code
        PasswordResetRequest wrongCodeReq = new PasswordResetRequest();
        wrongCodeReq.setUsername("stu55");
        wrongCodeReq.setEmail("real55@qq.com");
        wrongCodeReq.setCode(code.equals("000000") ? "111111" : "000000");
        wrongCodeReq.setNewPassword("StrongPass99");
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.resetPassword(wrongCodeReq, "198.51.100.3"))
                    .isInstanceOf(BusinessException.class);
        }
        assertThat(stateStore.get(PasswordResetService.codeKey("stu55", "real55@qq.com"))).isEmpty();

        // 6) Re-issue fresh code (using different guard / bypassing cooldown via direct store) and reset succeeds
        stateStore.put(PasswordResetService.codeKey("stu55", "real55@qq.com"),
                RefreshTokenService.sha256Hex("888999"), java.time.Duration.ofSeconds(300));
        PasswordResetRequest resetReq = new PasswordResetRequest();
        resetReq.setUsername("stu55");
        resetReq.setEmail("real55@qq.com");
        resetReq.setCode("888999");
        resetReq.setNewPassword("NewStrong99");

        service.resetPassword(resetReq, "198.51.100.4");

        assertThat(passwordEncoder.matches("NewStrong99", user.getPassword())).isTrue();
        assertThat(user.getTokenVersion()).isEqualTo(4);
        verify(userMapper).updateById(user);
        verify(refreshTokenService).revokeAllForUser(55L);
        verify(chatSessionEvictor).evictIdentity(eq("USER:55"), anyString());
        assertThat(stateStore.get(PasswordResetService.codeKey("stu55", "real55@qq.com"))).isEmpty();
    }
}
