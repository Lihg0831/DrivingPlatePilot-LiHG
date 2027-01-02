package com.jiakao.ydt.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentRunPersistenceService;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.mapper.BizAiUsageLedgerMapper;
import com.jiakao.ydt.finops.mapper.SysAiFinopsConfigMapper;
import com.jiakao.ydt.finops.mapper.SysAiModelPricingMapper;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiEnvelopeAndAiMetricsTest {

    @Test
    void apiEnvelopeMetricsFilterClassifiesResponsesByRCodeAndPatternWithoutBuffering() throws Exception {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        ApiEnvelopeMetricsFilter filter = new ApiEnvelopeMetricsFilter(registry);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(new ApiEnvelopeResponseAdvice(), new GlobalExceptionHandler())
                .addFilters(new TraceContextFilter(), filter)
                .build();

        mvc.perform(get("/test/items/42")).andExpect(status().isOk());
        mvc.perform(get("/test/items/99")).andExpect(status().isOk());
        mvc.perform(get("/test/bad")).andExpect(status().isOk());
        mvc.perform(get("/test/boom")).andExpect(status().isOk());
        mvc.perform(get("/test/stream")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus"));

        Counter okCounter = registry.find("ydt.api.responses")
                .tag("uri", "/test/items/{id}")
                .tag("method", "GET")
                .tag("r_code", "0")
                .tag("outcome", "SUCCESS")
                .counter();
        assertThat(okCounter).isNotNull();
        assertThat(okCounter.count()).isEqualTo(2.0d);

        Counter clientErrCounter = registry.find("ydt.api.responses")
                .tag("uri", "/test/bad")
                .tag("r_code", "400")
                .tag("outcome", "CLIENT_ERROR")
                .counter();
        assertThat(clientErrCounter).isNotNull();
        assertThat(clientErrCounter.count()).isEqualTo(1.0d);

        Counter serverErrCounter = registry.find("ydt.api.responses")
                .tag("uri", "/test/boom")
                .tag("r_code", "500")
                .tag("outcome", "SERVER_ERROR")
                .counter();
        assertThat(serverErrCounter).isNotNull();
        assertThat(serverErrCounter.count()).isEqualTo(1.0d);

        assertThat(registry.find("ydt.api.responses").tag("uri", "/test/stream").counter()).isNull();
        assertThat(registry.find("ydt.api.responses").tag("uri", "/actuator/prometheus").counter()).isNull();

        Timer latency = registry.find("ydt.api.latency")
                .tag("uri", "/test/items/{id}")
                .tag("r_code", "0")
                .timer();
        assertThat(latency).isNotNull();
        assertThat(latency.count()).isEqualTo(2L);

        String scrape = registry.scrape();
        assertThat(scrape)
                .contains("ydt_api_responses_total")
                .contains("ydt_api_latency_seconds");
    }

    @Test
    void jwtAuthFilterExpiredAndInvalidBearer401AreCapturedInApiMetrics() throws Exception {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        ApiEnvelopeMetricsFilter metricsFilter = new ApiEnvelopeMetricsFilter(registry);
        JwtUtils jwtUtils = mock(JwtUtils.class);
        when(jwtUtils.parse("expired-tok")).thenThrow(new ExpiredJwtException(null, null, "expired"));
        when(jwtUtils.parse("bad-tok")).thenThrow(new JwtException("invalid"));
        JwtAuthFilter jwtFilter = new JwtAuthFilter(
                jwtUtils, new ObjectMapper(), mock(SysUserMapper.class), mock(SysSchoolMapper.class));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(new ApiEnvelopeResponseAdvice(), new GlobalExceptionHandler())
                .addFilters(new TraceContextFilter(), metricsFilter, jwtFilter)
                .build();

        mvc.perform(get("/test/items/1").header("Authorization", "Bearer expired-tok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/test/items/2").header("Authorization", "Bearer bad-tok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Counter unauthorizedCounter = registry.find("ydt.api.responses")
                .tag("method", "GET")
                .tag("r_code", "401")
                .tag("outcome", "CLIENT_ERROR")
                .counter();
        assertThat(unauthorizedCounter).isNotNull();
        assertThat(unauthorizedCounter.count()).isEqualTo(2.0d);

        Timer unauthorizedLatency = registry.find("ydt.api.latency")
                .tag("method", "GET")
                .tag("r_code", "401")
                .tag("outcome", "CLIENT_ERROR")
                .timer();
        assertThat(unauthorizedLatency).isNotNull();
        assertThat(unauthorizedLatency.count()).isEqualTo(2L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aiObservabilityMetricsRecordsTtftTokensAndAgentDegradedRatioAndExposesPrometheus() throws Exception {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        AiObservabilityMetrics metrics = new AiObservabilityMetrics(registry);

        Gauge ratioGauge = registry.find("ydt.agent.degraded.ratio").gauge();
        assertThat(ratioGauge).isNotNull();
        assertThat(ratioGauge.value()).isEqualTo(0.0d);

        // 1) OpenAiChatService streaming TTFT
        OpenAiProperties openAiProps = new OpenAiProperties();
        openAiProps.setApiKey("sk-test");
        openAiProps.setChatModel("gemini-2.5-flash");
        openAiProps.setBaseUrl("https://mock.local/v1");
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<InputStream> streamResp = mock(HttpResponse.class);
        String sseBody = """
                data: {"choices":[{"delta":{"content":"你好"}}]}

                data: {"choices":[{"delta":{"content":"，驾考"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        when(streamResp.statusCode()).thenReturn(200);
        when(streamResp.body()).thenReturn(new ByteArrayInputStream(sseBody.getBytes(StandardCharsets.UTF_8)));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(streamResp);

        OpenAiChatService openAiService = new OpenAiChatService(openAiProps, new ObjectMapper());
        ReflectionTestUtils.setField(openAiService, "httpClient", httpClient);
        ReflectionTestUtils.setField(openAiService, "observabilityMetrics", metrics);
        AiChatRequest chatReq = new AiChatRequest();
        chatReq.setMessage("科目一多少分及格");
        List<String> deltas = new ArrayList<>();
        openAiService.streamResult(null, chatReq, deltas::add);
        assertThat(deltas).containsExactly("你好", "，驾考");

        Timer ttft = registry.find("ydt.llm.ttft")
                .tag("feature", "HOME_CHAT")
                .tag("model", "gemini-2.5-flash")
                .timer();
        assertThat(ttft).isNotNull();
        assertThat(ttft.count()).isEqualTo(1L);

        // 2) FinopsUsageService token counter
        FinopsUsageService finopsService = new FinopsUsageService(
                new FinopsProperties(),
                mock(SysAiFinopsConfigMapper.class),
                mock(SysAiModelPricingMapper.class),
                mock(BizAiUsageLedgerMapper.class));
        ReflectionTestUtils.setField(finopsService, "observabilityMetrics", metrics);
        finopsService.recordCall("STUDENT", 1L, 1L, "HOME_CHAT", null,
                "OPENAI_COMPATIBLE", "gemini-2.5-flash", "STANDARD", false,
                120L, 45L, 30L, "PROVIDER", 210L);

        assertThat(registry.find("ydt.llm.tokens")
                .tag("feature", "HOME_CHAT")
                .tag("model", "gemini-2.5-flash")
                .tag("usage_source", "PROVIDER")
                .tag("token_type", "input")
                .counter().count()).isEqualTo(120.0d);
        assertThat(registry.find("ydt.llm.tokens")
                .tag("token_type", "output")
                .counter().count()).isEqualTo(45.0d);
        assertThat(registry.find("ydt.llm.tokens")
                .tag("token_type", "cached")
                .counter().count()).isEqualTo(30.0d);

        // 3) AgentRunPersistenceService agent run + degraded ratio
        AiAgentRunService runService = mock(AiAgentRunService.class);
        AgentRunEventHub eventHub = new AgentRunEventHub();
        AgentRunPersistenceService persistence = new AgentRunPersistenceService(runService, eventHub);
        ReflectionTestUtils.setField(persistence, "observabilityMetrics", metrics);

        AgentTrajectoryRecorder rec1 = mock(AgentTrajectoryRecorder.class);
        when(rec1.graphModel()).thenReturn("gemini-2.5-flash");
        when(rec1.metricsSnapshot(anyBoolean(), any()))
                .thenReturn(new AgentRunMetrics(null, 10L, 85L, 1, 2, 100L, 50L, null, "PROVIDER", null));

        AgentOrchestration stuOrch = new AgentOrchestration(
                "student-v2", "STUDENT", 1, 1, 100L, 50L, 150L, "l2_author", "", false, "");
        AgentOrchestration coachOrch = new AgentOrchestration(
                "coach-v2", "COACH", 1, 1, 100L, 50L, 150L, "l2_author", "maxDeadline", true, "TIMEOUT");
        persistence.persistSuccess(null, 10L, "STUDENT", "student-v2", "ok",
                List.of(), false, "summary", stuOrch, rec1, null, System.nanoTime());
        persistence.persistSuccess(null, 11L, "COACH", "coach-v2", "ok",
                List.of(), true, "degraded", coachOrch, rec1, "TIMEOUT", System.nanoTime());

        assertThat(ratioGauge.value()).isEqualTo(0.5d);
        assertThat(registry.find("ydt.agent.runs")
                .tag("role", "STUDENT")
                .tag("status", "SUCCEEDED")
                .tag("degraded", "false")
                .counter().count()).isEqualTo(1.0d);
        assertThat(registry.find("ydt.agent.runs")
                .tag("role", "COACH")
                .tag("status", "DEGRADED")
                .tag("degraded", "true")
                .counter().count()).isEqualTo(1.0d);
        assertThat(registry.find("ydt.agent.run.duration").tag("role", "COACH").timer().count()).isEqualTo(1L);

        // 4) AgentRunPersistenceService persistFailure & abandon
        AgentTrajectoryRecorder failRec = new AgentTrajectoryRecorder("student-v2", Roles.STUDENT);
        persistence.persistFailure(null, 12L, Roles.STUDENT, "student-v2", failRec, null, List.of());
        assertThat(registry.find("ydt.agent.runs")
                .tag("role", Roles.STUDENT)
                .tag("orchestration", "student-v2")
                .tag("status", "FAILED")
                .tag("degraded", "false")
                .counter().count()).isEqualTo(1.0d);

        SecurityUser stu = new SecurityUser(10L, "stu10", "", Roles.STUDENT, 1L, true);
        ResolvedAgentModelConfig modelCfg = new ResolvedAgentModelConfig(
                AgentModelScope.STUDENT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://mock.local", "gemini-2.5-flash", "sk-test", "fp", "https://mock.local",
                1, 1, 1, AgentModelConfigSource.ROLE);
        Object issued = ReflectionTestUtils.getField(AgentGraphExecutionService.class, "ISSUED");
        Constructor<?> preparedCtor = Arrays.stream(AgentGraphExecutionService.Prepared.class.getDeclaredConstructors())
                .filter(c -> c.getParameterCount() == 11)
                .findFirst()
                .orElseThrow();
        AgentGraphRequest req = new AgentGraphRequest(
                "student-v2", "STUDENT_DRIVING", "STUDY_PLAN", "学情分析", 30, 1, 5, null, null);
        AgentGraphExecutionService.Prepared prepared = (AgentGraphExecutionService.Prepared) preparedCtor.newInstance(
                stu, req,
                (RoleAgentType) null, 13L, "req-13", System.nanoTime() + 1_000_000_000L,
                LocalDateTime.now(), modelCfg, issued,
                System.nanoTime() - 5_000_000L, 5L);
        persistence.abandon(prepared);
        assertThat(registry.find("ydt.agent.runs")
                .tag("role", Roles.STUDENT)
                .tag("orchestration", "student-v2")
                .tag("status", "INTERRUPTED")
                .tag("degraded", "false")
                .counter().count()).isEqualTo(1.0d);

        String scrape = registry.scrape();
        assertThat(scrape)
                .contains("ydt_llm_ttft_seconds")
                .contains("ydt_llm_tokens_total")
                .contains("ydt_agent_run_duration_seconds")
                .contains("ydt_agent_runs_total")
                .contains("ydt_agent_degraded_ratio");
        eventHub.shutdown();
    }

    @RestController
    static class SampleController {
        @GetMapping("/test/items/{id}")
        R<String> item(@PathVariable long id) {
            return R.ok("item-" + id);
        }

        @GetMapping("/test/bad")
        R<Void> bad() {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "参数无效");
        }

        @GetMapping("/test/boom")
        R<Void> boom() {
            throw new IllegalStateException("unexpected");
        }

        @GetMapping(value = "/test/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter stream() {
            SseEmitter emitter = new SseEmitter(1000L);
            emitter.complete();
            return emitter;
        }
    }
}
