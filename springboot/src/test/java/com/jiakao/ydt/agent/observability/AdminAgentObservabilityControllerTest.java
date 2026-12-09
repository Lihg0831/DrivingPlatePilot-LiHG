package com.jiakao.ydt.agent.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.controller.AdminAgentObservabilityController;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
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

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SPEC-03 T3-4 (FR-03-03, FR-03-09, AC-03-07) real Spring Security + Method Security + MockMvc tests.
 */
@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = AdminAgentObservabilityControllerTest.TestConfig.class)
class AdminAgentObservabilityControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private BizAiAgentRunMapper mapper;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(mapper);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void unauthenticatedRequestReturns401Envelope() throws Exception {
        mvc.perform(get("/admin/agent-observability/runs/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        verifyNoInteractions(mapper);
    }

    @Test
    void nonAdminRolesAreDeniedWith403Envelope() throws Exception {
        for (String role : List.of("STUDENT", "COACH", "SCHOOL")) {
            mvc.perform(get("/admin/agent-observability/runs/42")
                            .with(authentication(authFor(role))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权限访问"));
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void adminMissingRunReturns404Envelope() throws Exception {
        when(mapper.selectById(999L)).thenReturn(null);

        mvc.perform(get("/admin/agent-observability/runs/999")
                        .with(authentication(authFor("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("Agent 运行不存在"));
    }

    @Test
    void adminReadsCrossOwnerRunWithRedactedSpansAndNoSecretsOrPayloads() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.useRunId(42L);
        var sp = recorder.beginSpan(AgentTrajectoryEvent.SPAN_EXPERT, "fact_expert", "",
                "手机 13800138000 Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc");
        recorder.endSpan(sp, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "完成");

        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(42L);
        row.setUserId(888L); // owned by a STUDENT, read cross-owner by ADMIN
        row.setRoleCode("STUDENT");
        row.setAgentType("STUDENT_DRIVING");
        row.setGraphId("student_driving_graph");
        row.setModelName("qwen-plus");
        row.setModelConfigSource("ROLE");
        row.setModelScopeCode("STUDENT");
        row.setModelGlobalRevision(2);
        row.setModelRoleRevision(5);
        row.setModelBaseUrl("https://secret-internal.example.com/v1");
        row.setTitle("科目一练习建议");
        row.setRequestJson("{\"secretPrompt\":\"RAW_PROMPT_SHOULD_NOT_LEAK\"}");
        row.setResultJson("{\"delivery\":\"RAW_DELIVERY_SHOULD_NOT_LEAK\"}");
        row.setSummary("RAW_SUMMARY_SHOULD_NOT_LEAK");
        row.setStatus("DEGRADED");
        row.setDegraded(true);
        row.setDegradedReasonCode("MAX_ROUNDS");
        row.setErrorType("GuardrailTrip");
        row.setErrorMessage("sk-supersecret-key-1234567890 jdbc:mysql://10.0.0.1/db");
        row.setStartedAt(LocalDateTime.of(2026, 12, 8, 12, 0, 0));
        row.setCompletedAt(LocalDateTime.of(2026, 12, 8, 12, 0, 10));
        row.setDurationMs(10_000L);
        row.setLlmCalls(6);
        row.setToolCalls(2);
        row.setInputTokens(1200L);
        row.setOutputTokens(400L);
        row.setUsageSource("PROVIDER");
        row.setTrajectoryJson(new AiHistoryJsonCodec(new ObjectMapper()).writeTrajectory(recorder.persistedEvents()));

        when(mapper.selectById(42L)).thenReturn(row);

        String body = mvc.perform(get("/admin/agent-observability/runs/42")
                        .with(authentication(authFor("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").value(42))
                .andExpect(jsonPath("$.data.roleCode").value("STUDENT"))
                .andExpect(jsonPath("$.data.degraded").value(true))
                .andExpect(jsonPath("$.data.degradedReasonCode").value("MAX_ROUNDS"))
                .andExpect(jsonPath("$.data.degradedReasonLabel").value("轮次上限"))
                .andExpect(jsonPath("$.data.model.modelName").value("qwen-plus"))
                .andExpect(jsonPath("$.data.model.configSource").value("ROLE"))
                .andExpect(jsonPath("$.data.model.globalRevision").value(2))
                .andExpect(jsonPath("$.data.model.roleRevision").value(5))
                .andExpect(jsonPath("$.data.metrics.queuedAt").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.queueWaitMs").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.firstFeedbackMs").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.cachedTokens").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.llmCalls").value(6))
                .andExpect(jsonPath("$.data.metrics.usageSource").value("PROVIDER"))
                .andExpect(jsonPath("$.data.spansTruncated").value(false))
                .andExpect(jsonPath("$.data.spans.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(
                "RAW_PROMPT_SHOULD_NOT_LEAK",
                "RAW_DELIVERY_SHOULD_NOT_LEAK",
                "RAW_SUMMARY_SHOULD_NOT_LEAK",
                "secret-internal.example.com",
                "13800138000",
                "eyJhbGciOiJIUzI1NiJ9",
                "sk-supersecret",
                "jdbc:mysql://");
    }

    @Test
    void adminReadsHistoricalRowWithNullMetricsAndLegacyTrajectoryAndCapsSpansAt200() throws Exception {
        // Legacy row with >200 legacy events and NULL observability columns
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        for (int i = 0; i < 210; i++) {
            recorder.recordModel(AgentTrajectoryEvent.MODEL, "expert", "qwen-plus",
                    "s", "i", "o", AgentTrajectoryRecorder.UsageReport.provider(1, 1), 1L, null, "k");
        }
        BizAiAgentRun legacy = new BizAiAgentRun();
        legacy.setId(55L);
        legacy.setUserId(2L);
        legacy.setRoleCode("COACH");
        legacy.setAgentType("COACH_TEACHING");
        legacy.setStatus("SUCCEEDED");
        legacy.setDegraded(false);
        legacy.setDurationMs(500L);
        legacy.setTrajectoryJson(new AiHistoryJsonCodec(new ObjectMapper()).writeTrajectory(recorder.events()));

        when(mapper.selectById(55L)).thenReturn(legacy);

        mvc.perform(get("/admin/agent-observability/runs/55")
                        .with(authentication(authFor("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.metrics.llmCalls").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.cachedTokens").value(nullValue()))
                .andExpect(jsonPath("$.data.metrics.usageSource").value(nullValue()))
                .andExpect(jsonPath("$.data.spansTruncated").value(true))
                .andExpect(jsonPath("$.data.spans.length()").value(200));
    }

    @Test
    void toolSpanFallsBackToAgentNameAndRedactsBareBearerSqlAndStackTraces() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        var sp = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "WRONG_BOOK", "",
                "Bearer bareTok_999 SELECT id FROM sys_user WHERE id=1\n\tat com.jiakao.ydt.Foo.bar(Foo.java:99)");
        recorder.endSpan(sp, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "完成");

        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(77L);
        row.setUserId(888L);
        row.setRoleCode("STUDENT");
        row.setAgentType("STUDENT_DRIVING");
        row.setStatus("FAILED");
        row.setDegraded(true);
        row.setErrorType("RuntimeException");
        row.setErrorMessage("### SQL: UPDATE biz_user SET a=1\nCaused by: java.lang.IllegalStateException: secret_detail");
        row.setDurationMs(320L);
        row.setTrajectoryJson(new AiHistoryJsonCodec(new ObjectMapper()).writeTrajectory(recorder.persistedEvents()));

        when(mapper.selectById(77L)).thenReturn(row);

        String body = mvc.perform(get("/admin/agent-observability/runs/77")
                        .with(authentication(authFor("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.spans.length()").value(2))
                .andExpect(jsonPath("$.data.spans[0].spanType").value(AgentTrajectoryEvent.SPAN_TOOL))
                .andExpect(jsonPath("$.data.spans[0].status").value(AgentTrajectoryEvent.SPAN_STARTED))
                .andExpect(jsonPath("$.data.spans[0].toolName").value("WRONG_BOOK"))
                .andExpect(jsonPath("$.data.spans[1].spanType").value(AgentTrajectoryEvent.SPAN_TOOL))
                .andExpect(jsonPath("$.data.spans[1].status").value(AgentTrajectoryEvent.SPAN_SUCCEEDED))
                .andExpect(jsonPath("$.data.spans[1].toolName").value("WRONG_BOOK"))
                .andExpect(jsonPath("$.data.spans[1].summary").value("完成"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(
                "bareTok_999",
                "SELECT id FROM sys_user",
                "Foo.java:99",
                "### SQL:",
                "UPDATE biz_user",
                "Caused by:",
                "IllegalStateException",
                "secret_detail");
    }

    private static Authentication authFor(String role) {
        SecurityUser user = new SecurityUser(10L, role.toLowerCase(), "", role, null, true);
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableMethodSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, GlobalExceptionHandler.class})
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        AiHistoryJsonCodec aiHistoryJsonCodec(ObjectMapper objectMapper) {
            return new AiHistoryJsonCodec(objectMapper);
        }

        @Bean
        JwtAuthFilter jwtAuthFilter(ObjectMapper objectMapper) {
            return new JwtAuthFilter(
                    mock(JwtUtils.class),
                    objectMapper,
                    mock(SysUserMapper.class),
                    mock(SysSchoolMapper.class));
        }

        @Bean
        BizAiAgentRunMapper bizAiAgentRunMapper() {
            return mock(BizAiAgentRunMapper.class);
        }

        @Bean
        AgentObservabilityService agentObservabilityService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec codec) {
            return new AgentObservabilityService(mapper, codec);
        }

        @Bean
        AdminAgentObservabilityController adminAgentObservabilityController(AgentObservabilityService service) {
            return new AdminAgentObservabilityController(service);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }
}
