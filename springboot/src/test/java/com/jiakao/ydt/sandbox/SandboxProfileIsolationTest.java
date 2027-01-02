package com.jiakao.ydt.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.sandbox.config.SandboxInfoContributor;
import com.jiakao.ydt.sandbox.config.SandboxProperties;
import com.jiakao.ydt.sandbox.controller.SandboxController;
import com.jiakao.ydt.sandbox.dto.SandboxStatusVO;
import com.jiakao.ydt.sandbox.service.SandboxDemoPackageSeeder;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.sandbox.service.SandboxRoleService;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.service.AuthService;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * R4 物理隔离契约测试（AC-S5-09）：
 * 1) 所有沙箱 Bean 均强制标注 @Profile({"dev", "demo"}) + @ConditionalOnProperty(app.sandbox.enabled=true)；
 * 2) prod / 默认 Profile / app.sandbox.enabled=false 下容器零加载沙箱 Bean 且 /api/sandbox/** 拒绝放行；
 * 3) dev / demo + app.sandbox.enabled=true 下正常装配、暴露 /actuator/info 标记并放行 /api/sandbox/**。
 */
class SandboxProfileIsolationTest {

    @Test
    void everySandboxBeanClassEnforcesDualProfileAndConditionalOnPropertyIsolation() {
        List<Class<?>> sandboxBeans = List.of(
                SandboxProperties.class,
                SandboxInfoContributor.class,
                SandboxDemoPackageSeeder.class,
                SandboxResetService.class,
                SandboxRoleService.class,
                SandboxController.class
        );
        for (Class<?> clazz : sandboxBeans) {
            Profile profile = clazz.getAnnotation(Profile.class);
            assertThat(profile)
                    .as("%s must carry @Profile({\"dev\", \"demo\"})", clazz.getSimpleName())
                    .isNotNull();
            assertThat(profile.value()).containsExactlyInAnyOrder("dev", "demo");

            ConditionalOnProperty cond = clazz.getAnnotation(ConditionalOnProperty.class);
            assertThat(cond)
                    .as("%s must carry @ConditionalOnProperty(app.sandbox.enabled=true)", clazz.getSimpleName())
                    .isNotNull();
            assertThat(cond.prefix()).isEqualTo("app.sandbox");
            assertThat(cond.name()).containsExactly("enabled");
            assertThat(cond.havingValue()).isEqualTo("true");
            assertThat(cond.matchIfMissing()).isFalse();
        }
    }

    @Test
    void sandboxBeansDoNotLoadUnderProdOrDefaultProfileOrDisabledSwitch() {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withUserConfiguration(SandboxBeanScanConfig.class);

        // 1. Default profile (no dev/demo, app.sandbox.enabled missing) -> zero sandbox beans
        baseRunner.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(SandboxController.class);
            assertThat(ctx).doesNotHaveBean(SandboxRoleService.class);
            assertThat(ctx).doesNotHaveBean(SandboxResetService.class);
            assertThat(ctx).doesNotHaveBean(SandboxInfoContributor.class);
            assertThat(ctx).doesNotHaveBean(SandboxProperties.class);
        });

        // 2. Explicit prod profile even if someone injects APP_SANDBOX_ENABLED=true -> still zero sandbox beans
        baseRunner.withPropertyValues("spring.profiles.active=prod", "app.sandbox.enabled=true")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(SandboxController.class);
                    assertThat(ctx).doesNotHaveBean(SandboxRoleService.class);
                    assertThat(ctx).doesNotHaveBean(SandboxResetService.class);
                    assertThat(ctx).doesNotHaveBean(SandboxInfoContributor.class);
                    assertThat(ctx).doesNotHaveBean(SandboxProperties.class);
                });

        // 3. dev profile with app.sandbox.enabled=false -> zero sandbox beans
        baseRunner.withPropertyValues("spring.profiles.active=dev", "app.sandbox.enabled=false")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(SandboxController.class);
                    assertThat(ctx).doesNotHaveBean(SandboxInfoContributor.class);
                });
    }

    @Test
    void sandboxBeansLoadUnderDevOrDemoWhenExplicitlyEnabledAndContributeActuatorInfo() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(SandboxBeanScanConfig.class);

        for (String profile : List.of("dev", "demo")) {
            runner.withPropertyValues("spring.profiles.active=" + profile, "app.sandbox.enabled=true")
                    .run(ctx -> {
                        assertThat(ctx).hasSingleBean(SandboxProperties.class);
                        assertThat(ctx).hasSingleBean(SandboxInfoContributor.class);
                        assertThat(ctx).hasSingleBean(SandboxRoleService.class);
                        assertThat(ctx).hasSingleBean(SandboxController.class);

                        Info.Builder infoBuilder = new Info.Builder();
                        ctx.getBean(SandboxInfoContributor.class).contribute(infoBuilder);
                        Info info = infoBuilder.build();
                        assertThat(info.getDetails()).containsKey("sandbox");
                    });
        }
    }

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ActiveProfiles("prod")
    @TestPropertySource(properties = {"app.sandbox.enabled=true"})
    @ContextConfiguration(classes = ProdSecurityMvcConfig.class)
    class ProdProfileSecurityFilterTests {
        @Autowired
        private WebApplicationContext context;

        @Test
        void prodProfileRejectsSandboxEndpointsAtRealSecurityFilterChain() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            mvc.perform(get("/api/sandbox/status").contextPath("/api"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mvc.perform(post("/api/sandbox/switch-role").contextPath("/api")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleCode\":\"ADMIN\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mvc.perform(post("/api/sandbox/reset").contextPath("/api"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ActiveProfiles("dev")
    @TestPropertySource(properties = {"app.sandbox.enabled=false"})
    @ContextConfiguration(classes = ProdSecurityMvcConfig.class)
    class DevDisabledProfileSecurityFilterTests {
        @Autowired
        private WebApplicationContext context;

        @Test
        void devProfileWithSandboxDisabledRejectsSandboxEndpoints() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            mvc.perform(get("/api/sandbox/status").contextPath("/api"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ActiveProfiles("dev")
    @TestPropertySource(properties = {"app.sandbox.enabled=true"})
    @ContextConfiguration(classes = DevSecurityMvcConfig.class)
    class DevEnabledProfileSecurityFilterTests {
        @Autowired
        private WebApplicationContext context;

        @Test
        void devProfileWithSandboxEnabledPermitsSandboxEndpointsAtRealSecurityFilterChain() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            mvc.perform(get("/api/sandbox/status").contextPath("/api"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.enabled").value(true));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties
    @Import({
            SandboxProperties.class,
            SandboxInfoContributor.class,
            SandboxResetService.class,
            SandboxRoleService.class,
            SandboxController.class
    })
    static class SandboxBeanScanConfig {
        @Bean org.springframework.jdbc.core.JdbcTemplate jdbcTemplate() { return mock(org.springframework.jdbc.core.JdbcTemplate.class); }
        @Bean org.springframework.transaction.PlatformTransactionManager transactionManager() { return mock(org.springframework.transaction.PlatformTransactionManager.class); }
        @Bean org.springframework.security.crypto.password.PasswordEncoder passwordEncoder() { return mock(org.springframework.security.crypto.password.PasswordEncoder.class); }
        @Bean SysUserMapper sysUserMapper() { return mock(SysUserMapper.class); }
        @Bean SysSchoolMapper sysSchoolMapper() { return mock(SysSchoolMapper.class); }
        @Bean com.jiakao.ydt.mapper.SysCoachMapper sysCoachMapper() { return mock(com.jiakao.ydt.mapper.SysCoachMapper.class); }
        @Bean com.jiakao.ydt.mapper.SysStudentMapper sysStudentMapper() { return mock(com.jiakao.ydt.mapper.SysStudentMapper.class); }
        @Bean com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper sysSchoolInviteCodeMapper() { return mock(com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizQuestionMapper bizQuestionMapper() { return mock(com.jiakao.ydt.mapper.BizQuestionMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizExamVenueMapper bizExamVenueMapper() { return mock(com.jiakao.ydt.mapper.BizExamVenueMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizExamRouteMapper bizExamRouteMapper() { return mock(com.jiakao.ydt.mapper.BizExamRouteMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizVehicleMapper bizVehicleMapper() { return mock(com.jiakao.ydt.mapper.BizVehicleMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizCoachScheduleMapper bizCoachScheduleMapper() { return mock(com.jiakao.ydt.mapper.BizCoachScheduleMapper.class); }
        @Bean com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper bizTrainingPackageMapper() { return mock(com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper.class); }
        @Bean com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper bizAgreementTemplateMapper() { return mock(com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizEnrollmentMapper bizEnrollmentMapper() { return mock(com.jiakao.ydt.mapper.BizEnrollmentMapper.class); }
        @Bean com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper bizTuitionOrderMapper() { return mock(com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper.class); }
        @Bean com.jiakao.ydt.billing.mapper.BizTuitionBillMapper bizTuitionBillMapper() { return mock(com.jiakao.ydt.billing.mapper.BizTuitionBillMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizAppointmentMapper bizAppointmentMapper() { return mock(com.jiakao.ydt.mapper.BizAppointmentMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizTrainingMapper bizTrainingMapper() { return mock(com.jiakao.ydt.mapper.BizTrainingMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizExamRegistrationMapper bizExamRegistrationMapper() { return mock(com.jiakao.ydt.mapper.BizExamRegistrationMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizMockExamMapper bizMockExamMapper() { return mock(com.jiakao.ydt.mapper.BizMockExamMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizWrongBookMapper bizWrongBookMapper() { return mock(com.jiakao.ydt.mapper.BizWrongBookMapper.class); }
        @Bean com.jiakao.ydt.mapper.BizReviewMapper bizReviewMapper() { return mock(com.jiakao.ydt.mapper.BizReviewMapper.class); }
        @Bean com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper bizPlatformFeedbackMapper() { return mock(com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper.class); }
        @Bean AuthService authService() { return mock(AuthService.class); }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfig.class)
    static class ProdSecurityMvcConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean JwtAuthFilter jwtAuthFilter(ObjectMapper mapper) {
            return new JwtAuthFilter(mock(JwtUtils.class), mapper, mock(SysUserMapper.class), mock(SysSchoolMapper.class));
        }
        @Bean ProbeSandboxController probeSandboxController() { return new ProbeSandboxController(); }
        @Bean FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) { return new FilterChainProxy(chain); }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, SandboxController.class})
    static class DevSecurityMvcConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean JwtAuthFilter jwtAuthFilter(ObjectMapper mapper) {
            return new JwtAuthFilter(mock(JwtUtils.class), mapper, mock(SysUserMapper.class), mock(SysSchoolMapper.class));
        }
        @Bean SandboxResetService sandboxResetService() { return mock(SandboxResetService.class); }
        @Bean SandboxRoleService sandboxRoleService() {
            SandboxRoleService svc = mock(SandboxRoleService.class);
            when(svc.getStatus()).thenReturn(new SandboxStatusVO(true, List.of("dev"), false, List.of()));
            return svc;
        }
        @Bean FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) { return new FilterChainProxy(chain); }
    }

    @RestController
    static class ProbeSandboxController {
        @GetMapping("/sandbox/status")
        R<SandboxStatusVO> status() {
            return R.ok(new SandboxStatusVO(true, List.of("probe"), false, List.of()));
        }

        @PostMapping("/sandbox/switch-role")
        R<String> switchRole() {
            return R.ok("reached");
        }

        @PostMapping("/sandbox/reset")
        R<String> reset() {
            return R.ok("reached");
        }
    }
}
