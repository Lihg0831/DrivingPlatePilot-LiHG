package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.controller.AuthController;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.RegisterResultVO;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.captcha.CaptchaVO;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.PasswordResetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * SPEC-06 T6-9: Verifies legacy {@code POST /auth/register} is removed from {@code permitAll}
 * and rejected as unauthenticated (401), while {@code /auth/register/student},
 * {@code /auth/register/coach}, and {@code /auth/register/school} remain {@code permitAll}.
 */
@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = AuthRegisterSecurityTest.TestConfig.class)
class AuthRegisterSecurityTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AuthService authService;

    @Autowired
    private SvgCaptchaService svgCaptchaService;

    @Autowired
    private PasswordResetService passwordResetService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(authService, svgCaptchaService, passwordResetService);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void legacyRegisterEndpointIsNoLongerPermitAllAndRejectsUnauthenticatedRequests() throws Exception {
        MvcResult result = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"u1\",\"password\":\"p1\",\"phone\":\"13800138000\",\"schoolId\":1}"))
                .andReturn();

        int httpStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        boolean rejectedByHttpStatus = httpStatus == 401 || httpStatus == 403;
        boolean rejectedBySecurityJson = false;
        if (!body.isBlank()) {
            JsonNode json = objectMapper.readTree(body);
            int code = json.path("code").asInt(-1);
            rejectedBySecurityJson = code == 401 || code == 403;
        }
        assertThat(rejectedByHttpStatus || rejectedBySecurityJson)
                .as("POST /auth/register must be rejected with 401/403 (not permitAll / 200 ok / 400 validation), status=%s body=%s",
                        httpStatus, body)
                .isTrue();
        verifyNoInteractions(authService);
    }

    @Test
    void legacyRegisterDtoAndControllerMethodAreRemoved() {
        assertThatThrownBy(() -> Class.forName("com.jiakao.ydt.dto.RegisterRequest"))
                .isInstanceOf(ClassNotFoundException.class);
        assertThat(AuthController.class.getDeclaredMethods())
                .extracting(Method::getName)
                .doesNotContain("register");
    }

    @Test
    void roleSpecificRegisterEndpointsRemainPermitAll() throws Exception {
        when(authService.registerStudent(any())).thenReturn(new RegisterResultVO(false, "注册成功"));
        when(authService.registerCoach(any())).thenReturn(new RegisterResultVO(true, "待审核"));
        when(authService.registerSchool(any())).thenReturn(new RegisterResultVO(true, "待审核"));

        mvc.perform(post("/auth/register/student")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"stu1\",\"password\":\"pass1234\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"));
        verify(authService).registerStudent(any());

        mvc.perform(post("/auth/register/coach")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"coach1\",\"password\":\"pass1234\",\"schoolId\":1}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(authService).registerCoach(any());

        mvc.perform(post("/auth/register/school")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"city\":\"武汉\",\"name\":\"测试驾校\",\"shortName\":\"测试\",\"licenseNo\":\"91420100MA4K12345X\",\"username\":\"sch1\",\"password\":\"pass1234\"}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(authService).registerSchool(any());
    }

    @Test
    void captchaRefreshAndPasswordResetEndpointsArePermitAllWithSecurityHeaders() throws Exception {
        when(svgCaptchaService.generate()).thenReturn(new CaptchaVO("cap-1", "data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=", 180));
        when(authService.refreshByToken(anyString(), anyString())).thenReturn(new LoginResponse("new-jwt", null, "new-rt"));

        mvc.perform(get("/auth/captcha"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.captchaId").value("cap-1"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"));

        mvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"rt-token-1\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").value("new-jwt"));

        mvc.perform(post("/auth/password/reset-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"stu1\",\"email\":\"stu1@qq.com\",\"captchaId\":\"cap-1\",\"captchaCode\":\"12\"}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(passwordResetService).sendResetCode(any(), anyString());

        mvc.perform(post("/auth/password/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"stu1\",\"email\":\"stu1@qq.com\",\"code\":\"123456\",\"newPassword\":\"StrongPass99\"}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(passwordResetService).resetPassword(any(), anyString());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {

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
        AuthService authService() {
            return mock(AuthService.class);
        }

        @Bean
        SvgCaptchaService svgCaptchaService() {
            return mock(SvgCaptchaService.class);
        }

        @Bean
        PasswordResetService passwordResetService() {
            return mock(PasswordResetService.class);
        }

        @Bean
        AuthController authController(
                AuthService authService,
                SvgCaptchaService svgCaptchaService,
                PasswordResetService passwordResetService) {
            return new AuthController(authService, null, svgCaptchaService, passwordResetService, (PublicRateLimitGuard) null);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }
}
