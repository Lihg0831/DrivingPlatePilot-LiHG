package com.jiakao.ydt.security.ratelimit;

import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * 非 AI 公共接口与高频写接口统一限流守卫（§4.4 / AC-S1-07）。
 * 客户端 IP 统一复用 {@link ChatIdentityResolver#extractClientIp(HttpServletRequest)} 可信代理语义。
 */
@Component
public class PublicRateLimitGuard {

    private static final Duration ONE_MINUTE = Duration.ofMinutes(1);
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);
    private static final Duration ONE_HOUR = Duration.ofHours(1);

    private final RateLimitCounterStore counterStore;
    private final PublicRateLimitProperties properties;

    @Autowired
    public PublicRateLimitGuard(RateLimitCounterStore counterStore, PublicRateLimitProperties properties) {
        this.counterStore = Objects.requireNonNull(counterStore, "counterStore");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public String resolveClientIp(HttpServletRequest request) {
        return normalizeKey(ChatIdentityResolver.extractClientIp(request));
    }

    public void checkLogin(HttpServletRequest request) {
        checkLoginByIp(resolveClientIp(request));
    }

    public void checkLoginByIp(String clientIp) {
        checkCustom(
                "auth-login",
                "ip:" + normalizeKey(clientIp),
                properties.getLoginPerMinute(),
                ONE_MINUTE,
                "登录请求过于频繁，请稍后再试");
    }

    public void checkRegister(HttpServletRequest request) {
        checkRegisterByIp(resolveClientIp(request));
    }

    public void checkRegisterByIp(String clientIp) {
        checkCustom(
                "auth-register",
                "ip:" + normalizeKey(clientIp),
                properties.getRegisterPerTenMinutes(),
                TEN_MINUTES,
                "注册请求过于频繁，请稍后再试");
    }

    public void checkCaptcha(HttpServletRequest request) {
        checkCaptchaByIp(resolveClientIp(request));
    }

    public void checkCaptchaByIp(String clientIp) {
        checkCustom(
                "auth-captcha",
                "ip:" + normalizeKey(clientIp),
                properties.getCaptchaPerMinute(),
                ONE_MINUTE,
                "验证码获取过于频繁，请稍后再试");
    }

    public void checkPasswordResetCode(HttpServletRequest request, String email) {
        checkPasswordResetCode(resolveClientIp(request), email);
    }

    public void checkPasswordResetCode(String clientIp, String email) {
        if (!properties.isEnabled()) {
            return;
        }
        int cooldownSeconds = Math.max(1, properties.getResetCodeEmailCooldownSeconds());
        if (email != null && !email.isBlank()) {
            String normalizedEmail = normalizeKey(email.trim().toLowerCase(Locale.ROOT));
            checkCustom(
                    "auth-reset-code-email",
                    "email:" + normalizedEmail,
                    1,
                    Duration.ofSeconds(cooldownSeconds),
                    "验证码发送过于频繁，请 " + cooldownSeconds + " 秒后再试");
        }
        checkCustom(
                "auth-reset-code-ip",
                "ip:" + normalizeKey(clientIp),
                properties.getResetCodePerHour(),
                ONE_HOUR,
                "当前网络发送重置验证码过于频繁，请 1 小时后再试");
    }

    public void checkPasswordReset(HttpServletRequest request) {
        checkPasswordResetByIp(resolveClientIp(request));
    }

    public void checkPasswordResetByIp(String clientIp) {
        checkCustom(
                "auth-password-reset",
                "ip:" + normalizeKey(clientIp),
                properties.getPasswordResetPerMinute(),
                ONE_MINUTE,
                "密码重置请求过于频繁，请稍后再试");
    }

    public void checkRefresh(HttpServletRequest request) {
        checkRefreshByIp(resolveClientIp(request));
    }

    public void checkRefreshByIp(String clientIp) {
        checkCustom(
                "auth-refresh",
                "ip:" + normalizeKey(clientIp),
                properties.getRefreshPerMinute(),
                ONE_MINUTE,
                "会话刷新请求过于频繁，请稍后再试");
    }

    public void checkGuestChat(HttpServletRequest request) {
        checkGuestChatByIp(resolveClientIp(request));
    }

    public void checkGuestChatByIp(String clientIp) {
        checkCustom(
                "chat-guest",
                "ip:" + normalizeKey(clientIp),
                properties.getGuestChatPerMinute(),
                ONE_MINUTE,
                "咨询会话请求过于频繁，请稍后再试");
    }

    public void checkFeedbackSubmit(Long userId) {
        String subject = userId == null ? "user:anonymous" : "user:" + userId;
        checkCustom(
                "feedback-submit",
                subject,
                properties.getFeedbackPerTenMinutes(),
                TEN_MINUTES,
                "反馈提交过于频繁，请稍后再试");
    }

    public void checkFileUpload(String subjectKey, boolean isGuest) {
        if (isGuest) {
            checkCustom(
                    "file-upload-guest",
                    normalizeKey(subjectKey),
                    properties.getGuestFileUploadPerTenMinutes(),
                    TEN_MINUTES,
                    "文件上传过于频繁，请稍后再试");
        } else {
            checkCustom(
                    "file-upload-user",
                    normalizeKey(subjectKey),
                    properties.getFileUploadPerMinute(),
                    ONE_MINUTE,
                    "文件上传过于频繁，请稍后再试");
        }
    }

    public void checkOnboardingUpload(HttpServletRequest request) {
        checkOnboardingUploadByIp(resolveClientIp(request));
    }

    public void checkOnboardingUploadByIp(String clientIp) {
        checkCustom(
                "file-upload-onboarding",
                "ip:" + normalizeKey(clientIp),
                properties.getOnboardingUploadPerTenMinutes(),
                TEN_MINUTES,
                "资质附件上传过于频繁，请稍后再试");
    }

    public void checkPaymentLaunch(Long userId) {
        String subject = userId == null ? "user:anonymous" : "user:" + userId;
        checkCustom(
                "payment-launch",
                subject,
                properties.getPaymentLaunchPerMinute(),
                ONE_MINUTE,
                "发起支付过于频繁，请稍后再试");
    }

    public void checkAlipayNotify(HttpServletRequest request) {
        checkAlipayNotifyByIp(resolveClientIp(request));
    }

    public void checkAlipayNotifyByIp(String clientIp) {
        checkCustom(
                "alipay-notify",
                "ip:" + normalizeKey(clientIp),
                properties.getAlipayNotifyPerMinute(),
                ONE_MINUTE,
                "支付回调请求过于频繁，请稍后再试");
    }

    public void checkMockCashier(HttpServletRequest request) {
        checkMockCashierByIp(resolveClientIp(request));
    }

    public void checkMockCashierByIp(String clientIp) {
        checkCustom(
                "mock-cashier",
                "ip:" + normalizeKey(clientIp),
                properties.getMockCashierPerMinute(),
                ONE_MINUTE,
                "收银台操作过于频繁，请稍后再试");
    }

    public void checkBillingOrderCreate(Long userId) {
        String subject = userId == null ? "user:anonymous" : "user:" + userId;
        checkCustom(
                "billing-order-create",
                subject,
                properties.getBillingOrderCreatePerTenMinutes(),
                TEN_MINUTES,
                "创建学费订单过于频繁，请稍后再试");
    }

    public void checkPublicPackages(HttpServletRequest request) {
        checkPublicPackagesByIp(resolveClientIp(request));
    }

    public void checkPublicPackagesByIp(String clientIp) {
        checkCustom(
                "public-packages",
                "ip:" + normalizeKey(clientIp),
                properties.getPublicPackagesPerMinute(),
                ONE_MINUTE,
                "班型查询过于频繁，请稍后再试");
    }

    public void checkStudyPlusPublic(HttpServletRequest request) {
        checkStudyPlusPublicByIp(resolveClientIp(request));
    }

    public void checkStudyPlusPublicByIp(String clientIp) {
        checkCustom(
                "study-plus-public",
                "ip:" + normalizeKey(clientIp),
                properties.getStudyPlusPublicPerMinute(),
                ONE_MINUTE,
                "题库与离线包查询过于频繁，请稍后再试");
    }

    public void checkStudyPlusMnemonic(Long userId, HttpServletRequest request) {
        String subject = userId != null
                ? "user:" + userId
                : "ip:" + resolveClientIp(request);
        checkCustom(
                "study-plus-mnemonic",
                subject,
                properties.getStudyPlusMnemonicPerMinute(),
                ONE_MINUTE,
                "口诀生成过于频繁，请稍后再试");
    }

    public void checkExternalReminderTest(Long userId) {
        String subject = userId == null ? "user:anonymous" : "user:" + userId;
        checkCustom(
                "ext-reminder-test",
                subject,
                properties.getExternalReminderTestPerTenMinutes(),
                TEN_MINUTES,
                "站外提醒测试发送过于频繁，请稍后再试");
    }

    public void checkCustom(
            String scope,
            String subjectKey,
            int maxRequests,
            Duration window,
            String rejectedMessage) {
        if (!properties.isEnabled() || maxRequests <= 0) {
            return;
        }
        String compositeKey = "rl:" + normalizeKey(scope) + ":" + normalizeKey(subjectKey);
        if (!counterStore.tryAcquire(compositeKey, maxRequests, window)) {
            String msg = (rejectedMessage == null || rejectedMessage.isBlank())
                    ? "请求过于频繁，请稍后再试"
                    : rejectedMessage;
            throw new BusinessException(429, msg);
        }
    }

    private static String normalizeKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unknown";
        }
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9:@._-]", "_");
        return cleaned.length() <= 128 ? cleaned : cleaned.substring(0, 128);
    }
}
