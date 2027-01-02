package com.jiakao.ydt.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRunService;
import com.jiakao.ydt.agent.graph.runtime.AgentRunPersistenceService;
import com.jiakao.ydt.agent.graph.runtime.AgentRunPreparationService;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.ai.chatagent.HomeChatToolCatalog;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.lifecycle.LifecycleAdminController;
import com.jiakao.ydt.lifecycle.TableLifecycleArchiverService;
import com.jiakao.ydt.lifecycle.TableLifecycleProperties;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 包 6 黑盒端到端验收测试（不依赖外部 Redis / Prometheus 抓取器 / 外部大模型 Key）。
 */
class Pkg6EndToEndAcceptanceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @AfterEach
    void cleanMdc() {
        MDC.clear();
    }

    // ------------------------------------------------------------------
    // 1. /actuator/prometheus 暴露、Prometheus 抓取格式与 SecurityConfig 门禁
    // ------------------------------------------------------------------

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = PrometheusSecurityConfig.class)
    class PrometheusExposureAndSecurityAcceptanceTest {

        @Autowired
        private WebApplicationContext context;
        @Autowired
        private FilterChainProxy securityChain;
        @Autowired
        private PrometheusMeterRegistry registry;
        @Autowired
        private AiObservabilityMetrics aiMetrics;

        private MockMvc mvc() {
            return MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(new TraceContextFilter(), new ApiEnvelopeMetricsFilter(registry))
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                    .build();
        }

        private void emitAllRequiredMetrics() throws Exception {
            mvc().perform(get("/pkg6/ok")).andExpect(status().isOk());
            aiMetrics.recordLlmTtft("HOME_CHAT", "gemini-2.5-flash", 145L);
            aiMetrics.recordLlmTokens("HOME_CHAT", "gemini-2.5-flash", "PROVIDER", 120L, 45L, 30L);
            aiMetrics.recordAgentRun("STUDENT", "l2_author", "SUCCEEDED", false, 320L);
            aiMetrics.recordAgentRun("COACH", "l2_author", "DEGRADED", true, 510L);
        }

        @Test
        void anonymousAndNonAdminAreRejectedWhileAdminScrapesAllPkg6Metrics() throws Exception {
            emitAllRequiredMetrics();

            MvcResult anonResult = mvc().perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(MAPPER.readTree(anonResult.getResponse().getContentAsString()).path("code").asInt(-1))
                    .isEqualTo(401);
        }

        @Test
        @WithMockUser(roles = "STUDENT")
        void studentCannotScrapePrometheusEndpoint() throws Exception {
            emitAllRequiredMetrics();

            MvcResult studentResult = mvc().perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(MAPPER.readTree(studentResult.getResponse().getContentAsString()).path("code").asInt(-1))
                    .isEqualTo(403);
        }

        @Test
        @WithMockUser(roles = "ADMIN")
        void adminScrapesPrometheusFormatContainingAllFiveRequiredPkg6Metrics() throws Exception {
            emitAllRequiredMetrics();

            MvcResult adminResult = mvc().perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn();
            String scrape = adminResult.getResponse().getContentAsString();
            assertThat(scrape)
                    .contains("ydt_api_responses_total")
                    .contains("ydt_llm_ttft_seconds")
                    .contains("ydt_llm_tokens_total")
                    .contains("ydt_agent_run_duration_seconds")
                    .contains("ydt_agent_degraded_ratio");
        }
    }

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = PrometheusSecurityConfig.class)
    @TestPropertySource(properties = "app.observability.prometheus-public=true")
    class PrometheusPublicSwitchAcceptanceTest {

        @Autowired
        private WebApplicationContext context;
        @Autowired
        private FilterChainProxy securityChain;
        @Autowired
        private PrometheusMeterRegistry registry;
        @Autowired
        private AiObservabilityMetrics aiMetrics;

        @Test
        void anonymousCanScrapePrometheusWhenPublicSwitchIsEnabled() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(new TraceContextFilter(), new ApiEnvelopeMetricsFilter(registry))
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                    .build();
            mvc.perform(get("/pkg6/ok")).andExpect(status().isOk());
            aiMetrics.recordLlmTtft("HOME_CHAT", "gemini-2.5-flash", 90L);
            aiMetrics.recordLlmTokens("HOME_CHAT", "gemini-2.5-flash", "PROVIDER", 10L, 5L, 0L);
            aiMetrics.recordAgentRun("ADMIN", "l2_author", "SUCCEEDED", false, 180L);

            MvcResult res = mvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(res.getResponse().getContentAsString())
                    .contains("ydt_api_responses_total")
                    .contains("ydt_llm_ttft_seconds")
                    .contains("ydt_llm_tokens_total")
                    .contains("ydt_agent_run_duration_seconds")
                    .contains("ydt_agent_degraded_ratio");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, ApiEnvelopeResponseAdvice.class, GlobalExceptionHandler.class})
    static class PrometheusSecurityConfig {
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
        PrometheusMeterRegistry prometheusMeterRegistry() {
            return new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        }

        @Bean
        AiObservabilityMetrics aiObservabilityMetrics(PrometheusMeterRegistry registry) {
            return new AiObservabilityMetrics(registry);
        }

        @Bean
        PrometheusSampleController prometheusSampleController(PrometheusMeterRegistry registry) {
            return new PrometheusSampleController(registry);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    @RestController
    static class PrometheusSampleController {
        private final PrometheusMeterRegistry registry;

        PrometheusSampleController(PrometheusMeterRegistry registry) {
            this.registry = registry;
        }

        @GetMapping("/pkg6/ok")
        R<String> ok() {
            return R.ok("ok");
        }

        @GetMapping(value = "/actuator/prometheus", produces = "text/plain; version=0.0.4; charset=utf-8")
        String prometheus() {
            return registry.scrape();
        }
    }

    // ------------------------------------------------------------------
    // 2. X-Trace-Id 全链路透传：HTTP -> Response Header -> TraceMdcSupport -> @Async & AgentGraphAsyncExecutor
    // ------------------------------------------------------------------

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = TracePropagationConfig.class)
    class TraceIdEndToEndPropagationAcceptanceTest {

        @Autowired
        private WebApplicationContext context;
        @Autowired
        private AsyncTraceProbeService asyncProbeService;

        @Test
        void propagatesIncomingAndGeneratedTraceIdThroughHttpHeaderAsyncAndAgentGraphExecutor() throws Exception {
            AiAgentProperties agentProps = new AiAgentProperties();
            agentProps.setEnabled(true);
            AiAgentRunService runService = mock(AiAgentRunService.class);
            when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(9001L);
            when(runService.isRunning(any(), anyLong())).thenReturn(true);

            AgentRunPreparationService prepService = new AgentRunPreparationService(
                    agentProps, new RoleAgentProfileRegistry(), runService, (AgentModelResolver) null);
            AgentGraphRunService graphRunService = mock(AgentGraphRunService.class);
            AgentRunPersistenceService persistenceService = mock(AgentRunPersistenceService.class);
            when(persistenceService.isRunning(any(), anyLong())).thenReturn(true);

            AtomicReference<String> agentWorkerTraceId = new AtomicReference<>();
            AtomicReference<String> agentWorkerThreadName = new AtomicReference<>();
            AtomicReference<CountDownLatch> workerDone = new AtomicReference<>(new CountDownLatch(1));

            when(graphRunService.effectiveRoleCode(any())).thenReturn("STUDENT");
            when(graphRunService.createRunRecorder(any()))
                    .thenReturn(new AgentTrajectoryRecorder("student_driving_graph", "STUDENT"));
            when(graphRunService.execute(any(), any())).thenAnswer(inv -> {
                agentWorkerTraceId.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
                agentWorkerThreadName.set(Thread.currentThread().getName());
                workerDone.get().countDown();
                return new AgentGraphRunService.RunOutput(
                        null,
                        null,
                        List.of(),
                        false,
                        "ok",
                        new AgentOrchestration("student_driving_graph", "STUDENT", 1, 0, 10L, 0L, 10L, "l2", "", false, ""),
                        new AgentTrajectoryRecorder("student_driving_graph", "STUDENT"),
                        null);
            });

            AgentGraphExecutionService executionService =
                    new AgentGraphExecutionService(prepService, graphRunService, persistenceService);
            AgentGraphAsyncExecutor graphAsyncExecutor = new AgentGraphAsyncExecutor(executionService, agentProps);
            try {
                AtomicReference<String> controllerSeenTraceId = new AtomicReference<>();
                AtomicReference<CompletableFuture<AsyncProbeResult>> asyncFutureRef = new AtomicReference<>();

                MockMvc mvc = MockMvcBuilders.standaloneSetup(new TraceDispatchController(
                                asyncProbeService, graphAsyncExecutor, controllerSeenTraceId, asyncFutureRef))
                        .addFilters(new TraceContextFilter())
                        .build();

                // Case A: explicit incoming X-Trace-Id
                mvc.perform(get("/pkg6/trace-dispatch")
                                .header(TraceMdcSupport.TRACE_ID_HEADER, "pkg6-trace-e2e-2027"))
                        .andExpect(status().isOk())
                        .andExpect(header().string(TraceMdcSupport.TRACE_ID_HEADER, "pkg6-trace-e2e-2027"));

                AsyncProbeResult asyncRes = asyncFutureRef.get().get(5, TimeUnit.SECONDS);
                assertThat(controllerSeenTraceId.get()).isEqualTo("pkg6-trace-e2e-2027");
                assertThat(asyncRes.traceId()).isEqualTo("pkg6-trace-e2e-2027");
                assertThat(asyncRes.threadName()).startsWith("ydt-async-");
                assertThat(workerDone.get().await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(agentWorkerTraceId.get()).isEqualTo("pkg6-trace-e2e-2027");
                assertThat(agentWorkerThreadName.get()).startsWith("agent-graph-async-");
                assertThat(TraceMdcSupport.currentTraceId()).isNull();

                // Case B: missing X-Trace-Id -> auto-generated 32-char ID propagated identically
                agentWorkerTraceId.set(null);
                workerDone.set(new CountDownLatch(1));
                MvcResult generatedRes = mvc.perform(get("/pkg6/trace-dispatch"))
                        .andExpect(status().isOk())
                        .andReturn();
                String generatedTraceId = generatedRes.getResponse().getHeader(TraceMdcSupport.TRACE_ID_HEADER);
                assertThat(generatedTraceId).isNotBlank().hasSize(32);

                AsyncProbeResult generatedAsyncRes = asyncFutureRef.get().get(5, TimeUnit.SECONDS);
                assertThat(generatedAsyncRes.traceId()).isEqualTo(generatedTraceId);
                assertThat(workerDone.get().await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(agentWorkerTraceId.get()).isEqualTo(generatedTraceId);
                assertThat(TraceMdcSupport.currentTraceId()).isNull();
            } finally {
                graphAsyncExecutor.shutdown();
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import(AsyncConfig.class)
    static class TracePropagationConfig {
        @Bean
        AsyncTraceProbeService asyncTraceProbeService() {
            return new AsyncTraceProbeService();
        }
    }

    static class AsyncTraceProbeService {
        @Async
        public CompletableFuture<AsyncProbeResult> probeMdcOnAsyncThread() {
            return CompletableFuture.completedFuture(new AsyncProbeResult(
                    MDC.get(TraceMdcSupport.TRACE_ID_KEY),
                    Thread.currentThread().getName()));
        }
    }

    record AsyncProbeResult(String traceId, String threadName) {
    }

    @RestController
    static class TraceDispatchController {
        private final AsyncTraceProbeService asyncProbeService;
        private final AgentGraphAsyncExecutor graphAsyncExecutor;
        private final AtomicReference<String> controllerSeenTraceId;
        private final AtomicReference<CompletableFuture<AsyncProbeResult>> asyncFutureRef;

        TraceDispatchController(
                AsyncTraceProbeService asyncProbeService,
                AgentGraphAsyncExecutor graphAsyncExecutor,
                AtomicReference<String> controllerSeenTraceId,
                AtomicReference<CompletableFuture<AsyncProbeResult>> asyncFutureRef) {
            this.asyncProbeService = asyncProbeService;
            this.graphAsyncExecutor = graphAsyncExecutor;
            this.controllerSeenTraceId = controllerSeenTraceId;
            this.asyncFutureRef = asyncFutureRef;
        }

        @GetMapping("/pkg6/trace-dispatch")
        String dispatch() {
            controllerSeenTraceId.set(TraceMdcSupport.currentTraceId());
            asyncFutureRef.set(asyncProbeService.probeMdcOnAsyncThread());
            SecurityUser student = new SecurityUser(501L, "student", "", "STUDENT", null, true);
            AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "科目一复习", 30, 1, 3);
            graphAsyncExecutor.submit(student, req);
            return "ok";
        }
    }

    // ------------------------------------------------------------------
    // 3. LifecycleAdminController @AuditLog 与 ADMIN-only 安全门禁
    // ------------------------------------------------------------------

    @Nested
    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = LifecycleSecurityConfig.class)
    class LifecycleAdminSecurityAndAuditAcceptanceTest {

        @Autowired
        private WebApplicationContext context;
        @Autowired
        private TableLifecycleArchiverService archiverService;

        @AfterEach
        void resetMocks() {
            reset(archiverService);
        }

        @Test
        void declaresExpectedAuditLogAnnotationOnRunNow() throws NoSuchMethodException {
            Method runNow = LifecycleAdminController.class.getMethod("runNow");
            AuditLog auditLog = runNow.getAnnotation(AuditLog.class);
            assertThat(auditLog).isNotNull();
            assertThat(auditLog.module()).isEqualTo("LIFECYCLE");
            assertThat(auditLog.action()).isEqualTo("TABLE_LIFECYCLE_RUN");
        }

        @Test
        void rejectsAnonymousAccessWithoutInvokingArchiver() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                    .build();

            MvcResult res = mvc.perform(post("/admin/lifecycle/run"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode json = MAPPER.readTree(res.getResponse().getContentAsString());
            assertThat(json.path("code").asInt(-1)).isEqualTo(401);
            verify(archiverService, never()).runLifecycleCleanup();
        }

        @Test
        @WithMockUser(roles = "STUDENT")
        void forbidsStudentRole() throws Exception {
            assertForbiddenForNonAdmin();
        }

        @Test
        @WithMockUser(roles = "COACH")
        void forbidsCoachRole() throws Exception {
            assertForbiddenForNonAdmin();
        }

        @Test
        @WithMockUser(roles = "SCHOOL")
        void forbidsSchoolRole() throws Exception {
            assertForbiddenForNonAdmin();
        }

        @Test
        @WithMockUser(roles = "ADMIN")
        void allowsAdminToTriggerLifecycleCleanup() throws Exception {
            when(archiverService.runLifecycleCleanup()).thenReturn(new TableLifecycleArchiverService.LifecycleRunReport(
                    false, null, 15L,
                    new TableLifecycleArchiverService.TableCount(2, 2),
                    new TableLifecycleArchiverService.TableCount(0, 1),
                    new TableLifecycleArchiverService.TableCount(0, 3),
                    new TableLifecycleArchiverService.TableCount(0, 4),
                    new TableLifecycleArchiverService.TableCount(5, 5)));

            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                    .build();

            MvcResult res = mvc.perform(post("/admin/lifecycle/run")
                            .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode json = MAPPER.readTree(res.getResponse().getContentAsString());
            assertThat(json.path("code").asInt(-1)).isEqualTo(0);
            assertThat(json.path("data").path("skipped").asBoolean(true)).isFalse();
            verify(archiverService, times(1)).runLifecycleCleanup();
        }

        private void assertForbiddenForNonAdmin() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                    .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                    .build();
            MvcResult res = mvc.perform(post("/admin/lifecycle/run"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode json = MAPPER.readTree(res.getResponse().getContentAsString());
            assertThat(json.path("code").asInt(-1)).isEqualTo(403);
            verify(archiverService, never()).runLifecycleCleanup();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableMethodSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, GlobalExceptionHandler.class})
    static class LifecycleSecurityConfig {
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
        TableLifecycleArchiverService tableLifecycleArchiverService() {
            return mock(TableLifecycleArchiverService.class);
        }

        @Bean
        TableLifecycleProperties tableLifecycleProperties() {
            return new TableLifecycleProperties();
        }

        @Bean
        LifecycleAdminController lifecycleAdminController(
                TableLifecycleArchiverService archiverService,
                TableLifecycleProperties properties) {
            return new LifecycleAdminController(archiverService, properties);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    // ------------------------------------------------------------------
    // 4. 冻结不变量守卫
    // ------------------------------------------------------------------

    @Test
    void frozenInvariantsCatalog13ToolsParallelGraphDisabledAndZeroHutoolInMainJava() throws Exception {
        HomeChatToolCatalog catalog = new HomeChatToolCatalog();
        assertThat(catalog.all()).hasSize(13);

        String appYml = new String(
                new ClassPathResource("application.yml").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        assertThat(appYml)
                .contains("parallel-graph-enabled: ${AI_AGENT_PARALLEL_GRAPH_ENABLED:false}")
                .contains("include: ${MANAGEMENT_ENDPOINTS_INCLUDE:health,info,prometheus}");

        String agentGraphsYml = new String(
                new ClassPathResource("agent-graphs.yml").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        assertThat(agentGraphsYml)
                .contains("student_driving_graph")
                .contains("coach_teaching_graph")
                .contains("school_operation_graph")
                .contains("admin_governance_graph");

        Path mainJavaRoot = Path.of("src/main/java");
        assertThat(Files.isDirectory(mainJavaRoot)).isTrue();
        try (Stream<Path> walk = Files.walk(mainJavaRoot)) {
            List<Path> hutoolHoldovers = walk
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            return Files.readString(p, StandardCharsets.UTF_8).contains("cn.hutool");
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    })
                    .toList();
            assertThat(hutoolHoldovers).isEmpty();
        }
    }
}
