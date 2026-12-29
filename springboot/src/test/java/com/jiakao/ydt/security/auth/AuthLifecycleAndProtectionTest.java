package com.jiakao.ydt.security.auth;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.controller.ChatConversationController;
import com.jiakao.ydt.chat.controller.ChatGuestController;
import com.jiakao.ydt.chat.dto.GuestInquiryRequest;
import com.jiakao.ydt.chat.dto.GuestSessionVO;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatContextSuggestionService;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatGroupGovernanceService;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.service.ChatPresenceLookup;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.chat.ws.ChatWsTicketService;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.AuthController;
import com.jiakao.ydt.dto.LoginRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.RefreshTokenRequest;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysRefreshToken;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.controller.PlatformFeedbackController;
import com.jiakao.ydt.feedback.dto.FeedbackCreateRequest;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.PasswordResetService;
import jakarta.servlet.FilterChain;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AuthLifecycleAndProtectionTest {

    private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizReviewMapper reviewMapper;
    private SysRefreshTokenMapper refreshTokenMapper;
    private ChatSessionEvictor chatSessionEvictor;
    private PasswordEncoder passwordEncoder;
    private JwtUtils jwtUtils;
    private SecurityStateStore stateStore;
    private SvgCaptchaService captchaService;
    private LoginProtectionService loginProtectionService;
    private RefreshTokenService refreshTokenService;
    private AuthService authService;

    private final Map<String, SysRefreshToken> tokenStoreByHash = new HashMap<>();

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "auth-lifecycle-test");
        assistant.setCurrentNamespace(AuthLifecycleAndProtectionTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysRefreshToken.class);
    }

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        refreshTokenMapper = mock(SysRefreshTokenMapper.class);
        chatSessionEvictor = mock(ChatSessionEvictor.class);
        passwordEncoder = new BCryptPasswordEncoder();
        jwtUtils = new JwtUtils(TEST_JWT_SECRET, 120);
        stateStore = new SecurityStateStore();
        captchaService = new SvgCaptchaService(stateStore, 180);
        loginProtectionService = new LoginProtectionService(stateStore, captchaService, true, 3, 5, 15);
        refreshTokenService = new RefreshTokenService(refreshTokenMapper, userMapper, chatSessionEvictor, 7);
        authService = new AuthService(
                userMapper, schoolMapper, studentMapper, coachMapper, reviewMapper,
                passwordEncoder, jwtUtils, null, loginProtectionService, refreshTokenService,
                null, chatSessionEvictor, true);

        tokenStoreByHash.clear();
        when(refreshTokenMapper.insert(any(SysRefreshToken.class))).thenAnswer(inv -> {
            SysRefreshToken row = inv.getArgument(0);
            if (row.getId() == null) {
                row.setId((long) (tokenStoreByHash.size() + 1));
            }
            tokenStoreByHash.put(row.getTokenHash(), row);
            return 1;
        });
        when(refreshTokenMapper.selectByTokenHashForUpdate(anyString())).thenAnswer(inv ->
                tokenStoreByHash.get(inv.getArgument(0, String.class)));
        when(refreshTokenMapper.updateById(any(SysRefreshToken.class))).thenAnswer(inv -> {
            SysRefreshToken row = inv.getArgument(0);
            tokenStoreByHash.put(row.getTokenHash(), row);
            return 1;
        });
        when(refreshTokenMapper.revokeByFamilyId(anyString())).thenAnswer(inv -> {
            String family = inv.getArgument(0, String.class);
            int count = 0;
            for (SysRefreshToken t : tokenStoreByHash.values()) {
                if (family.equals(t.getFamilyId()) && (t.getRevoked() == null || t.getRevoked() == 0)) {
                    t.setRevoked(1);
                    count++;
                }
            }
            return count;
        });
        when(refreshTokenMapper.revokeAllByUserId(any())).thenAnswer(inv -> {
            Long uid = inv.getArgument(0, Long.class);
            int count = 0;
            for (SysRefreshToken t : tokenStoreByHash.values()) {
                if (uid.equals(t.getUserId()) && (t.getRevoked() == null || t.getRevoked() == 0)) {
                    t.setRevoked(1);
                    count++;
                }
            }
            return count;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginIssuesHashedRefreshTokenRotateRotatesOnceAndReplayRevokesEntireFamily() {
        SysUser user = activeAdmin(10L, "admin01", "secret123");
        when(userMapper.selectOne(any())).thenReturn(user);
        when(userMapper.selectById(10L)).thenReturn(user);

        LoginRequest req = new LoginRequest();
        req.setUsername("admin01");
        req.setPassword("secret123");

        LoginResponse loginResp = authService.login(req, "198.51.100.10");
        assertThat(loginResp.getToken()).isNotBlank();
        assertThat(loginResp.getRefreshToken()).isNotBlank();

        // DB stores SHA-256 hash only, never plaintext refreshToken
        String firstHash = RefreshTokenService.sha256Hex(loginResp.getRefreshToken());
        assertThat(tokenStoreByHash).containsKey(firstHash);
        assertThat(tokenStoreByHash).doesNotContainKey(loginResp.getRefreshToken());
        SysRefreshToken firstRow = tokenStoreByHash.get(firstHash);
        assertThat(firstRow.getRevoked()).isEqualTo(0);
        assertThat(firstRow.getExpiresAt()).isAfter(LocalDateTime.now().plusDays(6));

        // Rotate once: old marked revoked=1 & replaced_by_hash=newHash, same family_id
        LoginResponse rotatedResp = authService.refreshByToken(loginResp.getRefreshToken(), "198.51.100.10");
        assertThat(rotatedResp.getToken()).isNotBlank();
        assertThat(rotatedResp.getRefreshToken()).isNotBlank().isNotEqualTo(loginResp.getRefreshToken());
        String secondHash = RefreshTokenService.sha256Hex(rotatedResp.getRefreshToken());
        assertThat(firstRow.getRevoked()).isEqualTo(1);
        assertThat(firstRow.getReplacedByHash()).isEqualTo(secondHash);
        assertThat(tokenStoreByHash.get(secondHash).getFamilyId()).isEqualTo(firstRow.getFamilyId());

        // Replay old revoked token -> revokes whole family, increments token_version, evicts WS, throws 401
        assertThatThrownBy(() -> authService.refreshByToken(loginResp.getRefreshToken(), "198.51.100.99"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.UNAUTHORIZED.getCode()));

        assertThat(tokenStoreByHash.get(secondHash).getRevoked()).isEqualTo(1);
        assertThat(user.getTokenVersion()).isEqualTo(1);
        verify(chatSessionEvictor).evictIdentity(eq("USER:10"), anyString());
    }

    @Test
    void logoutIncrementsTokenVersionRevokesRefreshTokenEvictsWsAndBlocksOldJwtImmediately() throws Exception {
        SysUser user = activeAdmin(11L, "admin02", "secret123");
        when(userMapper.selectOne(any())).thenReturn(user);
        when(userMapper.selectById(11L)).thenReturn(user);

        LoginRequest req = new LoginRequest();
        req.setUsername("admin02");
        req.setPassword("secret123");
        LoginResponse loginResp = authService.login(req, "198.51.100.20");

        authService.logout(11L, loginResp.getRefreshToken());

        assertThat(user.getTokenVersion()).isEqualTo(1);
        assertThat(tokenStoreByHash.values()).allMatch(t -> Integer.valueOf(1).equals(t.getRevoked()));
        verify(chatSessionEvictor).evictIdentity(eq("USER:11"), anyString());

        // Real JwtAuthFilter immediately rejects old Access Token
        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, new ObjectMapper(), userMapper, schoolMapper);
        MockHttpServletRequest oldReq = new MockHttpServletRequest("GET", "/api/auth/me");
        oldReq.addHeader("Authorization", "Bearer " + loginResp.getToken());
        MockHttpServletResponse oldRes = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(oldReq, oldRes, chain);

        assertThat(oldRes.getContentAsString()).contains("登录已失效");
        verifyNoInteractions(chain);
    }

    @Test
    void refreshLoginIssuesFreshTokenAndRefreshTokenForSessionUpgrade() {
        SysUser user = activeAdmin(12L, "admin03", "secret123");
        when(userMapper.selectById(12L)).thenReturn(user);

        LoginResponse resp = authService.refreshLogin(12L);
        assertThat(resp.getToken()).isNotBlank();
        assertThat(resp.getRefreshToken()).isNotBlank();
        assertThat(tokenStoreByHash).containsKey(RefreshTokenService.sha256Hex(resp.getRefreshToken()));
    }

    @Test
    void bruteForceRequiresCaptchaAfter3FailuresLocksPairAt5WithoutCrossIpDosAndClearsOnSuccess() {
        SysUser user = activeAdmin(20L, "admin_bf", "RightPass123");
        when(userMapper.selectOne(any())).thenReturn(user);
        when(userMapper.selectById(20L)).thenReturn(user);

        LoginRequest badReq = new LoginRequest();
        badReq.setUsername("admin_bf");
        badReq.setPassword("WrongPass");

        // 3 failures from ipA -> 401 each
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> authService.login(badReq, "203.0.113.1"))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(401));
        }

        // 4th attempt without captcha from another IP -> 4011 CAPTCHA_REQUIRED
        assertThatThrownBy(() -> authService.login(badReq, "203.0.113.2"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.CAPTCHA_REQUIRED.getCode()));

        // 4th failure on ipA with valid captcha -> 401
        var cap4 = captchaService.generate();
        badReq.setCaptchaId(cap4.getCaptchaId());
        badReq.setCaptchaCode(stateStore.get("sec:captcha:" + cap4.getCaptchaId()).orElseThrow());
        assertThatThrownBy(() -> authService.login(badReq, "203.0.113.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(401));

        // 5th failure on ipA with valid captcha -> locks (username, ipA) with 423
        var cap5 = captchaService.generate();
        badReq.setCaptchaId(cap5.getCaptchaId());
        badReq.setCaptchaCode(stateStore.get("sec:captcha:" + cap5.getCaptchaId()).orElseThrow());
        assertThatThrownBy(() -> authService.login(badReq, "203.0.113.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.ACCOUNT_LOCKED.getCode()));

        // Subsequent attempt on ipA even with right password + captcha is still locked (423)
        var capLocked = captchaService.generate();
        LoginRequest rightReq = new LoginRequest();
        rightReq.setUsername("admin_bf");
        rightReq.setPassword("RightPass123");
        rightReq.setCaptchaId(capLocked.getCaptchaId());
        rightReq.setCaptchaCode(stateStore.get("sec:captcha:" + capLocked.getCaptchaId()).orElseThrow());
        assertThatThrownBy(() -> authService.login(rightReq, "203.0.113.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.ACCOUNT_LOCKED.getCode()));

        // Cross-IP (ipB) with valid captcha is NOT DoS-locked and succeeds, clearing failure counters
        var capIpB = captchaService.generate();
        rightReq.setCaptchaId(capIpB.getCaptchaId());
        rightReq.setCaptchaCode(stateStore.get("sec:captcha:" + capIpB.getCaptchaId()).orElseThrow());
        LoginResponse okResp = authService.login(rightReq, "203.0.113.9");
        assertThat(okResp.getToken()).isNotBlank();

        // After success, user captcha requirement is cleared
        assertThat(loginProtectionService.isCaptchaRequired("admin_bf")).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicRateLimitGuardIsWiredIntoAuthChatGuestAndFeedbackControllers() {
        PublicRateLimitGuard guard = mock(PublicRateLimitGuard.class);
        when(guard.resolveClientIp(any())).thenReturn("198.51.100.5");

        // AuthController
        AuthService mockAuth = mock(AuthService.class);
        SvgCaptchaService mockCaptcha = mock(SvgCaptchaService.class);
        PasswordResetService mockReset = mock(PasswordResetService.class);
        AuthController authController = new AuthController(mockAuth, null, mockCaptcha, mockReset, guard);

        MockHttpServletRequest req = new MockHttpServletRequest();
        LoginRequest loginReq = new LoginRequest();
        loginReq.setUsername("u1");
        loginReq.setPassword("p1");
        authController.login(loginReq, req);
        verify(guard).checkLogin(req);

        authController.captcha(req);
        verify(guard).checkCaptcha(req);

        RefreshTokenRequest refreshReq = new RefreshTokenRequest();
        refreshReq.setRefreshToken("rt-1");
        authController.refresh(refreshReq, req);
        verify(guard).checkRefresh(req);

        // ChatGuestController
        ChatGuestSessionService guestSessionService = mock(ChatGuestSessionService.class);
        when(guestSessionService.createOrRenew(any(), any())).thenReturn(mock(GuestSessionVO.class));
        ChatGuestController guestController = new ChatGuestController(
                guestSessionService, mock(ChatIdentityResolver.class), mock(ChatWsTicketService.class));
        ReflectionTestUtils.setField(guestController, "publicRateLimitGuard", guard);
        guestController.createOrRenewGuestSession(req);
        verify(guard, times(1)).checkGuestChat(req);

        // ChatConversationController
        ChatIdentityResolver identityResolver = mock(ChatIdentityResolver.class);
        ChatIdentity guest = ChatIdentity.guest(1L, "访客");
        when(identityResolver.resolveRequired(req)).thenReturn(guest);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatConversationController convController = new ChatConversationController(
                identityResolver,
                mock(ChatPermissionService.class),
                convService,
                mock(ChatMessageService.class),
                mock(ChatGroupGovernanceService.class),
                mock(ChatContextSuggestionService.class),
                (ObjectProvider<ChatPresenceLookup>) mock(ObjectProvider.class));
        ReflectionTestUtils.setField(convController, "publicRateLimitGuard", guard);
        convController.openGuestInquiry(new GuestInquiryRequest(1L, null, false), req);
        verify(guard, times(2)).checkGuestChat(req);

        // PlatformFeedbackController
        PlatformFeedbackService feedbackService = mock(PlatformFeedbackService.class);
        PlatformFeedbackController feedbackController = new PlatformFeedbackController(feedbackService);
        ReflectionTestUtils.setField(feedbackController, "publicRateLimitGuard", guard);
        SecurityUser student = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));
        feedbackController.submit(new FeedbackCreateRequest("BUG", "标题", "内容", "NORMAL"));
        verify(guard).checkFeedbackSubmit(88L);
    }

    private SysUser activeAdmin(Long id, String username, String rawPassword) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername(username);
        u.setNickname(username);
        u.setPassword(passwordEncoder.encode(rawPassword));
        u.setRoleCode(Roles.ADMIN);
        u.setStatus(1);
        u.setTokenVersion(0);
        return u;
    }
}
