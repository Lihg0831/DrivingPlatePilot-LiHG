package com.jiakao.ydt.sms;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.PasswordResetCodeRequest;
import com.jiakao.ydt.dto.PasswordResetRequest;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.OnboardingAuditService;
import com.jiakao.ydt.service.PasswordResetService;
import com.jiakao.ydt.sms.config.SmsProperties;
import com.jiakao.ydt.sms.controller.SmsAuthController;
import com.jiakao.ydt.sms.dto.PhoneBindRequest;
import com.jiakao.ydt.sms.dto.SmsLoginRequest;
import com.jiakao.ydt.sms.dto.SmsSendRequest;
import com.jiakao.ydt.sms.dto.SmsSendVO;
import com.jiakao.ydt.sms.service.SmsAuthService;
import com.jiakao.ydt.sms.service.SmsOtpService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = SmsAuthAndSecurityTest.SecurityTestConfig.class)
class SmsAuthAndSecurityTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private SmsOtpService mockOtpService;
    @Autowired
    private SmsAuthService mockSmsAuthService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mvc;

    private SysUserMapper userMapper;
    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private PasswordEncoder passwordEncoder;
    private SecurityStateStore stateStore;
    private SvgCaptchaService captchaService;
    private DevLogVerificationChannel devLogChannel;
    private SmsOtpService smsOtpService;
    private AuthService authService;
    private SmsAuthService smsAuthService;
    private RefreshTokenService refreshTokenService;
    private ChatSessionEvictor chatSessionEvictor;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "sms-auth-test");
        assistant.setCurrentNamespace(SmsAuthAndSecurityTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
    }

    @BeforeEach
    void setUp() {
        reset(mockOtpService, mockSmsAuthService);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        userMapper = mock(SysUserMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        passwordEncoder = new BCryptPasswordEncoder();
        stateStore = new SecurityStateStore();
        captchaService = new SvgCaptchaService(stateStore, 180);
        devLogChannel = spy(new DevLogVerificationChannel());
        SmsProperties props = new SmsProperties();
        props.setPhoneCooldownSeconds(1);
        smsOtpService = new SmsOtpService(props, stateStore, captchaService, null, null, devLogChannel, null, null);
        authService = mock(AuthService.class);
        refreshTokenService = mock(RefreshTokenService.class);
        chatSessionEvictor = mock(ChatSessionEvictor.class);
        JwtUtils jwtUtils = new JwtUtils("0123456789abcdef0123456789abcdef0123456789abcdef", 120);
        PublicRateLimitGuard guard = new PublicRateLimitGuard(
                new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());
        smsAuthService = new SmsAuthService(
                smsOtpService, userMapper, studentMapper, schoolMapper, coachMapper,
                passwordEncoder, authService, jwtUtils, refreshTokenService, guard);
    }

    @Test
    void securityPermitsSmsSendAndLoginWhileRequiringAuthForPhoneBind() throws Exception {
        when(mockOtpService.sendOtp(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new SmsSendVO("138****0001", 60, "DEVLOG", true));
        when(mockSmsAuthService.loginBySms(any(), anyString()))
                .thenReturn(new LoginResponse("jwt-sms", null, "rt-sms"));

        mvc.perform(post("/auth/sms/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000001\",\"bizType\":\"LOGIN\",\"captchaId\":\"c1\",\"captchaCode\":\"10\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.maskedPhone").value("138****0001"));

        mvc.perform(post("/auth/login/sms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000001\",\"code\":\"123456\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").value("jwt-sms"));

        MvcResult bindRes = mvc.perform(post("/auth/phone/bind")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPhone\":\"13800000001\",\"newPhoneCode\":\"123456\"}"))
                .andReturn();
        JsonNode json = objectMapper.readTree(bindRes.getResponse().getContentAsString());
        assertThat(json.path("code").asInt()).isEqualTo(401);
    }

    @Test
    void smsLoginFailsClosedOnDuplicatePhoneAndEnforcesStatusOnboardingAndAutoRegister() throws Exception {
        Method sendM = SmsAuthController.class.getMethod("sendSmsCode", SmsSendRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(sendM.getAnnotation(AuditLog.class).module()).isEqualTo("SMS");
        Method loginM = SmsAuthService.class.getMethod("loginBySms", SmsLoginRequest.class, String.class);
        assertThat(loginM.getAnnotation(AuditLog.class).module()).isEqualTo("SMS");
        Method bindM = SmsAuthService.class.getMethod("bindPhone", SecurityUser.class, PhoneBindRequest.class);
        assertThat(bindM.getAnnotation(AuditLog.class).module()).isEqualTo("SMS");

        AtomicReference<String> otpRef = new AtomicReference<>();
        doAnswer(inv -> {
            otpRef.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        // 1. Duplicate phone -> 409 fail-closed
        smsOtpService.issueAndSendOtpAfterCaptcha("LOGIN", "13800001111", "198.51.100.1");
        SysUser u1 = new SysUser();
        u1.setId(1L);
        SysUser u2 = new SysUser();
        u2.setId(2L);
        when(userMapper.selectList(any())).thenReturn(List.of(u1, u2));

        SmsLoginRequest dupReq = new SmsLoginRequest();
        dupReq.setPhone("13800001111");
        dupReq.setCode(otpRef.get());
        assertThatThrownBy(() -> smsAuthService.loginBySms(dupReq, "198.51.100.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409));

        // 2. Pending-review coach -> 403
        smsOtpService.issueAndSendOtpAfterCaptcha("LOGIN", "13800002222", "198.51.100.1");
        SysUser pendingCoachUser = new SysUser();
        pendingCoachUser.setId(22L);
        pendingCoachUser.setUsername("c22");
        pendingCoachUser.setRoleCode(Roles.COACH);
        pendingCoachUser.setStatus(0);
        SysCoach coach = new SysCoach();
        coach.setUserId(22L);
        coach.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);
        when(userMapper.selectList(any())).thenReturn(List.of(pendingCoachUser));
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SmsLoginRequest pendingReq = new SmsLoginRequest();
        pendingReq.setPhone("13800002222");
        pendingReq.setCode(otpRef.get());
        assertThatThrownBy(() -> smsAuthService.loginBySms(pendingReq, "198.51.100.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("审核中");

        // 3. Unknown phone without autoRegisterStudent -> 404
        smsOtpService.issueAndSendOtpAfterCaptcha("LOGIN", "13800003333", "198.51.100.1");
        when(userMapper.selectList(any())).thenReturn(List.of());
        SmsLoginRequest noAutoReq = new SmsLoginRequest();
        noAutoReq.setPhone("13800003333");
        noAutoReq.setCode(otpRef.get());
        noAutoReq.setAutoRegisterStudent(false);
        assertThatThrownBy(() -> smsAuthService.loginBySms(noAutoReq, "198.51.100.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(404));

        // 4. Unknown phone with autoRegisterStudent=true -> creates STUDENT & SysStudent
        smsOtpService.issueAndSendOtpAfterCaptcha("LOGIN", "13800004444", "198.51.100.1");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(userMapper.insert(any(SysUser.class))).thenAnswer(inv -> {
            inv.getArgument(0, SysUser.class).setId(901L);
            return 1;
        });
        when(authService.refreshLogin(901L)).thenReturn(new LoginResponse("jwt-901", new UserProfileVO(), "rt-901"));

        SmsLoginRequest autoReq = new SmsLoginRequest();
        autoReq.setPhone("13800004444");
        autoReq.setCode(otpRef.get());
        autoReq.setAutoRegisterStudent(true);
        LoginResponse resp = smsAuthService.loginBySms(autoReq, "198.51.100.1");
        assertThat(resp.getToken()).isEqualTo("jwt-901");
        verify(studentMapper).insert(any(SysStudent.class));
    }

    @Test
    void bindPhoneEnforcesReauthUniquenessAndUpdatesPhone() {
        AtomicReference<String> otpRef = new AtomicReference<>();
        doAnswer(inv -> {
            otpRef.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        SysUser user = new SysUser();
        user.setId(50L);
        user.setUsername("stu50");
        user.setPassword(passwordEncoder.encode("CurrentPass1"));
        user.setPhone(null);
        user.setRoleCode(Roles.STUDENT);
        user.setStatus(1);
        when(userMapper.selectById(50L)).thenReturn(user);

        SecurityUser secUser = new SecurityUser(50L, "stu50", "", Roles.STUDENT, null, true);

        // Wrong password rejected
        smsOtpService.issueAndSendOtpAfterCaptcha("BIND_PHONE", "13800005555", "198.51.100.1");
        PhoneBindRequest badPwd = new PhoneBindRequest();
        badPwd.setNewPhone("13800005555");
        badPwd.setNewPhoneCode(otpRef.get());
        badPwd.setCurrentPassword("WrongPass");
        assertThatThrownBy(() -> smsAuthService.bindPhone(secUser, badPwd))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("密码");

        // Duplicate phone across sys_user rejected
        smsOtpService.issueAndSendOtpAfterCaptcha("BIND_PHONE", "13800005556", "198.51.100.1");
        when(userMapper.selectCount(any())).thenReturn(1L);
        PhoneBindRequest dupPhone = new PhoneBindRequest();
        dupPhone.setNewPhone("13800005556");
        dupPhone.setNewPhoneCode(otpRef.get());
        dupPhone.setCurrentPassword("CurrentPass1");
        assertThatThrownBy(() -> smsAuthService.bindPhone(secUser, dupPhone))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被其他账号绑定");

        // Valid bind succeeds
        smsOtpService.issueAndSendOtpAfterCaptcha("BIND_PHONE", "13800006666", "198.51.100.1");
        when(userMapper.selectCount(any())).thenReturn(0L);
        UserProfileVO expectedProfile = new UserProfileVO();
        expectedProfile.setPhone("13800006666");
        when(authService.profile(50L)).thenReturn(expectedProfile);

        PhoneBindRequest okBind = new PhoneBindRequest();
        okBind.setNewPhone("13800006666");
        okBind.setNewPhoneCode(otpRef.get());
        okBind.setCurrentPassword("CurrentPass1");
        UserProfileVO profile = smsAuthService.bindPhone(secUser, okBind);
        assertThat(profile.getPhone()).isEqualTo("13800006666");
        assertThat(user.getPhone()).isEqualTo("13800006666");
    }

    @Test
    void passwordResetSupportsSmsChannelWhileRemainingEmailCompatible() {
        AtomicReference<String> otpRef = new AtomicReference<>();
        doAnswer(inv -> {
            otpRef.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        VerificationChannelRouter mailRouter = mock(VerificationChannelRouter.class);
        PublicRateLimitGuard guard = new PublicRateLimitGuard(
                new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());
        PasswordResetService resetService = new PasswordResetService(
                userMapper, passwordEncoder, stateStore, captchaService,
                guard, mailRouter, refreshTokenService, chatSessionEvictor,
                smsOtpService, 300, 5);

        SysUser user = new SysUser();
        user.setId(77L);
        user.setUsername("stu77");
        user.setPhone("13800007777");
        user.setPassword(passwordEncoder.encode("OldPass123"));
        user.setStatus(1);
        user.setTokenVersion(1);
        when(userMapper.selectOne(any())).thenReturn(user);

        var cap = captchaService.generate();
        String capAns = stateStore.get("sec:captcha:" + cap.getCaptchaId()).orElseThrow();
        PasswordResetCodeRequest codeReq = new PasswordResetCodeRequest();
        codeReq.setChannel("SMS");
        codeReq.setUsername("stu77");
        codeReq.setPhone("13800007777");
        codeReq.setCaptchaId(cap.getCaptchaId());
        codeReq.setCaptchaCode(capAns);

        resetService.sendResetCode(codeReq, "198.51.100.8");
        String code = otpRef.get();
        assertThat(code).matches("\\d{6}");

        PasswordResetRequest resetReq = new PasswordResetRequest();
        resetReq.setChannel("SMS");
        resetReq.setUsername("stu77");
        resetReq.setPhone("13800007777");
        resetReq.setCode(code);
        resetReq.setNewPassword("NewStrong88");
        resetService.resetPassword(resetReq, "198.51.100.8");

        assertThat(passwordEncoder.matches("NewStrong88", user.getPassword())).isTrue();
        assertThat(user.getTokenVersion()).isEqualTo(2);
        verify(refreshTokenService).revokeAllForUser(77L);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class SecurityTestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(
                    mock(JwtUtils.class),
                    new ObjectMapper(),
                    mock(SysUserMapper.class),
                    mock(SysSchoolMapper.class));
        }

        @Bean
        SmsOtpService smsOtpService() {
            return mock(SmsOtpService.class);
        }

        @Bean
        SmsAuthService smsAuthService() {
            return mock(SmsAuthService.class);
        }

        @Bean
        SmsAuthController smsAuthController(SmsOtpService otpService, SmsAuthService authService) {
            return new SmsAuthController(otpService, authService, (PublicRateLimitGuard) null);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }
}
