package com.jiakao.ydt.evalarena;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.evalarena.controller.EvalArenaController;
import com.jiakao.ydt.evalarena.dto.EvalArenaCaseVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaMetaVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaRunVO;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import com.jiakao.ydt.evalarena.service.EvalArenaService;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EvalArenaController 真实 Spring Security 过滤器链 + @PreAuthorize + ADR-0002 + @AuditLog 契约测试。
 */
@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = EvalArenaControllerTest.TestConfig.class)
class EvalArenaControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private EvalArenaService evalArenaService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(evalArenaService);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void unauthenticatedRequestsReturnEnvelope401AcrossAllEndpoints() throws Exception {
        mvc.perform(get("/admin/eval-arena/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/admin/eval-arena/runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRunJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/admin/eval-arena/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/admin/eval-arena/runs/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/admin/eval-arena/runs/1/cases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        verifyNoInteractions(evalArenaService);
    }

    @Test
    void nonAdminRolesAreRejectedWithEnvelope403() throws Exception {
        for (String role : List.of("STUDENT", "COACH", "SCHOOL")) {
            Authentication auth = authFor(role);

            mvc.perform(get("/admin/eval-arena/meta").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(post("/admin/eval-arena/runs").with(authentication(auth))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validRunJson()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(get("/admin/eval-arena/runs").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(get("/admin/eval-arena/runs/1").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(get("/admin/eval-arena/runs/1/cases").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
        }

        verifyNoInteractions(evalArenaService);
    }

    @Test
    void adminCanAccessAllEvalArenaEndpointsWithAdr0002Envelopes() throws Exception {
        Authentication admin = authFor("ADMIN");
        when(evalArenaService.getMeta()).thenReturn(EvalArenaMetaVO.builder()
                .datasetVersion("v1")
                .totalCases(104)
                .roleCounts(Map.of("STUDENT", 26, "COACH", 26, "SCHOOL", 26, "ADMIN", 26))
                .categoryCounts(Map.of("normal", 32))
                .liveGeminiAvailable(false)
                .presets(List.of())
                .build());
        EvalArenaRunVO runVo = EvalArenaRunVO.builder()
                .id(88L)
                .title("全量评测")
                .datasetVersion("v1")
                .filterRole("ALL")
                .sampleSize(104)
                .executionMode("DETERMINISTIC_SIM")
                .status("PENDING")
                .totalCases(208)
                .completedCases(0)
                .progressPercent(0)
                .build();
        when(evalArenaService.startRun(any(), any())).thenReturn(runVo);
        when(evalArenaService.listRuns(anyInt(), anyInt())).thenReturn(new Page<EvalArenaRunVO>(1, 10, 1).setRecords(List.of(runVo)));
        when(evalArenaService.getRun(88L)).thenReturn(runVo);
        when(evalArenaService.listCaseResults(anyLong(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new Page<EvalArenaCaseVO>(1, 20, 0).setRecords(List.of()));

        mvc.perform(get("/admin/eval-arena/meta").with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCases").value(104));

        mvc.perform(post("/admin/eval-arena/runs").with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRunJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(88));

        mvc.perform(get("/admin/eval-arena/runs").with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].id").value(88));

        mvc.perform(get("/admin/eval-arena/runs/88").with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(88));

        mvc.perform(get("/admin/eval-arena/runs/88/cases").with(authentication(admin))
                        .param("arm", "BASELINE")
                        .param("passed", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(evalArenaService).startRun(any(), any());
    }

    @Test
    void businessExceptionMapsToHttp200FailEnvelope() throws Exception {
        Authentication admin = authFor("ADMIN");
        when(evalArenaService.startRun(any(), any()))
                .thenThrow(new BusinessException(400, "未检测到可用的 Gemini 模型配置"));

        mvc.perform(post("/admin/eval-arena/runs").with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRunJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("未检测到可用的 Gemini 模型配置"));
    }

    @Test
    void startRunMethodCarriesAuditLogWithValidSpelResultId() throws Exception {
        Method m = EvalArenaService.class.getMethod(
                "startRun",
                com.jiakao.ydt.evalarena.dto.StartEvalArenaRunRequest.class,
                SecurityUser.class);
        AuditLog audit = m.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("EVAL_ARENA");
        assertThat(audit.action()).isEqualTo("EVAL_ARENA_START");
        assertThat(audit.resourceType()).isEqualTo("EVAL_RUN");
        assertThat(audit.resourceIdSpel()).isEqualTo("#result?.id");

        StandardEvaluationContext ctx = new StandardEvaluationContext();
        ctx.setVariable("result", EvalArenaRunVO.builder().id(512L).build());
        Object extracted = new SpelExpressionParser().parseExpression(audit.resourceIdSpel()).getValue(ctx);
        assertThat(extracted).isEqualTo(512L);
    }

    private static Authentication authFor(String roleCode) {
        SecurityUser user = new SecurityUser(10L, "user_" + roleCode, "", roleCode, 100L, true);
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static String validRunJson() {
        return """
                {
                  "datasetVersion": "v1",
                  "filterRole": "ALL",
                  "sampleSize": 104,
                  "executionMode": "DETERMINISTIC_SIM",
                  "baseline": {"label": "L2 基准", "orchestration": "l2", "modelName": "gemini-2.5-flash", "tieringEnabled": true},
                  "candidate": {"label": "Supervisor", "orchestration": "supervisor", "modelName": "gemini-2.5-flash", "tieringEnabled": false}
                }
                """;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({SecurityConfig.class, GlobalExceptionHandler.class})
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        EvalArenaService evalArenaService() {
            return mock(EvalArenaService.class);
        }

        @Bean
        EvalArenaController evalArenaController(EvalArenaService service) {
            return new EvalArenaController(service);
        }

        @Bean
        JwtAuthFilter jwtAuthFilter(ObjectMapper objectMapper) {
            return new JwtAuthFilter(
                    mock(JwtUtils.class),
                    objectMapper,
                    mock(SysUserMapper.class),
                    mock(SysSchoolMapper.class));
        }

        @Bean(name = "springSecurityFilterChain")
        FilterChainProxy filterChainProxy(SecurityFilterChain securityFilterChain) {
            return new FilterChainProxy(securityFilterChain);
        }
    }
}
