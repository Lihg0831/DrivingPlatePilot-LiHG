package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.ChangePasswordRequest;
import com.jiakao.ydt.dto.LoginRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.LogoutRequest;
import com.jiakao.ydt.dto.PasswordResetCodeRequest;
import com.jiakao.ydt.dto.PasswordResetRequest;
import com.jiakao.ydt.dto.RefreshTokenRequest;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterResultVO;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.RegisterStudentRequest;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.captcha.CaptchaVO;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.PasswordResetService;
import com.jiakao.ydt.service.UserProfileCommandService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 认证：登录、登出、Refresh 轮换、SVG 验证码、邮箱找回密码、三端注册、当前用户资料与改密。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final UserProfileCommandService userProfileCommandService;
    private final SvgCaptchaService svgCaptchaService;
    private final PasswordResetService passwordResetService;
    private final PublicRateLimitGuard publicRateLimitGuard;

    @Autowired
    public AuthController(
            AuthService authService,
            UserProfileCommandService userProfileCommandService,
            ObjectProvider<SvgCaptchaService> svgCaptchaServiceProvider,
            ObjectProvider<PasswordResetService> passwordResetServiceProvider,
            ObjectProvider<PublicRateLimitGuard> publicRateLimitGuardProvider) {
        this(authService, userProfileCommandService,
                svgCaptchaServiceProvider == null ? null : svgCaptchaServiceProvider.getIfAvailable(),
                passwordResetServiceProvider == null ? null : passwordResetServiceProvider.getIfAvailable(),
                publicRateLimitGuardProvider == null ? null : publicRateLimitGuardProvider.getIfAvailable());
    }

    /** Backwards-compatible 2-arg constructor (UserProfileCommandServiceTest). */
    public AuthController(AuthService authService, UserProfileCommandService userProfileCommandService) {
        this(authService, userProfileCommandService, null, null, (PublicRateLimitGuard) null);
    }

    /** Backwards-compatible 1-arg constructor (AuthRegisterSecurityTest). */
    public AuthController(AuthService authService) {
        this(authService, null, null, null, (PublicRateLimitGuard) null);
    }

    /** Direct constructor for unit/security tests. */
    public AuthController(
            AuthService authService,
            UserProfileCommandService userProfileCommandService,
            SvgCaptchaService svgCaptchaService,
            PasswordResetService passwordResetService,
            PublicRateLimitGuard publicRateLimitGuard) {
        this.authService = authService;
        this.userProfileCommandService = userProfileCommandService;
        this.svgCaptchaService = svgCaptchaService;
        this.passwordResetService = passwordResetService;
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkLogin(request);
        }
        return R.ok(authService.login(req, resolveClientIp(request)));
    }

    @GetMapping("/captcha")
    public R<CaptchaVO> captcha(HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkCaptcha(request);
        }
        if (svgCaptchaService == null) {
            throw new BusinessException(500, "图形验证码服务未启用");
        }
        return R.ok(svgCaptchaService.generate());
    }

    @PostMapping("/refresh")
    public R<LoginResponse> refresh(@Valid @RequestBody RefreshTokenRequest req, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkRefresh(request);
        }
        return R.ok(authService.refreshByToken(req.getRefreshToken(), resolveClientIp(request)));
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    public R<Void> logout(@RequestBody(required = false) LogoutRequest req) {
        SecurityUser u = SecurityUtils.requireUser();
        authService.logout(u.getId(), req == null ? null : req.getRefreshToken());
        return R.ok();
    }

    @PostMapping("/password/reset-code")
    public R<Void> sendPasswordResetCode(@Valid @RequestBody PasswordResetCodeRequest req, HttpServletRequest request) {
        if (passwordResetService == null) {
            throw new BusinessException(500, "找回密码服务未启用");
        }
        passwordResetService.sendResetCode(req, resolveClientIp(request));
        return R.ok();
    }

    @PostMapping("/password/reset")
    public R<Void> resetPassword(@Valid @RequestBody PasswordResetRequest req, HttpServletRequest request) {
        if (passwordResetService == null) {
            throw new BusinessException(500, "找回密码服务未启用");
        }
        passwordResetService.resetPassword(req, resolveClientIp(request));
        return R.ok();
    }

    @PostMapping("/register/student")
    public R<RegisterResultVO> registerStudent(
            @Valid @RequestBody RegisterStudentRequest req, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkRegister(request);
        }
        return R.ok(authService.registerStudent(req));
    }

    @PostMapping("/register/coach")
    public R<RegisterResultVO> registerCoach(
            @Valid @RequestBody RegisterCoachRequest req, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkRegister(request);
        }
        return R.ok(authService.registerCoach(req));
    }

    @PostMapping("/register/school")
    public R<RegisterResultVO> registerSchool(
            @Valid @RequestBody RegisterSchoolRequest req, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkRegister(request);
        }
        return R.ok(authService.registerSchool(req));
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public R<UserProfileVO> me() {
        SecurityUser u = SecurityUtils.requireUser();
        return R.ok(authService.profile(u.getId()));
    }

    @PutMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public R<UserProfileVO> updateMe(@RequestBody JsonNode body) {
        SecurityUser u = SecurityUtils.requireUser();
        return R.ok(userProfileCommandService.updateMyProfile(u, body));
    }

    @PutMapping("/password")
    @PreAuthorize("isAuthenticated()")
    public R<LoginResponse> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        SecurityUser u = SecurityUtils.requireUser();
        return R.ok(userProfileCommandService.changeMyPassword(u, req));
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            return publicRateLimitGuard.resolveClientIp(request);
        }
        return ChatIdentityResolver.extractClientIp(request);
    }
}
