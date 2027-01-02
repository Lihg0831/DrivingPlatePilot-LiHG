package com.jiakao.ydt.sms.controller;

import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.sms.dto.PhoneBindRequest;
import com.jiakao.ydt.sms.dto.SmsLoginRequest;
import com.jiakao.ydt.sms.dto.SmsSendRequest;
import com.jiakao.ydt.sms.dto.SmsSendVO;
import com.jiakao.ydt.sms.service.SmsAuthService;
import com.jiakao.ydt.sms.service.SmsOtpService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 短信 OTP 发送、手机验证码登录与个人手机号绑定控制器（FEAT-01）。
 */
@RestController
@RequestMapping("/auth")
public class SmsAuthController {

    private final SmsOtpService smsOtpService;
    private final SmsAuthService smsAuthService;
    @Nullable
    private final PublicRateLimitGuard publicRateLimitGuard;

    @Autowired
    public SmsAuthController(
            SmsOtpService smsOtpService,
            SmsAuthService smsAuthService,
            ObjectProvider<PublicRateLimitGuard> publicRateLimitGuardProvider) {
        this(smsOtpService, smsAuthService,
                publicRateLimitGuardProvider == null ? null : publicRateLimitGuardProvider.getIfAvailable());
    }

    public SmsAuthController(
            SmsOtpService smsOtpService,
            SmsAuthService smsAuthService,
            @Nullable PublicRateLimitGuard publicRateLimitGuard) {
        this.smsOtpService = smsOtpService;
        this.smsAuthService = smsAuthService;
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    @AuditLog(
            module = "SMS",
            action = "SMS_OTP_SEND",
            resourceType = "PHONE",
            summarySpel = "'发送短信验证码: bizType=' + (#req?.bizType ?: 'LOGIN') + ', phone=' + T(com.jiakao.ydt.security.verify.DevLogVerificationChannel).maskPhone(#req?.phone)")
    @PostMapping("/sms/send")
    public R<SmsSendVO> sendSmsCode(@Valid @RequestBody SmsSendRequest req, HttpServletRequest request) {
        return R.ok(smsOtpService.sendOtp(
                req.getBizType(),
                req.getPhone(),
                resolveClientIp(request),
                req.getCaptchaId(),
                req.getCaptchaCode()));
    }

    @PostMapping("/login/sms")
    public R<LoginResponse> loginBySms(@Valid @RequestBody SmsLoginRequest req, HttpServletRequest request) {
        return R.ok(smsAuthService.loginBySms(req, resolveClientIp(request)));
    }

    @PostMapping("/phone/bind")
    @PreAuthorize("isAuthenticated()")
    public R<UserProfileVO> bindPhone(@Valid @RequestBody PhoneBindRequest req) {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(smsAuthService.bindPhone(user, req));
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            return publicRateLimitGuard.resolveClientIp(request);
        }
        return ChatIdentityResolver.extractClientIp(request);
    }
}
