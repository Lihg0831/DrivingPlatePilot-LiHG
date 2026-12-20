package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.ChangePasswordRequest;
import com.jiakao.ydt.dto.LoginRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.RegisterStudentRequest;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.UserProfileCommandService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 认证：登录、注册、当前用户资料与改密
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final UserProfileCommandService userProfileCommandService;

    @Autowired
    public AuthController(AuthService authService, UserProfileCommandService userProfileCommandService) {
        this.authService = authService;
        this.userProfileCommandService = userProfileCommandService;
    }

    /** Backwards-compatible constructor for lightweight security tests. */
    public AuthController(AuthService authService) {
        this(authService, null);
    }

    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        return R.ok(authService.login(req));
    }

    @PostMapping("/register/student")
    public R<Void> registerStudent(@Valid @RequestBody RegisterStudentRequest req) {
        authService.registerStudent(req);
        return R.ok();
    }

    @PostMapping("/register/coach")
    public R<Void> registerCoach(@Valid @RequestBody RegisterCoachRequest req) {
        authService.registerCoach(req);
        return R.ok();
    }

    @PostMapping("/register/school")
    public R<Void> registerSchool(@Valid @RequestBody RegisterSchoolRequest req) {
        authService.registerSchool(req);
        return R.ok();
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
}
