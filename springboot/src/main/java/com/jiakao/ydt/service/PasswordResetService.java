package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.PasswordResetCodeRequest;
import com.jiakao.ydt.dto.PasswordResetRequest;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.sms.service.SmsOtpService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 邮箱验证码找回密码服务（§4.3 / AC-S1-06）：
 * 发码前强制限流 + SVG 图形验证码；仅存 6 位验证码 SHA-256 哈希（5 分钟 TTL、最多 5 次误试）；
 * 重置强制新密码 >= 8 位含字母与数字，并立即递增 token_version、吊销全部 Refresh Token 与踢线 WS。
 */
@Slf4j
@Service
public class PasswordResetService {

    private static final String CODE_KEY_PREFIX = "sec:pwdreset:code:";
    private static final String ATTEMPTS_KEY_PREFIX = "sec:pwdreset:att:";
    private static final Pattern HAS_LETTER = Pattern.compile("[A-Za-z]");
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final SecurityStateStore stateStore;
    private final SvgCaptchaService captchaService;
    private final PublicRateLimitGuard rateLimitGuard;
    private final VerificationChannelRouter channelRouter;
    private final RefreshTokenService refreshTokenService;
    private final ChatSessionEvictor chatSessionEvictor;
    @Nullable
    private final SmsOtpService smsOtpService;
    private final int resetCodeTtlSeconds;
    private final int resetCodeMaxAttempts;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public PasswordResetService(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            SecurityStateStore stateStore,
            SvgCaptchaService captchaService,
            PublicRateLimitGuard rateLimitGuard,
            VerificationChannelRouter channelRouter,
            RefreshTokenService refreshTokenService,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            ObjectProvider<SmsOtpService> smsOtpServiceProvider,
            @Value("${app.security.reset-code-ttl-seconds:300}") int resetCodeTtlSeconds,
            @Value("${app.security.reset-code-max-attempts:5}") int resetCodeMaxAttempts) {
        this(userMapper, passwordEncoder, stateStore, captchaService, rateLimitGuard, channelRouter,
                refreshTokenService,
                chatSessionEvictorProvider == null ? null : chatSessionEvictorProvider.getIfAvailable(),
                smsOtpServiceProvider == null ? null : smsOtpServiceProvider.getIfAvailable(),
                resetCodeTtlSeconds, resetCodeMaxAttempts);
    }

    public PasswordResetService(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            SecurityStateStore stateStore,
            SvgCaptchaService captchaService,
            PublicRateLimitGuard rateLimitGuard,
            VerificationChannelRouter channelRouter,
            RefreshTokenService refreshTokenService,
            ChatSessionEvictor chatSessionEvictor,
            int resetCodeTtlSeconds,
            int resetCodeMaxAttempts) {
        this(userMapper, passwordEncoder, stateStore, captchaService, rateLimitGuard, channelRouter,
                refreshTokenService, chatSessionEvictor, null, resetCodeTtlSeconds, resetCodeMaxAttempts);
    }

    public PasswordResetService(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            SecurityStateStore stateStore,
            SvgCaptchaService captchaService,
            PublicRateLimitGuard rateLimitGuard,
            VerificationChannelRouter channelRouter,
            RefreshTokenService refreshTokenService,
            ChatSessionEvictor chatSessionEvictor,
            @Nullable SmsOtpService smsOtpService,
            int resetCodeTtlSeconds,
            int resetCodeMaxAttempts) {
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder");
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        this.captchaService = Objects.requireNonNull(captchaService, "captchaService");
        this.rateLimitGuard = rateLimitGuard;
        this.channelRouter = Objects.requireNonNull(channelRouter, "channelRouter");
        this.refreshTokenService = refreshTokenService;
        this.chatSessionEvictor = chatSessionEvictor;
        this.smsOtpService = smsOtpService;
        this.resetCodeTtlSeconds = Math.max(60, resetCodeTtlSeconds);
        this.resetCodeMaxAttempts = Math.max(1, resetCodeMaxAttempts);
    }

    public void sendResetCode(PasswordResetCodeRequest req, String clientIp) {
        if (req == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        String channel = normalizeChannel(req.getChannel());
        String username = normalizeUsername(req.getUsername());
        if ("SMS".equals(channel)) {
            sendSmsResetCode(username, req, clientIp);
            return;
        }
        String email = normalizeEmail(req.getEmail());
        if (email.isEmpty()) {
            throw new BusinessException(400, "绑定邮箱不能为空");
        }
        // 先做 IP 级基础频控防图形码爆破，但必须先通过 SVG 验证码再扣减目标邮箱的 60 秒冷却配额，
        // 避免输错一次图形码误触发 60 秒锁定或遭跨 IP 恶意占满受害者邮箱冷却（#26 P1）
        if (rateLimitGuard != null) {
            rateLimitGuard.checkCaptchaByIp(clientIp);
        }
        if (!captchaService.verifyAndConsume(req.getCaptchaId(), req.getCaptchaCode())) {
            throw new BusinessException(ResultCode.CAPTCHA_REQUIRED.getCode(), "图形验证码错误或已过期，请重新输入");
        }
        if (rateLimitGuard != null) {
            rateLimitGuard.checkPasswordResetCode(clientIp, email);
        }

        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (user == null
                || !Objects.equals(user.getStatus(), 1)
                || user.getEmail() == null
                || user.getEmail().isBlank()
                || !user.getEmail().trim().equalsIgnoreCase(email)) {
            throw new BusinessException(400, "账号或绑定邮箱不匹配，请核对后重试");
        }

        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        String codeHash = RefreshTokenService.sha256Hex(code);
        String cKey = codeKey(username, email);
        String aKey = attemptsKey(username, email);

        stateStore.put(cKey, codeHash, Duration.ofSeconds(resetCodeTtlSeconds));
        stateStore.delete(aKey);
        try {
            int expireMinutes = Math.max(1, (resetCodeTtlSeconds + 59) / 60);
            channelRouter.sendEmailCode(VerificationMessage.passwordResetCode(email, code, expireMinutes));
        } catch (RuntimeException ex) {
            stateStore.delete(cKey);
            throw ex;
        }
    }

    private void sendSmsResetCode(String username, PasswordResetCodeRequest req, String clientIp) {
        if (smsOtpService == null) {
            throw new BusinessException(500, "短信验证码服务暂不可用");
        }
        String phone = SmsOtpService.normalizePhone(req.getPhone());
        if (rateLimitGuard != null) {
            rateLimitGuard.checkCaptchaByIp(clientIp);
        }
        if (!captchaService.verifyAndConsume(req.getCaptchaId(), req.getCaptchaCode())) {
            throw new BusinessException(ResultCode.CAPTCHA_REQUIRED.getCode(), "图形验证码错误或已过期，请重新输入");
        }
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        String userPhone = normalizeUserPhoneOrNull(user == null ? null : user.getPhone());
        if (user == null || !Objects.equals(user.getStatus(), 1) || !phone.equals(userPhone)) {
            throw new BusinessException(400, "账号或绑定手机号不匹配，请核对后重试");
        }
        smsOtpService.issueAndSendOtpAfterCaptcha("PASSWORD_RESET", phone, clientIp);
    }

    @AuditLog(
            module = "AUTH",
            action = "PASSWORD_RESET",
            resourceType = "USER",
            resourceIdSpel = "#req?.username",
            summarySpel = "'验证码重置密码: ' + (#req?.username ?: '') + ' (' + (#req?.channel ?: 'EMAIL') + ')'")
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(PasswordResetRequest req, String clientIp) {
        if (req == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        if (rateLimitGuard != null) {
            rateLimitGuard.checkPasswordResetByIp(clientIp);
        }
        validateStrongPassword(req.getNewPassword());

        String channel = normalizeChannel(req.getChannel());
        String username = normalizeUsername(req.getUsername());
        if ("SMS".equals(channel)) {
            resetPasswordBySms(username, req);
            return;
        }

        String email = normalizeEmail(req.getEmail());
        if (email.isEmpty()) {
            throw new BusinessException(400, "绑定邮箱不能为空");
        }
        String cKey = codeKey(username, email);
        String aKey = attemptsKey(username, email);

        Optional<String> expectedHashOpt = stateStore.get(cKey);
        if (expectedHashOpt.isEmpty()) {
            throw new BusinessException(400, "邮箱验证码无效或已过期，请重新获取");
        }
        String submittedCode = req.getCode() == null ? "" : req.getCode().trim();
        String submittedHash = RefreshTokenService.sha256Hex(submittedCode);
        boolean matched = MessageDigest.isEqual(
                expectedHashOpt.get().getBytes(StandardCharsets.UTF_8),
                submittedHash.getBytes(StandardCharsets.UTF_8));
        if (!matched) {
            long attempts = stateStore.incrementWithWindow(aKey, Duration.ofSeconds(resetCodeTtlSeconds));
            if (attempts >= resetCodeMaxAttempts) {
                stateStore.delete(cKey);
                stateStore.delete(aKey);
                throw new BusinessException(400, "邮箱验证码错误次数过多，已失效，请重新获取");
            }
            throw new BusinessException(400, "邮箱验证码错误，请核对后重试");
        }

        // 验证码校验通过立即销毁
        stateStore.delete(cKey);
        stateStore.delete(aKey);

        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (user == null
                || !Objects.equals(user.getStatus(), 1)
                || user.getEmail() == null
                || !user.getEmail().trim().equalsIgnoreCase(email)) {
            throw new BusinessException(400, "账号或绑定邮箱不匹配，请核对后重试");
        }

        applyNewPasswordAndRevokeSessions(user, req.getNewPassword());
    }

    private void resetPasswordBySms(String username, PasswordResetRequest req) {
        if (smsOtpService == null) {
            throw new BusinessException(500, "短信验证码服务暂不可用");
        }
        String phone = SmsOtpService.normalizePhone(req.getPhone());
        smsOtpService.verifyAndConsumeOtp("PASSWORD_RESET", phone, req.getCode());

        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        String userPhone = normalizeUserPhoneOrNull(user == null ? null : user.getPhone());
        if (user == null || !Objects.equals(user.getStatus(), 1) || !phone.equals(userPhone)) {
            throw new BusinessException(400, "账号或绑定手机号不匹配，请核对后重试");
        }

        applyNewPasswordAndRevokeSessions(user, req.getNewPassword());
    }

    private void applyNewPasswordAndRevokeSessions(SysUser user, String newPassword) {
        user.setPassword(passwordEncoder.encode(newPassword));
        int nextVersion = (user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1;
        user.setTokenVersion(nextVersion);
        userMapper.updateById(user);

        if (refreshTokenService != null) {
            refreshTokenService.revokeAllForUser(user.getId());
        }
        if (chatSessionEvictor != null) {
            try {
                chatSessionEvictor.evictIdentity("USER:" + user.getId(), "密码已重置，请重新登录");
            } catch (RuntimeException ex) {
                log.warn("password_reset_evict_ws_failed userId={} errorType={}",
                        user.getId(), ex.getClass().getSimpleName());
            }
        }
    }

    private static String normalizeChannel(String rawChannel) {
        if (rawChannel == null || rawChannel.isBlank()) {
            return "EMAIL";
        }
        String upper = rawChannel.trim().toUpperCase(Locale.ROOT);
        if (!"EMAIL".equals(upper) && !"SMS".equals(upper)) {
            throw new BusinessException(400, "仅支持 EMAIL 或 SMS 验证通道");
        }
        return upper;
    }

    private static String normalizeUserPhoneOrNull(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            return null;
        }
        try {
            return SmsOtpService.normalizePhone(rawPhone);
        } catch (BusinessException ex) {
            return rawPhone.trim();
        }
    }

    public static String codeKey(String username, String email) {
        return CODE_KEY_PREFIX + normalizeUsername(username).toLowerCase(Locale.ROOT) + ":" + normalizeEmail(email);
    }

    public static String attemptsKey(String username, String email) {
        return ATTEMPTS_KEY_PREFIX + normalizeUsername(username).toLowerCase(Locale.ROOT) + ":" + normalizeEmail(email);
    }

    private static void validateStrongPassword(String newPassword) {
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 64) {
            throw new BusinessException(400, "新密码需至少 8 位且不超过 64 位，并同时包含字母和数字");
        }
        if (!HAS_LETTER.matcher(newPassword).find() || !HAS_DIGIT.matcher(newPassword).find()) {
            throw new BusinessException(400, "新密码需至少 8 位且同时包含字母和数字");
        }
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim();
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
