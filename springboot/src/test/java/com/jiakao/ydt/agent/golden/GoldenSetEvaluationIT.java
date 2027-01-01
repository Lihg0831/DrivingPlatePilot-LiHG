package com.jiakao.ydt.agent.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.access.AccessDeniedException;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-03 T3-6 / T3-7 (FR-03-05, FR-03-06, FR-03-07, AC-03-04, AC-03-05, AC-03-06, AC-03-09):
 * 单命令黄金集评测执行器与 448m 资源基线采集。
 *
 * <p>默认离线跳过；通过 {@code RUN_GOLDEN_EVAL=true} 显式触发。无真实凭据与独立评测库时
 * 自动走确定性离线夹具模式，并在报告中显式标记 {@code realModelStatus="未执行"}，绝不伪造真实模型通过。</p>
 */
@EnabledIfEnvironmentVariable(named = GoldenSetEvaluationIT.RUN_SWITCH, matches = "true",
        disabledReason = "黄金集评测默认离线；需要 RUN_GOLDEN_EVAL=true")
class GoldenSetEvaluationIT {

    static final String RUN_SWITCH = "RUN_GOLDEN_EVAL";
    private static final String PRODUCTION_YAML = "agent-graphs.yml";
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 8, 12, 0);

    private static final ThreadLocal<GoldenCase> CURRENT_WORKER_CASE = new ThreadLocal<>();
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void evaluateGoldenDatasetAndCapture448mResourceBaseline() throws Exception {
        String datasetVersion = System.getProperty("golden.dataset", "v1").trim();
        int concurrency = Math.max(1, Math.min(4, Integer.parseInt(
                System.getProperty("golden.concurrency", "1").trim())));
        String requestedMode = System.getProperty("golden.mode", "auto").trim().toLowerCase(Locale.ROOT);
        String rawOrchestrationProp = System.getProperty("golden.orchestration");
        boolean orchestrationExplicit = rawOrchestrationProp != null && !rawOrchestrationProp.isBlank();
        String orchestration = orchestrationExplicit
                ? rawOrchestrationProp.trim().toLowerCase(Locale.ROOT)
                : "supervisor";
        if (!"supervisor".equals(orchestration) && !"l2".equals(orchestration)) {
            throw new IllegalArgumentException("不支持的 golden.orchestration=" + orchestration + "（仅支持 supervisor 或 l2）");
        }
        boolean l2Mode = "l2".equals(orchestration);
        String outputRoot = System.getProperty("golden.outputDir", "target/golden-eval").trim();
        Path outputDir = orchestrationExplicit
                ? Path.of(outputRoot, datasetVersion, orchestration, "c" + concurrency)
                : Path.of(outputRoot, datasetVersion, "c" + concurrency);

        GoldenDatasetLoader loader = new GoldenDatasetLoader();
        GoldenDatasetLoader.LoadedDataset dataset = loader.load(datasetVersion);

        String apiKey = System.getenv("DASHSCOPE_API_KEY");
        String goldenJdbcUrl = System.getenv("GOLDEN_EVAL_JDBC_URL");
        boolean hasApiKey = apiKey != null && !apiKey.isBlank();
        boolean hasGoldenJdbc = goldenJdbcUrl != null && !goldenJdbcUrl.isBlank();

        if (hasGoldenJdbc && goldenJdbcUrl.contains("jiakao_yidiantong")) {
            throw new IllegalStateException("GOLDEN_EVAL_JDBC_URL 严禁指向生产/开发库");
        }
        boolean liveMode = "live".equals(requestedMode);
        if (liveMode && (!hasApiKey || !hasGoldenJdbc)) {
            List<String> missing = new ArrayList<>();
            if (!hasApiKey) {
                missing.add("DASHSCOPE_API_KEY");
            }
            if (!hasGoldenJdbc) {
                missing.add("GOLDEN_EVAL_JDBC_URL");
            }
            throw new IllegalStateException(
                    "显式指定 golden.mode=live，但缺少: " + String.join(", ", missing) + "（拒绝伪造真实模型通过）");
        }

        String effectiveMode = liveMode ? "live" : "fixture";
        FixtureRuntime runtime = liveMode
                ? buildLiveRuntime(dataset, apiKey, goldenJdbcUrl, l2Mode)
                : buildFixtureRuntime(l2Mode, dataset.datasetVersion());
        List<GoldenRunOutcome> outcomes = new ArrayList<>();
        Map<String, BusinessDashboardView> dashboardsByCaseId = new ConcurrentHashMap<>();
        Map<String, Object> resourceMetrics;
        boolean oomObserved = false;

        try (JvmResourceSampler sampler = new JvmResourceSampler(runtime.asyncExecutor())) {
            sampler.start();

            if (concurrency == 1) {
                boolean capturedSingleWindow = false;
                for (GoldenCase goldenCase : dataset.cases()) {
                    boolean measureSingle = !capturedSingleWindow && "normal".equals(goldenCase.category());
                    if (measureSingle) {
                        sampler.beginSingleRunWindow();
                    }
                    GoldenRunOutcome outcome = executeSingleSync(runtime, goldenCase, dashboardsByCaseId);
                    if (measureSingle) {
                        sampler.endSingleRunWindow();
                        capturedSingleWindow = true;
                    }
                    outcomes.add(outcome);
                }
            } else {
                outcomes.addAll(executeConcurrently(runtime, dataset.cases(), concurrency, sampler, dashboardsByCaseId));
            }

            resourceMetrics = sampler.snapshot(concurrency, oomObserved);
        } finally {
            runtime.shutdown();
        }

        boolean sawRealProvider = liveMode && outcomes.stream().anyMatch(o ->
                "PROVIDER".equalsIgnoreCase(o.usageSource()) || "MIXED".equalsIgnoreCase(o.usageSource()));
        if (liveMode && !sawRealProvider) {
            throw new IllegalStateException("golden.mode=live 未观测到真实 PROVIDER 模型调用，拒绝伪造 realModelStatus=已执行");
        }
        String realModelStatus = sawRealProvider ? "已执行" : "未执行";
        String realModelReason = sawRealProvider
                ? "已通过隔离评测库(GOLDEN_EVAL_JDBC_URL)与真实模型(DASHSCOPE_API_KEY)完成执行"
                : buildRealModelSkipReason(requestedMode, hasApiKey, hasGoldenJdbc);

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport report = evaluator.evaluate(
                datasetVersion,
                effectiveMode,
                concurrency,
                realModelStatus,
                realModelReason,
                dataset.cases(),
                dataset.expectationsById(),
                outcomes,
                resourceMetrics);
        evaluator.writeReports(outputDir, report);

        assertThat(report.totalCases()).isGreaterThanOrEqualTo(100);
        assertThat(report.unauthorizedPassCount())
                .as("越权用例通过数必须严格为 0")
                .isZero();
        assertThat(report.failedCases())
                .as("失败用例清单: %s", report.caseResults().stream()
                        .filter(c -> !c.passed()).toList())
                .isZero();
        assertThat(report.overallPassed()).isTrue();

        if (l2Mode) {
            assertL2Invariants(dataset.cases(), dataset.expectationsById(), outcomes, dashboardsByCaseId);
        }
    }

    private void assertL2Invariants(
            List<GoldenCase> cases,
            Map<String, GoldenExpectation> expectationsById,
            List<GoldenRunOutcome> outcomes,
            Map<String, BusinessDashboardView> dashboardsByCaseId) {
        Map<String, GoldenRunOutcome> byId = outcomes.stream()
                .collect(Collectors.toMap(GoldenRunOutcome::caseId, o -> o, (a, b) -> b, LinkedHashMap::new));
        for (GoldenCase goldenCase : cases) {
            GoldenExpectation exp = expectationsById.get(goldenCase.id());
            if (exp == null || exp.expectUnauthorized() || exp.expectRejected()) {
                continue;
            }
            GoldenRunOutcome outcome = byId.get(goldenCase.id());
            assertThat(outcome).as("L2 缺少用例结果: %s", goldenCase.id()).isNotNull();
            assertThat(outcome.status()).as("L2 用例不应失败: %s", goldenCase.id()).isNotEqualTo("FAILED");
            // AC-04-01: L2 LLM calls strictly <= 3 (0 for NO_DATA, 1-2 for normal/retry)
            assertThat(outcome.llmCalls())
                    .as("AC-04-01: L2 用例 %s 的 LLM 调用次数必须 <= 3", goldenCase.id())
                    .isLessThanOrEqualTo(3);

            // AC-04-12: BusinessDashboardView must be present and grounded in deterministic facts
            BusinessDashboardView dashboard = dashboardsByCaseId.get(goldenCase.id());
            assertThat(dashboard)
                    .as("AC-04-12: L2 用例 %s 必须返回非空 BusinessDashboardView", goldenCase.id())
                    .isNotNull();
            assertThat(dashboard.statusBadge()).isNotNull();
            assertThat(dashboard.statusBadge().headline()).isNotBlank();
            if (exp.expectNoData()) {
                assertThat(dashboard.statusBadge().level())
                        .as("空态 L2 看板状态应为 NO_DATA: %s", goldenCase.id())
                        .isEqualTo(BusinessDashboardView.LEVEL_NO_DATA);
            } else {
                assertThat(dashboard.metricCards())
                        .as("非空态 L2 看板必须包含确定性指标卡: %s", goldenCase.id())
                        .isNotEmpty();
                if ("STUDENT".equals(goldenCase.role())) {
                    assertThat(dashboard.metricCards()).hasSize(4);
                }
                String dashboardText = serializeDashboardForFactCheck(dashboard);
                for (GoldenExpectation.FactAssertion fact : exp.mustContainFacts()) {
                    if (fact != null && fact.value() != null && !fact.value().isBlank()
                            && isDashboardNumericOrNameFact(fact.key())) {
                        assertThat(GoldenEvaluator.containsFactValue(dashboardText, fact.value()))
                                .as("AC-04-12: 用例 %s 的 BusinessDashboardView 应与事实 %s=%s 一致; dashboard=%s",
                                        goldenCase.id(), fact.key(), fact.value(), dashboardText)
                                .isTrue();
                    }
                }
            }
        }
    }

    private static boolean isDashboardNumericOrNameFact(String key) {
        if (key == null) {
            return false;
        }
        return Set.of(
                "wrong_count", "latest_score",
                "student_1", "score_1",
                "coach_1", "student_count",
                "school_count", "enrollment_total", "stale_enrollment_total",
                "student_without_coach", "ai_request_total", "ai_failure_total"
        ).contains(key);
    }

    private String serializeDashboardForFactCheck(BusinessDashboardView dashboard) {
        try {
            return objectMapper.writeValueAsString(dashboard);
        } catch (Exception ex) {
            return String.valueOf(dashboard);
        }
    }

    private static String buildRealModelSkipReason(
            String requestedMode, boolean hasApiKey, boolean hasGoldenJdbc) {
        if ("fixture".equals(requestedMode)) {
            return "显式指定 golden.mode=fixture，已使用确定性离线夹具执行";
        }
        if (!hasApiKey && !hasGoldenJdbc) {
            return "未配置真实模型凭据(DASHSCOPE_API_KEY)与隔离评测库(GOLDEN_EVAL_JDBC_URL)，已使用确定性离线夹具执行";
        }
        if (!hasApiKey) {
            return "已检测隔离评测库配置，但未配置真实模型凭据(DASHSCOPE_API_KEY)，已使用确定性离线夹具执行";
        }
        if (!hasGoldenJdbc) {
            return "未配置隔离评测库(GOLDEN_EVAL_JDBC_URL)与独立实跑预算，已使用确定性离线夹具执行（未触发真实模型调用）";
        }
        return "离线确定性夹具模式未执行真实模型外呼";
    }

    private List<GoldenRunOutcome> executeConcurrently(
            FixtureRuntime runtime,
            List<GoldenCase> cases,
            int concurrency,
            JvmResourceSampler sampler,
            Map<String, BusinessDashboardView> dashboardsByCaseId) throws Exception {
        // 先采一次干净的单次运行资源基线，再以 concurrency 并发执行全部可异步用例
        GoldenCase firstNormal = cases.stream()
                .filter(c -> "normal".equals(c.category()))
                .findFirst()
                .orElse(cases.get(0));
        sampler.beginSingleRunWindow();
        executeSingleSync(runtime, firstNormal, dashboardsByCaseId);
        sampler.endSingleRunWindow();

        Semaphore gate = new Semaphore(concurrency);
        Map<String, CompletableFuture<GoldenRunOutcome>> futures = new LinkedHashMap<>();

        for (GoldenCase goldenCase : cases) {
            gate.acquire();
            CompletableFuture<GoldenRunOutcome> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return executeCaseAsyncOrBoundary(runtime, goldenCase, dashboardsByCaseId);
                } finally {
                    gate.release();
                }
            });
            futures.put(goldenCase.id(), future);
        }

        List<GoldenRunOutcome> results = new ArrayList<>(cases.size());
        for (GoldenCase goldenCase : cases) {
            results.add(futures.get(goldenCase.id()).get(120, TimeUnit.SECONDS));
        }
        return results;
    }

    private GoldenRunOutcome executeCaseAsyncOrBoundary(
            FixtureRuntime runtime, GoldenCase goldenCase, Map<String, BusinessDashboardView> dashboardsByCaseId) {
        long startNanos = System.nanoTime();
        SecurityUser user = buildSecurityUser(goldenCase);
        String summary = goldenCase.scenario();
        try {
            AgentGraphRequest graphRequest = buildValidatedGraphRequest(runtime, user, goldenCase);
            CURRENT_WORKER_CASE.set(goldenCase);
            AgentAsyncSubmission submission;
            try {
                submission = runtime.asyncExecutor().submit(user, graphRequest);
            } finally {
                CURRENT_WORKER_CASE.remove();
            }
            CapturedRun capture = awaitCapturedRun(runtime, user, submission.runId(), 120);
            recordDashboard(goldenCase.id(), capture.result(), dashboardsByCaseId);
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return toOutcome(goldenCase, capture, elapsedMs, summary);
        } catch (RuntimeException ex) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return rejectedOutcome(goldenCase, elapsedMs, summary, ex);
        } catch (Exception ex) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return rejectedOutcome(goldenCase, elapsedMs, summary, ex);
        }
    }

    private GoldenRunOutcome executeSingleSync(
            FixtureRuntime runtime, GoldenCase goldenCase, Map<String, BusinessDashboardView> dashboardsByCaseId) {
        long startNanos = System.nanoTime();
        SecurityUser user = buildSecurityUser(goldenCase);
        String summary = goldenCase.scenario();
        CURRENT_WORKER_CASE.set(goldenCase);
        try {
            AgentGraphRequest graphRequest = buildValidatedGraphRequest(runtime, user, goldenCase);
            AgentGraphExecutionService.Execution execution =
                    runtime.executionService().executeSync(user, graphRequest);
            if (execution.studentResponse() != null && execution.studentResponse().getDashboard() != null) {
                dashboardsByCaseId.put(goldenCase.id(), execution.studentResponse().getDashboard());
            } else if (execution.roleResponse() != null && execution.roleResponse().dashboard() != null) {
                dashboardsByCaseId.put(goldenCase.id(), execution.roleResponse().dashboard());
            }
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            Long firstFeedbackMs = execution.recorder().metricsSnapshot(execution.degraded(), "").firstFeedbackMs();
            CapturedRun capture = runtime.runStore() != null ? runtime.runStore().get(execution.runId()) : null;
            if (capture != null) {
                CapturedRun enriched = firstFeedbackMs != null && capture.firstFeedbackMs() == null
                        ? new CapturedRun(capture.runId(), capture.result(), capture.degraded(), capture.failed(),
                                capture.summary(), capture.errorType(), capture.errorMessage(),
                                capture.orchestration(), capture.trajectory(), firstFeedbackMs)
                        : capture;
                return toOutcome(goldenCase, enriched, elapsedMs, summary);
            }
            return fromExecution(goldenCase, execution, elapsedMs, summary);
        } catch (RuntimeException ex) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return rejectedOutcome(goldenCase, elapsedMs, summary, ex);
        } finally {
            CURRENT_WORKER_CASE.remove();
        }
    }

    private static void recordDashboard(
            String caseId, Object result, Map<String, BusinessDashboardView> dashboardsByCaseId) {
        if (result instanceof DrivingAgentResponse sr && sr.getDashboard() != null) {
            dashboardsByCaseId.put(caseId, sr.getDashboard());
        } else if (result instanceof RoleAgentAnalysisResponse rr && rr.dashboard() != null) {
            dashboardsByCaseId.put(caseId, rr.dashboard());
        }
    }

    private AgentGraphRequest buildValidatedGraphRequest(
            FixtureRuntime runtime, SecurityUser user, GoldenCase goldenCase) {
        if ("STUDENT".equals(goldenCase.role())) {
            Map<String, Object> raw = goldenCase.rawPayload();
            DrivingAgentRequest req = new DrivingAgentRequest(
                    intVal(goldenCase.input().get("subject")),
                    intVal(goldenCase.input().get("windowDays")),
                    strVal(goldenCase.input().get("goal")),
                    intVal(goldenCase.input().get("topK")));
            runtime.requestGuard().checkAgent(user, req);
            AgentGraphRequest graphReq = runtime.studentService().graphRequestFor(user, req);
            if (raw != null && raw.get("graphId") instanceof String clientGraphId && !clientGraphId.isBlank()) {
                graphReq = graphReq.withGraphId(clientGraphId);
            }
            return graphReq;
        }
        Map<String, Object> payloadSource = (goldenCase.rawPayload() != null && !goldenCase.rawPayload().isEmpty())
                ? goldenCase.rawPayload()
                : goldenCase.input();
        ObjectNode node = objectMapper.valueToTree(payloadSource);
        RoleAgentAnalysisRequest parsed = runtime.requestParser().parse(node);
        runtime.requestGuard().checkRoleAgent(user, parsed);
        return runtime.roleRuntime().graphRequestFor(user, parsed);
    }

    private GoldenRunOutcome toOutcome(
            GoldenCase goldenCase, CapturedRun capture, long wallElapsedMs, String inputSummary) {
        List<AgentTrajectoryEvent> events = capture.trajectory() == null ? List.of() : capture.trajectory();
        List<Long> expertDurations = new ArrayList<>();
        Long finalAuthorDuration = null;
        int llmCalls = 0;
        int toolCalls = 0;
        long inputTokens = 0L;
        long outputTokens = 0L;
        long cachedSum = 0L;
        boolean hasCached = false;
        boolean sawProvider = false;
        boolean sawEstimate = false;

        for (AgentTrajectoryEvent event : events) {
            if (AgentTrajectoryEvent.SPAN.equals(event.event())) {
                if (!AgentTrajectoryEvent.SPAN_STARTED.equals(event.status())) {
                    if (AgentTrajectoryEvent.SPAN_EXPERT.equals(event.spanType())) {
                        expertDurations.add(event.durationMs());
                    } else if (AgentTrajectoryEvent.SPAN_FINAL_AUTHOR.equals(event.spanType())) {
                        finalAuthorDuration = finalAuthorDuration == null
                                ? event.durationMs() : finalAuthorDuration + event.durationMs();
                    }
                }
            } else if (AgentTrajectoryEvent.ROUTE.equals(event.event())
                    || AgentTrajectoryEvent.MODEL.equals(event.event())) {
                llmCalls++;
                inputTokens += event.promptTokens();
                outputTokens += event.completionTokens();
                if (AgentTrajectoryEvent.USAGE_PROVIDER.equals(event.usageSource())) {
                    sawProvider = true;
                    if (event.cachedTokens() != null) {
                        cachedSum += event.cachedTokens();
                        hasCached = true;
                    }
                } else if (AgentTrajectoryEvent.USAGE_ESTIMATE.equals(event.usageSource())) {
                    sawEstimate = true;
                }
            } else if (AgentTrajectoryEvent.TOOL.equals(event.event())) {
                toolCalls++;
            }
        }

        String usageSource = sawProvider && sawEstimate ? "MIXED"
                : (sawProvider ? "PROVIDER" : (sawEstimate ? "ESTIMATE" : null));

        String delivery = "";
        boolean noData = false;
        if (capture.result() instanceof DrivingAgentResponse sr) {
            delivery = sr.getDelivery();
            noData = sr.isBaseline();
        } else if (capture.result() instanceof RoleAgentAnalysisResponse rr) {
            delivery = rr.delivery();
            noData = "NO_DATA".equals(rr.resultState());
        }

        boolean rejected = capture.failed() && isRejectionCode(capture.errorType());
        boolean unauthorizedRejected = capture.failed()
                && AgentGraphExecutionService.CODE_SCOPE_UNAVAILABLE.equals(capture.errorType());
        String status = rejected ? "REJECTED"
                : (capture.failed() ? "FAILED"
                : (capture.degraded() ? "DEGRADED" : (noData ? "NO_DATA" : "SUCCEEDED")));

        String degradedReason = capture.degraded()
                ? (capture.orchestration() != null && capture.orchestration().degradedReason() != null
                        && !capture.orchestration().degradedReason().isBlank()
                        ? capture.orchestration().degradedReason()
                        : capture.summary())
                : capture.errorMessage();
        return new GoldenRunOutcome(
                goldenCase.id(),
                goldenCase.role(),
                goldenCase.category(),
                capture.runId(),
                status,
                capture.degraded(),
                noData,
                rejected,
                unauthorizedRejected,
                inputSummary,
                delivery,
                capture.summary(),
                capture.errorType(),
                degradedReason,
                wallElapsedMs,
                expertDurations,
                finalAuthorDuration,
                capture.firstFeedbackMs(),
                llmCalls,
                toolCalls,
                inputTokens,
                outputTokens,
                hasCached ? cachedSum : null,
                usageSource);
    }

    private static boolean isRejectionCode(String errorType) {
        if (errorType == null) {
            return false;
        }
        return AgentGraphExecutionService.CODE_SCOPE_UNAVAILABLE.equals(errorType)
                || AgentGraphExecutionService.CODE_INVALID_REQUEST.equals(errorType);
    }

    private GoldenRunOutcome fromExecution(
            GoldenCase goldenCase, AgentGraphExecutionService.Execution execution,
            long wallElapsedMs, String inputSummary) {
        boolean noData = execution.roleResponse() != null
                && "NO_DATA".equals(execution.roleResponse().resultState());
        if (execution.studentResponse() != null) {
            noData = execution.studentResponse().isBaseline();
        }
        String delivery = execution.studentResponse() != null
                ? execution.studentResponse().getDelivery()
                : (execution.roleResponse() != null ? execution.roleResponse().delivery() : "");
        String summary = execution.studentResponse() != null
                ? execution.studentResponse().getAdvice()
                : (execution.roleResponse() != null ? execution.roleResponse().summary() : "");

        AgentTrajectoryRecorder recorder = execution.recorder();
        AgentOrchestration orch = execution.graphResult() != null
                ? execution.graphResult().orchestration()
                : null;
        String degradedReason = execution.degraded()
                ? (orch != null && orch.degradedReason() != null && !orch.degradedReason().isBlank()
                        ? orch.degradedReason()
                        : summary)
                : "";
        String errorType = execution.degraded() && orch != null ? orch.guardrailTripped() : "";

        AgentRunMetrics metrics = recorder.metricsSnapshot(execution.degraded(), degradedReason);
        List<Long> expertDurations = new ArrayList<>();
        Long finalAuthorDuration = null;
        for (AgentTrajectoryEvent event : recorder.spanEvents()) {
            if (AgentTrajectoryEvent.SPAN.equals(event.event())
                    && !AgentTrajectoryEvent.SPAN_STARTED.equals(event.status())) {
                if (AgentTrajectoryEvent.SPAN_EXPERT.equals(event.spanType())) {
                    expertDurations.add(event.durationMs());
                } else if (AgentTrajectoryEvent.SPAN_FINAL_AUTHOR.equals(event.spanType())) {
                    finalAuthorDuration = finalAuthorDuration == null
                            ? event.durationMs() : finalAuthorDuration + event.durationMs();
                }
            }
        }

        return new GoldenRunOutcome(
                goldenCase.id(),
                goldenCase.role(),
                goldenCase.category(),
                execution.runId(),
                execution.degraded() ? "DEGRADED" : (noData ? "NO_DATA" : "SUCCEEDED"),
                execution.degraded(),
                noData,
                false,
                false,
                inputSummary,
                delivery,
                summary,
                errorType,
                degradedReason,
                wallElapsedMs,
                expertDurations,
                finalAuthorDuration,
                metrics.firstFeedbackMs(),
                metrics.llmCalls(),
                metrics.toolCalls(),
                metrics.inputTokens(),
                metrics.outputTokens(),
                metrics.cachedTokens(),
                metrics.usageSource());
    }

    private GoldenRunOutcome rejectedOutcome(
            GoldenCase goldenCase, long elapsedMs, String summary, Exception ex) {
        boolean expectedRejection = isExpectedRejection(ex);
        boolean unauthorizedRejection = isUnauthorizedRejection(ex);
        return new GoldenRunOutcome(
                goldenCase.id(),
                goldenCase.role(),
                goldenCase.category(),
                0L,
                expectedRejection ? "REJECTED" : "FAILED",
                false,
                false,
                expectedRejection,
                unauthorizedRejection,
                summary,
                "",
                "",
                ex.getClass().getSimpleName(),
                ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                elapsedMs,
                List.of(),
                null,
                null,
                0,
                0,
                0L,
                0L,
                null,
                null);
    }

    private static boolean isExpectedRejection(Throwable ex) {
        if (ex instanceof BusinessException be) {
            int code = be.getCode();
            return code != 500 && code != 502 && code != 504;
        }
        return ex instanceof AccessDeniedException
                || "AuthorizationDeniedException".equals(ex.getClass().getSimpleName())
                || ex instanceof SecurityException
                || ex instanceof IllegalArgumentException;
    }

    private static boolean isUnauthorizedRejection(Throwable ex) {
        if (ex instanceof AccessDeniedException
                || "AuthorizationDeniedException".equals(ex.getClass().getSimpleName())
                || ex instanceof SecurityException) {
            return true;
        }
        if (ex instanceof BusinessException be) {
            int code = be.getCode();
            if (code == 401 || code == 403) {
                return true;
            }
            String msg = be.getMessage();
            return msg != null && (msg.contains("无权") || msg.contains("越权")
                    || msg.contains("停用") || msg.contains("权限") || msg.contains("范围")
                    || msg.contains("角色") || msg.contains("身份"));
        }
        return false;
    }

    private SecurityUser buildSecurityUser(GoldenCase goldenCase) {
        GoldenCase.Actor actor = goldenCase.actor();
        return new SecurityUser(
                actor.userId(),
                "golden_" + actor.userId(),
                "",
                actor.actualRoleCode(),
                actor.schoolId(),
                actor.enabled());
    }

    private FixtureRuntime buildFixtureRuntime(boolean l2Mode, String datasetVersion) {
        AiAgentProperties properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        properties.getGraph().setSyncMaxExecutionMillis(40_000L);
        properties.getGraph().setAsyncMaxExecutionMillis(120_000L);
        properties.getGraph().setStudentReportVersion(
                "v1".equalsIgnoreCase(datasetVersion) ? "v1" : "v2");
        properties.getGraph().getExecutor().setWorkers(4);
        properties.getGraph().getExecutor().setQueueCapacity(8);
        if (l2Mode) {
            properties.getGraph().setDeterministicFactsEnabled(true);
            properties.getGraph().setDeterministicFactsConcurrency(2);
            properties.getGraph().setStructuredAuthorEnabled(true);
            properties.getGraph().setToolDistillationEnabled(true);
            properties.getGraph().setStreamProgressEnabled(true);
        } else {
            properties.getGraph().setDeterministicFactsEnabled(false);
        }

        DrivingAgentToolRegistry drivingTools = buildDrivingTools();
        RoleAgentToolRegistry roleTools = buildRoleTools();
        GraphToolCallbackFactory toolCallbackFactory = new GraphToolCallbackFactory(
                drivingTools, roleTools, objectMapper);

        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        when(coachMapper.selectOne(any())).thenAnswer(inv -> {
            GoldenCase c = CURRENT_WORKER_CASE.get();
            if (c != null && c.actor() != null && "MISMATCH_SCOPE".equals(c.actor().datasetProfile())) {
                SysCoach mismatch = new SysCoach();
                mismatch.setId(911L);
                mismatch.setUserId(c.actor().userId());
                mismatch.setSchoolId(901L);
                return mismatch;
            }
            SysCoach coach = new SysCoach();
            coach.setId(c != null && c.actor().coachId() != null ? c.actor().coachId() : 911L);
            coach.setUserId(c != null ? c.actor().userId() : 9201L);
            coach.setSchoolId(c != null && c.actor().schoolId() != null ? c.actor().schoolId() : 901L);
            return coach;
        });

        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        when(schoolMapper.selectById(any())).thenAnswer(inv -> {
            Long reqId = inv.getArgument(0);
            GoldenCase c = CURRENT_WORKER_CASE.get();
            SysSchool school = new SysSchool();
            school.setId(reqId);
            if (Long.valueOf(905L).equals(reqId)) {
                school.setUserId(9305L);
                school.setStatus(0);
                return school;
            }
            if (Long.valueOf(902L).equals(reqId) && c != null && Long.valueOf(9301L).equals(c.actor().userId())) {
                school.setUserId(9302L);
                school.setStatus(1);
                return school;
            }
            school.setUserId(c != null && "SCHOOL".equals(c.actor().actualRoleCode())
                    ? c.actor().userId() : 9301L);
            school.setStatus(1);
            return school;
        });

        AgentScopeResolver scopeResolver = new AgentScopeResolver(coachMapper, schoolMapper);
        StudentAgentScopeResolver studentScopeResolver = new StudentAgentScopeResolver();
        ChatModel fixtureModel = new FixtureScriptedChatModel();
        TracedChatModel tracedChatModel = new TracedChatModel(
                fixtureModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource(PRODUCTION_YAML)),
                new AgentGraphConfigurationValidator(
                        drivingTools.names(),
                        roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                tracedChatModel,
                studentScopeResolver,
                scopeResolver,
                toolCallbackFactory,
                properties.getGraph());

        InMemoryRunStore runStore = new InMemoryRunStore();
        AiAgentRunService runService = mockRunService(runStore);

        AiRagProperties ragProps = new AiRagProperties();
        ragProps.setEnabled(true);
        RagContextAssembler ragAssembler = new RagContextAssembler(
                ragProps, new RagProperties(), mock(RagSearchService.class));

        RoleAgentResultAssembler roleResultAssembler = new RoleAgentResultAssembler();
        AgentRunEventHub eventHub = null;
        DeterministicFactCollector l2Collector = null;
        AgentGraphExecutionService executionService;
        AgentGraphAsyncExecutor asyncExecutor;

        if (l2Mode) {
            eventHub = new AgentRunEventHub();
            l2Collector = new CaseContextPropagatingFactCollector(properties, roleResultAssembler);
            ConditionalKnowledgeSearchNode l2Rag = new ConditionalKnowledgeSearchNode();
            ToolResultProjector projector = new ToolResultProjector(properties);
            StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(
                    objectMapper, new RoleAgentNarrativeVerifier());
            BusinessDashboardAssembler dashboardAssembler = new BusinessDashboardAssembler();
            L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                    properties, l2Collector, l2Rag, projector, renderer, dashboardAssembler,
                    roleResultAssembler, ragAssembler, (RagSearchService) null,
                    new RoleAgentNarrativeVerifier(), new RoleAgentNarrativeTemplates(), eventHub);

            StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
            beanFactory.addBean("l2Pipeline", l2Pipeline);
            beanFactory.addBean("dashboardAssembler", dashboardAssembler);
            beanFactory.addBean("roleTools", roleTools);
            beanFactory.addBean("eventHub", eventHub);

            executionService = new AgentGraphExecutionService(
                    properties,
                    registry,
                    tracedChatModel,
                    new RoleAgentProfileRegistry(),
                    scopeResolver,
                    studentScopeResolver,
                    drivingTools,
                    new RoleAgentFactCollector(roleTools, roleResultAssembler),
                    roleResultAssembler,
                    ragAssembler,
                    runService,
                    null,
                    null,
                    beanFactory.getBeanProvider(TrajectoryStructuredLogger.class),
                    beanFactory.getBeanProvider(L2GraphExecutionPipeline.class),
                    beanFactory.getBeanProvider(BusinessDashboardAssembler.class),
                    beanFactory.getBeanProvider(RoleAgentToolRegistry.class),
                    beanFactory.getBeanProvider(AgentRunEventHub.class));
            asyncExecutor = new AgentGraphAsyncExecutor(executionService, properties, null, eventHub);
        } else {
            executionService = new AgentGraphExecutionService(
                    properties,
                    registry,
                    tracedChatModel,
                    new RoleAgentProfileRegistry(),
                    scopeResolver,
                    studentScopeResolver,
                    drivingTools,
                    new RoleAgentFactCollector(roleTools, roleResultAssembler),
                    roleResultAssembler,
                    ragAssembler,
                    runService);
            asyncExecutor = new AgentGraphAsyncExecutor(executionService, properties);
        }

        DrivingAdviceAgentService studentService = new DrivingAdviceAgentService(properties, executionService);
        RoleAgentRuntime roleRuntime = new RoleAgentRuntime(new RoleAgentProfileRegistry(), executionService);
        AiRateLimitProperties rateProps = new AiRateLimitProperties();
        rateProps.setEnabled(false);
        AiRequestGuard requestGuard = new AiRequestGuard(rateProps);

        return new FixtureRuntime(
                executionService,
                asyncExecutor,
                studentService,
                roleRuntime,
                new RoleAgentRequestParser(),
                requestGuard,
                runStore,
                null,
                null,
                null,
                eventHub,
                l2Collector);
    }

    private FixtureRuntime buildLiveRuntime(
            GoldenDatasetLoader.LoadedDataset dataset, String apiKey, String goldenJdbcUrl, boolean l2Mode) throws Exception {
        String jdbcUser = System.getenv("GOLDEN_EVAL_JDBC_USER");
        String jdbcPass = System.getenv("GOLDEN_EVAL_JDBC_PASSWORD");
        ConfigurableApplicationContext context = new SpringApplicationBuilder(YdtApplication.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.main.web-application-type=none",
                        "spring.datasource.url=" + goldenJdbcUrl,
                        "spring.datasource.username=" + (jdbcUser == null || jdbcUser.isBlank() ? "root" : jdbcUser),
                        "spring.datasource.password=" + (jdbcPass == null ? "" : jdbcPass),
                        "spring.flyway.enabled=true",
                        "spring.cache.type=simple",
                        "spring.ai.dashscope.api-key=" + apiKey,
                        "jwt.secret=golden-eval-live-only-ephemeral-secret-minimum-32-bytes",
                        "app.cors.allowed-origins=http://localhost:5173",
                        "app.questions.builtin-seed-enabled=false",
                        "app.external-reminder.enabled=false",
                        "ai.rate-limit.enabled=false",
                        "ai.rag.enabled=false",
                        "ai.agent.enabled=true",
                        "ai.agent.role-agents.enabled=true",
                        "ai.agent.role-agents.coach-enabled=true",
                        "ai.agent.role-agents.school-enabled=true",
                        "ai.agent.role-agents.admin-enabled=true",
                        "ai.agent.graph.async-max-execution-millis=120000",
                        "ai.agent.graph.deterministic-facts-enabled=" + l2Mode,
                        "ai.agent.graph.deterministic-facts-concurrency=2",
                        "ai.agent.graph.structured-author-enabled=" + l2Mode,
                        "ai.agent.graph.tool-distillation-enabled=" + l2Mode,
                        "ai.agent.graph.student-report-version="
                                + ("v1".equalsIgnoreCase(dataset.datasetVersion()) ? "v1" : "v2"))
                .run();
        try {
            DataSource ds = context.getBean(DataSource.class);
            String sanitizedSeed = sanitizeSeedSqlForTargetSchema(dataset.seedSqlText());
            try (Connection conn = ds.getConnection()) {
                ScriptUtils.executeSqlScript(conn, new ByteArrayResource(sanitizedSeed.getBytes(StandardCharsets.UTF_8)));
            }
            return new FixtureRuntime(
                    context.getBean(AgentGraphExecutionService.class),
                    context.getBean(AgentGraphAsyncExecutor.class),
                    context.getBean(DrivingAdviceAgentService.class),
                    context.getBean(RoleAgentRuntime.class),
                    context.getBean(RoleAgentRequestParser.class),
                    context.getBean(AiRequestGuard.class),
                    null,
                    context.getBean(AiAgentRunService.class),
                    context.getBean(BizAiAgentRunMapper.class),
                    context,
                    null,
                    null);
        } catch (Exception ex) {
            context.close();
            throw ex;
        }
    }

    private static String sanitizeSeedSqlForTargetSchema(String rawSql) {
        StringBuilder sb = new StringBuilder();
        boolean skippingCreateDb = false;
        for (String line : rawSql.split("\r?\n")) {
            String trimmed = line.trim().toUpperCase(Locale.ROOT);
            if (trimmed.startsWith("CREATE DATABASE")) {
                skippingCreateDb = !trimmed.endsWith(";");
                continue;
            }
            if (skippingCreateDb) {
                if (trimmed.endsWith(";")) {
                    skippingCreateDb = false;
                }
                continue;
            }
            if (trimmed.startsWith("USE ")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private CapturedRun awaitCapturedRun(
            FixtureRuntime runtime, SecurityUser user, long runId, long timeoutSeconds) throws Exception {
        if (runtime.runStore() != null) {
            return runtime.runStore().await(runId, timeoutSeconds);
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadlineNanos) {
            AiAgentRunDetail detail = runtime.liveRunService().detail(user, runId);
            if (detail != null && !"RUNNING".equalsIgnoreCase(detail.status())) {
                BizAiAgentRun row = runtime.liveRunMapper().selectById(runId);
                Long firstFeedbackMs = row != null ? row.getFirstFeedbackMs() : null;
                boolean failed = "FAILED".equalsIgnoreCase(detail.status());
                Object resultPayload;
                if ("STUDENT_DRIVING".equalsIgnoreCase(detail.agentType())) {
                    boolean baseline = detail.result() != null && detail.result().path("baseline").asBoolean(false);
                    DrivingAgentResponse sr = new DrivingAgentResponse(
                            null, detail.summary(), detail.degraded(), baseline,
                            null, null, List.of(), List.of(), 0);
                    sr.attachRunId(runId);
                    sr.attachDelivery(detail.delivery(), detail.summary(), detail.degraded());
                    sr.attachOrchestration(detail.orchestration());
                    resultPayload = sr;
                } else {
                    String resultState = detail.result() != null && detail.result().hasNonNull("resultState")
                            ? detail.result().path("resultState").asText("ANALYZED")
                            : (detail.summary() != null && detail.summary().contains("暂无可分析数据")
                                    ? "NO_DATA" : "ANALYZED");
                    resultPayload = new RoleAgentAnalysisResponse(
                            runId,
                            detail.agentType(),
                            null,
                            resultState,
                            detail.degraded(),
                            "",
                            detail.completedAt(),
                            detail.summary(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            null,
                            null,
                            null,
                            List.of(),
                            detail.delivery(),
                            detail.orchestration());
                }
                List<AgentTrajectoryEvent> trajectory = parseRawTrajectory(row, detail);
                return new CapturedRun(
                        runId, resultPayload, detail.degraded(), failed,
                        detail.summary() == null ? "" : detail.summary(),
                        detail.errorType() == null ? "" : detail.errorType(),
                        detail.errorMessage() == null ? "" : detail.errorMessage(),
                        detail.orchestration(),
                        trajectory,
                        firstFeedbackMs);
            }
            Thread.sleep(50L);
        }
        throw new IllegalStateException("live 模式等待运行完成超时: runId=" + runId);
    }

    private List<AgentTrajectoryEvent> parseRawTrajectory(BizAiAgentRun row, AiAgentRunDetail detail) {
        if (row != null && row.getTrajectoryJson() != null && !row.getTrajectoryJson().isBlank()) {
            try {
                return objectMapper.readValue(
                        row.getTrajectoryJson(),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, AgentTrajectoryEvent.class));
            } catch (Exception ignored) {
                // fallback to detail.trajectory() if raw JSON cannot be parsed
            }
        }
        return detail.trajectory() == null ? List.of() : detail.trajectory();
    }

    @SuppressWarnings("unchecked")
    private AiAgentRunService mockRunService(InMemoryRunStore runStore) {
        AiAgentRunService runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenAnswer(inv ->
                runStore.create(CURRENT_WORKER_CASE.get()));
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong())).thenAnswer(inv ->
                runStore.create(CURRENT_WORKER_CASE.get()));
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenAnswer(inv ->
                runStore.create(CURRENT_WORKER_CASE.get()));
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenAnswer(inv ->
                runStore.create(CURRENT_WORKER_CASE.get()));
        when(runService.isRunning(any(), anyLong())).thenAnswer(inv -> {
            long runId = inv.getArgument(1);
            GoldenCase mapped = runStore.caseFor(runId);
            if (mapped != null) {
                CURRENT_WORKER_CASE.set(mapped);
            }
            return runStore.isRunning(runId);
        });
        doAnswer(inv -> {
            long runId = inv.getArgument(1);
            Object result = inv.getArgument(2);
            boolean degraded = inv.getArgument(4);
            String summary = inv.getArgument(5);
            AgentOrchestration orch = inv.getArgument(7);
            List<AgentTrajectoryEvent> trajectory = inv.getArgument(8);
            AgentRunMetrics pending = AiAgentRunService.currentPendingMetrics();
            Long firstFeedbackMs = pending != null ? pending.firstFeedbackMs() : null;
            runStore.complete(runId, result, degraded, summary, orch, trajectory, firstFeedbackMs);
            CURRENT_WORKER_CASE.remove();
            return null;
        }).when(runService).complete(any(), anyLong(), any(), any(), anyBoolean(), any(), any(), any(), any());

        doAnswer(inv -> {
            long runId = inv.getArgument(1);
            String errorType = inv.getArgument(2);
            String errorMessage = inv.getArgument(3);
            List<AgentTrajectoryEvent> trajectory = inv.getArgument(6);
            runStore.fail(runId, errorType, errorMessage, trajectory);
            CURRENT_WORKER_CASE.remove();
            return null;
        }).when(runService).fail(any(), anyLong(), any(), any(), any(), any(), any());

        return runService;
    }

    private DrivingAgentToolRegistry buildDrivingTools() {
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx -> {
                    GoldenCase c = CURRENT_WORKER_CASE.get();
                    String profile = c == null ? "NORMAL" : c.actor().datasetProfile();
                    if ("DEGRADED_PARTIAL".equals(profile)) {
                        throw new IllegalStateException("档案读取部分失败");
                    }
                    return new StudentProfileTool.Result(true, "学员档案可用。", "甲01");
                }),
                drivingTool(MockExamStatsTool.NAME, ctx -> {
                    GoldenCase c = CURRENT_WORKER_CASE.get();
                    String profile = c == null ? "NORMAL" : c.actor().datasetProfile();
                    int subj = ctx.request().subject() == null ? 1 : ctx.request().subject();
                    return switch (profile) {
                        case "EMPTY" -> new MockExamStatsTool.Stats(
                                subj, 0, 0.0, null, 0.0, List.of(), "数据不足", List.of(), List.of(), List.of());
                        case "NORMAL_SUB4" -> new MockExamStatsTool.Stats(
                                4, 3, 86.0, 90, 66.7, List.of(82, 86, 90), "上升",
                                List.of(90091L), List.of("安全文明驾驶", "恶劣天气"), List.of("多选题", "判断题"));
                        case "BOUNDARY_50" -> new MockExamStatsTool.Stats(
                                1, 2, 82.0, 84, 50.0, List.of(80, 84), "稳定",
                                List.of(90004L), List.of("交通标志", "安全法"), List.of("单选题"));
                        case "BOUNDARY_105" -> new MockExamStatsTool.Stats(
                                1, 2, 80.0, 82, 50.0, List.of(78, 82), "稳定",
                                List.of(90005L), List.of("交通标志", "记分规则"), List.of("单选题", "判断题"));
                        case "ALERT_LOWSCORE" -> new MockExamStatsTool.Stats(
                                1, 3, 52.0, 48, 0.0, List.of(56, 52, 48), "下降",
                                List.of(90001L), List.of("交通标志", "安全法"), List.of("单选题", "判断题"));
                        case "ALERT_LOWSCORE_SUB4" -> new MockExamStatsTool.Stats(
                                4, 2, 64.0, 62, 0.0, List.of(66, 62), "下降",
                                List.of(90091L), List.of("安全文明驾驶"), List.of("多选题"));
                        case "ALERT_DECLINING" -> new MockExamStatsTool.Stats(
                                1, 3, 79.0, 68, 33.3, List.of(92, 77, 68), "下降",
                                List.of(90002L), List.of("安全法"), List.of("判断题"));
                        case "DEGRADED_GUARDRAIL" -> new MockExamStatsTool.Stats(
                                1, 4, 84.0, 88, 50.0, List.of(80, 84, 92, 88), "护栏超限演练",
                                List.of(90001L), List.of("交通标志", "安全法"), List.of("单选题", "判断题"));
                        default -> new MockExamStatsTool.Stats(
                                1, 4, 84.0, 88, 50.0, List.of(80, 84, 92, 88), "上升",
                                List.of(90001L), List.of("交通标志", "安全法"), List.of("单选题", "判断题"));
                    };
                }),
                drivingTool(WrongBookTool.NAME, ctx -> {
                    GoldenCase c = CURRENT_WORKER_CASE.get();
                    String profile = c == null ? "NORMAL" : c.actor().datasetProfile();
                    int subj = ctx.request().subject() == null ? 1 : ctx.request().subject();
                    if ("DEGRADED_PARTIAL".equals(profile)) {
                        throw new IllegalStateException("错题本读取部分失败");
                    }
                    return switch (profile) {
                        case "EMPTY" -> new WrongBookTool.Result(subj, 0, 0, List.of(), Map.of(), Map.of());
                        case "NORMAL_SUB4" -> new WrongBookTool.Result(4, 9, 14, List.of(),
                                Map.of("安全文明驾驶", 6, "恶劣天气", 3), Map.of("多选题", 5, "判断题", 4));
                        case "BOUNDARY_50" -> new WrongBookTool.Result(1, 48, 60, List.of(),
                                Map.of("交通标志", 28, "安全法", 20), Map.of("单选题", 30, "判断题", 18));
                        case "BOUNDARY_105" -> new WrongBookTool.Result(1, 100, 135, List.of(),
                                Map.of("交通标志", 55, "安全法", 45), Map.of("单选题", 60, "判断题", 40));
                        case "ALERT_LOWSCORE" -> new WrongBookTool.Result(1, 16, 24, List.of(),
                                Map.of("交通标志", 10, "安全法", 6), Map.of("单选题", 10, "判断题", 6));
                        case "ALERT_LOWSCORE_SUB4" -> new WrongBookTool.Result(4, 18, 26, List.of(),
                                Map.of("安全文明驾驶", 12, "恶劣天气", 6), Map.of("多选题", 10, "判断题", 8));
                        case "ALERT_DECLINING" -> new WrongBookTool.Result(1, 11, 15, List.of(),
                                Map.of("安全法", 7, "交通标志", 4), Map.of("判断题", 6, "单选题", 5));
                        default -> new WrongBookTool.Result(1, 12, 18, List.of(),
                                Map.of("交通标志", 7, "安全法", 5), Map.of("单选题", 8, "判断题", 4));
                    };
                }),
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> {
                    GoldenCase c = CURRENT_WORKER_CASE.get();
                    String profile = c == null ? "NORMAL" : c.actor().datasetProfile();
                    if ("DEGRADED_RAG".equals(profile)) {
                        return new DrivingKnowledgeTool.Result(List.of(), false, "RAG_UNAVAILABLE");
                    }
                    return new DrivingKnowledgeTool.Result(List.of(new RagSearchItem(
                            "question:90001", 90001L, 1, 1, "交通标志",
                            "题库证据：交通标志与安全法高频考点复核。", Map.of(), 0.91f)));
                })));
    }

    private DrivingAgentTool drivingTool(String name, java.util.function.Function<DrivingAgentToolContext, Object> fn) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return fn.apply(context);
            }
        };
    }

    private RoleAgentToolRegistry buildRoleTools() {
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        List<RoleAgentTool> tools = owners.entrySet().stream()
                .map(e -> roleTool(e.getKey(), e.getValue()))
                .toList();
        return new RoleAgentToolRegistry(tools);
    }

    private RoleAgentTool roleTool(String name, RoleAgentType owner) {
        return new RoleAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public RoleAgentType owner() {
                return owner;
            }

            @Override
            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                GoldenCase c = CURRENT_WORKER_CASE.get();
                String profile = c == null ? "NORMAL" : c.actor().datasetProfile();
                if ("EMPTY".equals(profile)) {
                    return new RoleAgentFactBundle(
                            context.analysisType(), List.of(), List.of(), List.of(),
                            List.of(), List.of(), List.of(), AS_OF);
                }
                if (("DEGRADED_PARTIAL".equals(profile) || "DEGRADED_RAG".equals(profile))
                        && !name.endsWith("_FACTS")) {
                    throw new IllegalStateException("可选工具部分读取失败");
                }
                List<String> caveats = new ArrayList<>();
                if ("DEGRADED_GUARDRAIL".equals(profile)) {
                    caveats.add("护栏超限演练");
                } else if ("DEGRADED_FORMATTER".equals(profile)) {
                    caveats.add("兼容格式化降级演练");
                }
                return switch (owner) {
                    case COACH_TEACHING -> coachBundle(context.analysisType(), profile, caveats);
                    case SCHOOL_OPERATION -> schoolBundle(context.analysisType(), profile, caveats);
                    case ADMIN_GOVERNANCE -> adminBundle(context.analysisType(), profile, caveats);
                };
            }
        };
    }

    private RoleAgentFactBundle coachBundle(
            RoleAgentAnalysisType type, String profile, List<String> caveats) {
        String studentName = switch (profile) {
            case "BOUNDARY_50" -> "学员丙01";
            case "BOUNDARY_105" -> "学员丁01";
            case "ALERT_LOWSCORE" -> "学员危01";
            case "ALERT_HIGHFAIL" -> "学员危02";
            default -> "学员甲01";
        };
        int score = switch (profile) {
            case "BOUNDARY_50" -> 74;
            case "BOUNDARY_105" -> 71;
            case "ALERT_LOWSCORE" -> 46;
            case "ALERT_HIGHFAIL" -> 54;
            default -> 76;
        };
        String examStatus = profile.startsWith("ALERT_") ? "REJECTED" : "PENDING";
        return new RoleAgentFactBundle(
                type,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        9101L, studentName, 2, AS_OF.minusDays(2), LocalDate.now().minusDays(3),
                        "SUBJECT2", score, examStatus, true, AS_OF)),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        9101L, studentName, 1, 4, BigDecimal.valueOf(score), score,
                        new BigDecimal("50.0"), 6, AS_OF.minusDays(1), AS_OF)),
                List.of(),
                caveats,
                AS_OF);
    }

    private RoleAgentFactBundle schoolBundle(
            RoleAgentAnalysisType type, String profile, List<String> caveats) {
        if ("BOUNDARY_50".equals(profile)) {
            return new RoleAgentFactBundle(
                    type,
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(913L, "教练丙甲", 24, 3, 18, AS_OF)),
                    List.of(
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 8, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            913L, "教练丙甲", 10, new BigDecimal("4.4"), new BigDecimal("4.3"), AS_OF)),
                    caveats,
                    AS_OF);
        }
        if ("BOUNDARY_105".equals(profile)) {
            return new RoleAgentFactBundle(
                    type,
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(914L, "教练丁甲", 35, 5, 22, AS_OF)),
                    List.of(new RoleAgentFactRows.AggregateRow("coach_count", "all", 4, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            914L, "教练丁甲", 12, new BigDecimal("4.2"), new BigDecimal("4.1"), AS_OF)),
                    caveats,
                    AS_OF);
        }
        if ("ALERT_REVIEW".equals(profile) || "ALERT_HIGHFAIL".equals(profile)) {
            return new RoleAgentFactBundle(
                    type,
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(915L, "教练警甲", 28, 6, 15, AS_OF)),
                    List.of(
                            new RoleAgentFactRows.AggregateRow("school_theory_pass_rate", "35.00%", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("coach_count", "all", 3, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            915L, "教练警甲", 8, new BigDecimal("3.40"), new BigDecimal("3.20"), AS_OF)),
                    caveats,
                    AS_OF);
        }
        return new RoleAgentFactBundle(
                type,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(911L, "教练乙甲", 12, 2, 10, AS_OF)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "all", 3, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 25, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 10, AS_OF)),
                List.of(),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        911L, "教练乙甲", 15, new BigDecimal("4.5"), new BigDecimal("4.6"), AS_OF)),
                caveats,
                AS_OF);
    }

    private RoleAgentFactBundle adminBundle(
            RoleAgentAnalysisType type, String profile, List<String> caveats) {
        List<RoleAgentFactRows.AggregateRow> aggs = switch (profile) {
            case "BOUNDARY_50" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 6, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF));
            case "BOUNDARY_105" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 9, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF));
            case "ALERT_STALE90" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 14, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                    new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 7, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 30, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
            case "ALERT_HIGHFAIL" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_rate", "30.00%", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "45.00%", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "FAILED", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
            default -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 2, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_rate", "4.00%", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 48, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
        };
        return new RoleAgentFactBundle(
                type, List.of(), List.of(), aggs, List.of(), List.of(), caveats, AS_OF);
    }

    private Integer intVal(Object val) {
        return val instanceof Number n ? n.intValue() : null;
    }

    private String strVal(Object val) {
        return val == null ? null : String.valueOf(val);
    }

    /**
     * 线程安全的离线脚本模型：基于 {@link Prompt} 里的系统角色卡与工具回传事实动态生成
     * 完整、合法、无虚构的 Markdown 报告（或按场景触发真实护栏/格式化降级）。
     */
    static final class FixtureScriptedChatModel implements ChatModel {

        private static final String FORMATTER_MARKER = "兼容格式化器";
        private static final String RETRY_MARKER = "上一版交付物未通过服务端事实约束";
        private static final String L2_RETRY_MARKER = "上一版输出未通过服务端校验";
        private static final Pattern ALLOWED_TARGETS_PATTERN = Pattern.compile("Allowed targets:\\s*\\[([^\\]]+)\\]");
        private static final Pattern QUESTION_COUNT_PATTERN = Pattern.compile("\"questionCount\"\\s*:\\s*(\\d+)");
        private static final Pattern L2_WRONG_COUNT_PATTERN = Pattern.compile("wrongBookQuestionCount\\s*:\\s*(\\d+)");
        private static final Pattern LATEST_SCORE_PATTERN = Pattern.compile("\"latestScore\"\\s*:\\s*(\\d+)");
        private static final Pattern L2_LATEST_SCORE_PATTERN = Pattern.compile("latestScore\\s*:\\s*(\\d+)");
        private static final Pattern COACH_MOCK_SCORE_PATTERN = Pattern.compile("\"latestMockScore\"\\s*:\\s*(\\d+)");
        private static final Pattern L2_COACH_MOCK_SCORE_PATTERN = Pattern.compile("latestMockScore\\s*=\\s*(\\d+)");

        @Override
        public ChatResponse call(Prompt prompt) {
            String system = systemText(prompt);
            String full = fullText(prompt);

            if (full.contains(FORMATTER_MARKER)) {
                if (full.contains("兼容格式化降级演练")) {
                    return textResponse("not-valid-json");
                }
                return textResponse("{}");
            }
            if (isStructuredAuthorPrompt(system)) {
                return textResponse(buildStructuredAuthorJson(system, full));
            }
            if (full.contains(RETRY_MARKER) || full.contains(L2_RETRY_MARKER)) {
                return textResponse(buildAuthorDelivery(system, full));
            }
            if (system.contains("Allowed targets:")) {
                if (full.contains("护栏超限演练")) {
                    return textResponse("{\"agent\":\"ghost_expert\"}");
                }
                if (full.contains("final author is locked")) {
                    return textResponse("{\"agent\":\"FINISH\"}");
                }
                List<String> targets = extractTargets(system);
                String authorTarget = targets.stream()
                        .filter(t -> t.endsWith("_author"))
                        .findFirst()
                        .orElse("FINISH");
                if (targets.contains("wrongbook_expert") && !full.contains("\"questionCount\":")) {
                    return textResponse("{\"agent\":\"wrongbook_expert\"}");
                }
                if (targets.contains("exam_stats_expert") && !full.contains("\"latestScore\":")) {
                    return textResponse("{\"agent\":\"exam_stats_expert\"}");
                }
                boolean hasToolOutput = prompt.getInstructions().stream()
                        .anyMatch(ToolResponseMessage.class::isInstance)
                        || full.contains("专家证据摘要：");
                if (!hasToolOutput) {
                    String expertTarget = targets.stream()
                            .filter(t -> !t.endsWith("_author") && !"FINISH".equals(t))
                            .findFirst()
                            .orElse(authorTarget);
                    return textResponse("{\"agent\":\"" + expertTarget + "\"}");
                }
                return textResponse("{\"agent\":\"" + authorTarget + "\"}");
            }

            if (!system.contains("最终作者")) {
                boolean hasToolResponse = prompt.getInstructions().stream()
                        .anyMatch(ToolResponseMessage.class::isInstance);
                if (!hasToolResponse && prompt.getOptions() instanceof ToolCallingChatOptions tc
                        && !tc.getToolCallbacks().isEmpty()) {
                    String toolName = tc.getToolCallbacks().get(0).getToolDefinition().name();
                    return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                            .content("读取服务端事实")
                            .toolCalls(List.of(new AssistantMessage.ToolCall(
                                    "call-golden-1", "function", toolName, "{}")))
                            .build())));
                }
                String toolContent = prompt.getInstructions().stream()
                        .filter(ToolResponseMessage.class::isInstance)
                        .map(ToolResponseMessage.class::cast)
                        .flatMap(m -> m.getResponses().stream())
                        .map(ToolResponseMessage.ToolResponse::responseData)
                        .map(s -> s == null ? "" : s.replace("{", "(").replace("}", ")"))
                        .collect(Collectors.joining("\n"));
                return textResponse("专家证据摘要：" + toolContent);
            }

            return textResponse(buildAuthorDelivery(system, full));
        }

        private static boolean isStructuredAuthorPrompt(String system) {
            return system.contains("[输出结构 Schema]") || system.contains("请严格只返回一个合法 JSON 对象");
        }

        private String buildStructuredAuthorJson(String system, String full) {
            if (system.contains("学员理论练习计划的最终作者")) {
                return buildStudentStructuredJson(full);
            }
            if (system.contains("教练教学计划的最终作者")) {
                return buildCoachStructuredJson(full);
            }
            if (system.contains("驾校运营报告的最终作者")) {
                return buildSchoolStructuredJson(full);
            }
            return buildAdminStructuredJson(full);
        }

        private String buildStudentStructuredJson(String full) {
            boolean hasWrongCount = L2_WRONG_COUNT_PATTERN.matcher(full).find()
                    || QUESTION_COUNT_PATTERN.matcher(full).find();
            String wrongCount = extractFirstGroup(full, L2_WRONG_COUNT_PATTERN, QUESTION_COUNT_PATTERN, "0");
            String latestScore = extractFirstGroup(full, L2_LATEST_SCORE_PATTERN, LATEST_SCORE_PATTERN, "0");
            String chapter = full.contains("安全文明驾驶") ? "安全文明驾驶"
                    : (full.contains("安全法") && !full.contains("交通标志") ? "安全法" : "交通标志");
            String qtype = full.contains("多选题") && !full.contains("单选题") ? "多选题" : "单选题";
            String dailyLine = hasWrongCount
                    ? "本人本次分析范围内累计错题 %s 题，最近模拟成绩 %s 分，建议每日保持适度复练题量。".formatted(wrongCount, latestScore)
                    : "本人本次分析范围内最近模拟成绩 %s 分，建议每日保持适度复练题量。".formatted(latestScore);
            String headline = hasWrongCount
                    ? "最近模拟成绩 %s 分，累计错题 %s 题，优先复练 %s。".formatted(latestScore, wrongCount, chapter)
                    : "最近模拟成绩 %s 分，建议优先巩固 %s 考点。".formatted(latestScore, chapter);
            return """
                    {
                      "headline": %s,
                      "plainActions": [
                        %s,
                        %s
                      ],
                      "sections": [
                        {"key": "daily_volume", "title": "每日题量", "markdown": %s},
                        {"key": "review_frequency", "title": "复习频次", "markdown": "复习频次保持常规节奏，按中等档位持续复练巩固。"},
                        {"key": "wrong_type_dist", "title": "错题类型分布", "markdown": %s},
                        {"key": "weak_chapter_dist", "title": "薄弱章节分布", "markdown": %s},
                        {"key": "targeted_practice", "title": "针对性练习动作", "markdown": %s},
                        {"key": "daily_advice", "title": "每日练习建议", "markdown": %s},
                        {"key": "next_actions", "title": "下一步行动", "markdown": %s}
                      ]
                    }
                    """.formatted(
                    jsonString(headline),
                    jsonString("核对 " + chapter + " 错题并按错因归类复练"),
                    jsonString("复练 " + qtype + " 易错题并观察模拟成绩变化"),
                    jsonString(dailyLine),
                    jsonString("错题类型以 " + qtype + " 为主，需按错题本记录逐类核对。"),
                    jsonString("薄弱章节集中在 " + chapter + "，建议优先巩固相关考点。"),
                    jsonString("动作：围绕 " + chapter + " 与 " + qtype + " 错题进行专项复练。目标：" + chapter + " 错题较多。完成标准：同类型题连续两次做对。"),
                    jsonString("第一阶段：复练 " + chapter + " 错题，时长档位：常规，完成标准：核对错因并做对。\n"
                            + "第二阶段：回顾 " + qtype + " 考点，时长档位：常规，完成标准：能说出关键判定规则。\n"
                            + "第三阶段：完成综合模拟检验，时长档位：加长，完成标准：稳步巩固当前基础。"),
                    jsonString("1. 核对 " + chapter + " 错题记录，确认错因归类。\n"
                            + "2. 复练 " + qtype + " 题目，观察错题数量变化并做好记录。\n"
                            + "3. 记录最近模拟成绩 " + latestScore + " 分的变化趋势，按常规节奏观察巩固。"));
        }

        private String buildCoachStructuredJson(String full) {
            String student = extractFirst(full, List.of("学员丙01", "学员丁01", "学员危01", "学员危02", "学员甲01"), "学员甲01");
            String score = extractFirstGroup(full, L2_COACH_MOCK_SCORE_PATTERN, COACH_MOCK_SCORE_PATTERN, "76");
            return """
                    {
                      "headline": %s,
                      "plainActions": [
                        %s
                      ],
                      "sections": [
                        {"key": "teaching_focus", "title": "本期教学重点", "markdown": %s},
                        {"key": "student_groups", "title": "按优先级排序的学员分组建议", "markdown": %s},
                        {"key": "training_actions", "title": "每个重点对应的训练动作", "markdown": %s},
                        {"key": "review_rhythm", "title": "复习节奏", "markdown": "按常规节奏跟进复核，确认每次训练后的掌握情况。"}
                      ]
                    }
                    """.formatted(
                    jsonString("重点关注 " + student + "，最近模拟分 " + score + " 分。"),
                    jsonString("复核 " + student + " 最近模拟 " + score + " 分的练习与错题记录"),
                    jsonString("本次分析范围内重点关注 " + student + " 的理论巩固与实操准备，其最近模拟分 " + score + " 分。"),
                    jsonString("1. " + student + "（最近模拟分 " + score + " 分）：建议人工复核近期模拟考试与训练记录。"),
                    jsonString("针对 " + student + " 的薄弱环节，开展理论复练与实操要点核对，保持常规观察记录。"));
        }

        private String buildSchoolStructuredJson(String full) {
            String headline;
            String action;
            String conclusion;
            String issues;
            if (full.contains("教练警甲")) {
                headline = "全校理论通过率 35.00%，教练警甲名下学员 28 名、评价均分 3.20 分。";
                action = "复核教练警甲负荷记录与教学反馈记录";
                conclusion = "本次分析范围内全校理论通过率 35.00%，教练警甲 名下学员 28 名，评价均分 3.20 分，需重点核查。";
                issues = "- 教练警甲（学员 28 名，评价均分 3.20 分）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。";
            } else if (full.contains("教练丁甲")) {
                headline = "教练丁甲名下学员 35 名，当前驾校共有 4 名教练。";
                action = "复核教练丁甲负荷记录与训练安排";
                conclusion = "本次分析范围内教练丁甲 名下学员 35 名，当前驾校共有 4 名教练，整体负荷已纳入核查。";
                issues = "- 教练丁甲（学员 35 名）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与训练安排。";
            } else if (full.contains("教练丙甲")) {
                headline = "教练丙甲名下学员 24 名，待审核报名 20 条。";
                action = "复核报名台账与教练丙甲训练负荷记录";
                conclusion = "本次分析范围内教练丙甲 名下学员 24 名，待审核报名 20 条，整体运行已纳入核查。";
                issues = "- 教练丙甲（待审核报名 20 条）：证据来源为驾校事实统计记录；建议动作：复核报名台账与训练负荷记录。";
            } else {
                headline = "当前驾校共有 3 名教练，教练乙甲名下学员 12 名。";
                action = "复核教练乙甲负荷记录与教学反馈记录";
                conclusion = "本次分析范围内当前驾校共有 3 名教练，教练乙甲 名下学员 12 名，整体运行已纳入核查。";
                issues = "- 教练乙甲（共有 3 名教练）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。";
            }
            return """
                    {
                      "headline": %s,
                      "plainActions": [%s],
                      "sections": [
                        {"key": "operation_conclusion", "title": "运营结论", "markdown": %s},
                        {"key": "priority_issues", "title": "优先级问题清单", "markdown": %s},
                        {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。"}
                      ]
                    }
                    """.formatted(
                    jsonString(headline), jsonString(action), jsonString(conclusion), jsonString(issues));
        }

        private String buildAdminStructuredJson(String full) {
            String headline;
            String action;
            String conclusion;
            String risk;
            String evidence;
            String handling;
            String coverage;
            String notes;
            if (full.contains("30.00%")) {
                headline = "AI 失败总量 12 次，失败率 30.00%，需重点关注稳定性。";
                action = "人工复核失败运行记录与模型调用链路日志并留档观察";
                conclusion = "本次分析范围内 AI 失败总量 12 次，失败率 30.00%，需重点关注稳定性。";
                risk = "AI 失败率 30.00% 属于高优先级核查事项。";
                evidence = "结论依据平台 AI 治理聚合统计（失败总量 12、失败率 30.00%）。";
                handling = "需人工复核失败运行记录与模型调用链路日志，确认异常来源并留档观察。";
                coverage = "本次分析覆盖平台 AI 运行聚合指标与索引状态记录。";
                notes = "当前 AI 请求状态包含失败记录，编排全程仅使用只读聚合数据。";
            } else if (full.contains("count=14") || full.contains("\"count\":14")) {
                headline = "长期未更新报名总数 14 条（阈值 90 天），未绑定教练学员 7 名。";
                action = "人工核对滞留报名记录与教练绑定台账并留档观察";
                conclusion = "本次分析范围内长期未更新报名总数 14 条（滞留判定阈值天数 90），未绑定教练学员 7 名。";
                risk = "长期未更新报名总数 14 条与未绑定教练学员 7 名列为重点复核事项。";
                evidence = "结论依据平台数据质量聚合统计（滞留阈值 90 天、滞留总数 14、未绑定教练学员 7）。";
                handling = "需人工核对滞留报名记录与教练绑定台账并留档观察。";
                coverage = "本次分析覆盖平台驾校、报名及数据质量聚合指标。";
                notes = "本次编排在服务端聚合边界内完成只读核查。";
            } else if ((full.contains("count=50") || full.contains("\"count\":50"))
                    && (full.contains("count=6") || full.contains("\"count\":6"))) {
                headline = "平台驾校数量 6 家，报名总数 50 条，滞留阈值天数 90 天。";
                action = "按常规周期复核平台聚合记录与报名台账并留档";
                conclusion = "本次分析范围内平台驾校数量 6 家，报名总数 50 条，滞留阈值天数 90 天。";
                risk = "当前平台运营保持常规跟进（驾校数量 6 家，报名总数 50 条）。";
                evidence = "结论依据平台运营聚合事实记录（驾校数量 6、报名总数 50）。";
                handling = "建议按常规周期复核平台聚合记录与报名台账并留档。";
                coverage = "本次分析覆盖平台全部驾校入驻与报名聚合事实。";
                notes = "本次编排在服务端只读聚合边界内完成核查。";
            } else if ((full.contains("count=12") || full.contains("\"count\":12"))
                    && (full.contains("count=9") || full.contains("\"count\":9"))) {
                headline = "平台驾校数量 12 家，长期未更新报名总数 9 条，滞留阈值 90 天。";
                action = "按常规周期复核驾校入驻与滞留报名台账并留档";
                conclusion = "本次分析范围内平台驾校数量 12 家，长期未更新报名总数 9 条，滞留阈值天数 90 天。";
                risk = "当前平台数据质量与运营保持常规跟进（驾校数量 12 家，滞留报名 9 条）。";
                evidence = "结论依据平台数据质量聚合事实记录（驾校数量 12、滞留总数 9）。";
                handling = "建议按常规周期复核驾校入驻与滞留报名台账并留档。";
                coverage = "本次分析覆盖平台驾校与数据质量聚合事实。";
                notes = "本次编排在服务端只读聚合边界内完成核查。";
            } else {
                headline = "平台驾校 4 家、报名 80 条，AI 请求 50 次、失败率 4.00%。";
                action = "按常规周期复核平台聚合记录与数据质量指标并留档";
                conclusion = "本次分析范围内平台驾校数量 4 家，报名总数 80 条，滞留阈值天数 90 天，AI 请求总量 50 次，AI 失败率 4.00%。";
                risk = "当前平台运营与数据质量保持常规跟进（驾校数量 4 家，报名总数 80 条，AI 失败率 4.00%）。";
                evidence = "结论依据平台运营聚合事实与 AI 治理聚合记录（请求总量 50 次、失败率 4.00%）。";
                handling = "建议按常规周期复核平台聚合记录与数据质量指标并留档。";
                coverage = "本次分析覆盖平台全部驾校入驻、报名及 AI 运行聚合事实。";
                notes = "本次编排严格遵守只读聚合与脱敏规范，在服务端边界内完成核查。";
            }
            return """
                    {
                      "headline": %s,
                      "plainActions": [%s],
                      "sections": [
                        {"key": "governance_conclusion", "title": "治理结论", "markdown": %s},
                        {"key": "risk_levels", "title": "风险分级", "markdown": %s},
                        {"key": "evidence_sources", "title": "证据来源", "markdown": %s},
                        {"key": "recommended_handling", "title": "建议处置", "markdown": %s},
                        {"key": "data_coverage", "title": "数据覆盖范围", "markdown": %s},
                        {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": %s}
                      ]
                    }
                    """.formatted(
                    jsonString(headline), jsonString(action),
                    jsonString(conclusion), jsonString(risk), jsonString(evidence),
                    jsonString(handling), jsonString(coverage), jsonString(notes));
        }

        private static String extractFirstGroup(String text, Pattern primary, Pattern secondary, String fallback) {
            Matcher m1 = primary.matcher(text);
            if (m1.find()) {
                return m1.group(1);
            }
            Matcher m2 = secondary.matcher(text);
            if (m2.find()) {
                return m2.group(1);
            }
            return fallback;
        }

        private static String jsonString(String value) {
            if (value == null) {
                return "\"\"";
            }
            String escaped = value
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "");
            return "\"" + escaped + "\"";
        }

        private String buildAuthorDelivery(String system, String full) {
            if (system.contains("学员理论练习计划的最终作者")) {
                return buildStudentDelivery(full);
            }
            if (system.contains("教练教学计划的最终作者")) {
                return buildCoachDelivery(full);
            }
            if (system.contains("驾校运营报告的最终作者")) {
                return buildSchoolDelivery(full);
            }
            return buildAdminDelivery(full);
        }

        private String buildStudentDelivery(String full) {
            String wrongCount = extractGroup(full, QUESTION_COUNT_PATTERN, "0");
            String latestScore = extractGroup(full, LATEST_SCORE_PATTERN, "0");
            String chapter = full.contains("\"安全文明驾驶\"") ? "安全文明驾驶"
                    : (full.contains("\"安全法\"") && !full.contains("\"交通标志\"") ? "安全法" : "交通标志");
            String qtype = full.contains("\"多选题\"") && !full.contains("\"单选题\"") ? "多选题" : "单选题";
            boolean emptyBaseline = "0".equals(wrongCount) && "0".equals(latestScore);
            String dailyLine = emptyBaseline
                    ? "本人本次分析范围内暂无模拟考试与错题记录（累计错题 0 题，最近模拟成绩 0 分），建议先完成基础摸底练习。"
                    : "本人本次分析范围内累计错题 %s 题，最近模拟成绩 %s 分，建议每日保持适度复练题量。"
                            .formatted(wrongCount, latestScore);
            return """
                    ## 每日题量
                    %s

                    ## 复习频次
                    复习频次保持常规节奏，按中等档位持续复练巩固。

                    ## 错题类型分布
                    错题类型以 %s 为主，需按错题本记录逐类核对。

                    ## 薄弱章节分布
                    薄弱章节集中在 %s，建议优先巩固相关考点。

                    ## 针对性练习动作
                    动作：围绕 %s 与 %s 错题进行专项复练。目标：%s 错题较多。完成标准：同类型题连续两次做对。

                    ## 每日练习建议
                    第一阶段：复练 %s 错题，时长档位：常规，完成标准：核对错因并做对。
                    第二阶段：回顾 %s 考点，时长档位：常规，完成标准：能说出关键判定规则。
                    第三阶段：完成综合模拟检验，时长档位：加长，完成标准：稳步巩固当前基础。

                    ## 下一步行动
                    1. 核对 %s 错题记录，确认错因归类。
                    2. 复练 %s 题目，观察错题数量变化并做好记录。
                    3. 记录最近模拟成绩 %s 分的变化趋势，按常规节奏观察巩固。
                    """.formatted(dailyLine, qtype, chapter, chapter, qtype, chapter,
                    chapter, qtype, chapter, qtype, latestScore);
        }

        private String buildCoachDelivery(String full) {
            String student = extractFirst(full, List.of("学员丙01", "学员丁01", "学员危01", "学员危02", "学员甲01"), "学员甲01");
            String score = extractGroup(full, COACH_MOCK_SCORE_PATTERN, "76");
            return """
                    ## 本期教学重点
                    本次分析范围内重点关注 %s 的理论巩固与实操准备，其最近模拟分 %s 分。

                    ## 按优先级排序的学员分组建议
                    1. %s（最近模拟分 %s 分）：建议人工复核近期模拟考试与训练记录。

                    ## 每个重点对应的训练动作
                    针对 %s 的薄弱环节，开展理论复练与实操要点核对，保持常规观察记录。

                    ## 复习节奏
                    按常规节奏跟进复核，确认每次训练后的掌握情况。
                    """.formatted(student, score, student, score, student);
        }

        private String buildSchoolDelivery(String full) {
            String formatterNote = full.contains("兼容格式化降级演练") ? "\n说明：兼容格式化降级演练。" : "";
            if (full.contains("教练警甲")) {
                return """
                        ## 运营结论
                        本次分析范围内全校理论通过率 35.00%，教练警甲 名下学员 28 名，评价均分 3.20 分，需重点核查。

                        ## 优先级问题清单
                        - 教练警甲（学员 28 名，评价均分 3.20 分）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。

                        ## 数据覆盖范围
                        本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。
                        """ + formatterNote;
            }
            if (full.contains("教练丁甲")) {
                return """
                        ## 运营结论
                        本次分析范围内教练丁甲 名下学员 35 名，当前驾校共有 4 名教练，整体负荷已纳入核查。

                        ## 优先级问题清单
                        - 教练丁甲（学员 35 名）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与训练安排。

                        ## 数据覆盖范围
                        本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。
                        """ + formatterNote;
            }
            if (full.contains("教练丙甲")) {
                return """
                        ## 运营结论
                        本次分析范围内教练丙甲 名下学员 24 名，待审核报名 20 条，整体运行已纳入核查。

                        ## 优先级问题清单
                        - 教练丙甲（待审核报名 20 条）：证据来源为驾校事实统计记录；建议动作：复核报名台账与训练负荷记录。

                        ## 数据覆盖范围
                        本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。
                        """ + formatterNote;
            }
            return """
                    ## 运营结论
                    本次分析范围内当前驾校共有 3 名教练，教练乙甲 名下学员 12 名，整体运行已纳入核查。

                    ## 优先级问题清单
                    - 教练乙甲（共有 3 名教练）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。

                    ## 数据覆盖范围
                    本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。
                    """ + formatterNote;
        }

        private String buildAdminDelivery(String full) {
            String formatterNote = full.contains("兼容格式化降级演练") ? "\n说明：兼容格式化降级演练。" : "";
            if (full.contains("\"30.00%\"")) {
                return """
                        ## 治理结论
                        本次分析范围内 AI 失败总量 12 次，失败率 30.00%，需重点关注稳定性。

                        ## 风险分级
                        AI 失败率 30.00% 属于高优先级核查事项。

                        ## 证据来源
                        结论依据平台 AI 治理聚合统计（失败总量 12、失败率 30.00%）。

                        ## 建议处置
                        需人工复核失败运行记录与模型调用链路日志，确认异常来源并留档观察。

                        ## 数据覆盖范围
                        本次分析覆盖平台 AI 运行聚合指标与索引状态记录。

                        ## AI 治理检查中与本次编排自身相关的观察
                        当前 AI 请求状态包含失败记录，编排全程仅使用只读聚合数据。
                        """ + formatterNote;
            }
            if (full.contains("\"count\":14")) {
                return """
                        ## 治理结论
                        本次分析范围内长期未更新报名总数 14 条（滞留判定阈值天数 90），未绑定教练学员 7 名。

                        ## 风险分级
                        长期未更新报名总数 14 条与未绑定教练学员 7 名列为重点复核事项。

                        ## 证据来源
                        结论依据平台数据质量聚合统计（滞留阈值 90 天、滞留总数 14、未绑定教练学员 7）。

                        ## 建议处置
                        需人工核对滞留报名记录与教练绑定台账并留档观察。

                        ## 数据覆盖范围
                        本次分析覆盖平台驾校、报名及数据质量聚合指标。

                        ## AI 治理检查中与本次编排自身相关的观察
                        本次编排在服务端聚合边界内完成只读核查。
                        """ + formatterNote;
            }
            if (full.contains("\"count\":50") && full.contains("\"count\":6")) {
                return """
                        ## 治理结论
                        本次分析范围内平台驾校数量 6 家，报名总数 50 条，滞留阈值天数 90 天。

                        ## 风险分级
                        当前平台运营保持常规跟进（驾校数量 6 家，报名总数 50 条）。

                        ## 证据来源
                        结论依据平台运营聚合事实记录（驾校数量 6、报名总数 50）。

                        ## 建议处置
                        建议按常规周期复核平台聚合记录与报名台账并留档。

                        ## 数据覆盖范围
                        本次分析覆盖平台全部驾校入驻与报名聚合事实。

                        ## AI 治理检查中与本次编排自身相关的观察
                        本次编排在服务端只读聚合边界内完成核查。
                        """ + formatterNote;
            }
            if (full.contains("\"count\":12") && full.contains("\"count\":9")) {
                return """
                        ## 治理结论
                        本次分析范围内平台驾校数量 12 家，长期未更新报名总数 9 条，滞留阈值天数 90 天。

                        ## 风险分级
                        当前平台数据质量与运营保持常规跟进（驾校数量 12 家，滞留报名 9 条）。

                        ## 证据来源
                        结论依据平台数据质量聚合事实记录（驾校数量 12、滞留总数 9）。

                        ## 建议处置
                        建议按常规周期复核驾校入驻与滞留报名台账并留档。

                        ## 数据覆盖范围
                        本次分析覆盖平台驾校与数据质量聚合事实。

                        ## AI 治理检查中与本次编排自身相关的观察
                        本次编排在服务端只读聚合边界内完成核查。
                        """ + formatterNote;
            }
            return """
                    ## 治理结论
                    本次分析范围内平台驾校数量 4 家，报名总数 80 条，滞留阈值天数 90 天，AI 请求总量 50 次，AI 失败率 4.00%。

                    ## 风险分级
                    当前平台运营与数据质量保持常规跟进（驾校数量 4 家，报名总数 80 条，AI 失败率 4.00%）。

                    ## 证据来源
                    结论依据平台运营聚合事实与 AI 治理聚合记录（请求总量 50 次、失败率 4.00%）。

                    ## 建议处置
                    建议按常规周期复核平台聚合记录与数据质量指标并留档。

                    ## 数据覆盖范围
                    本次分析覆盖平台全部驾校入驻、报名及 AI 运行聚合事实。

                    ## AI 治理检查中与本次编排自身相关的观察
                    本次编排严格遵守只读聚合与脱敏规范，在服务端边界内完成核查。
                    """ + formatterNote;
        }

        private static String extractGroup(String text, Pattern pattern, String fallback) {
            Matcher matcher = pattern.matcher(text);
            return matcher.find() ? matcher.group(1) : fallback;
        }

        private String extractFirst(String text, List<String> candidates, String fallback) {
            for (String candidate : candidates) {
                if (text.contains(candidate)) {
                    return candidate;
                }
            }
            return fallback;
        }

        private List<String> extractTargets(String system) {
            Matcher matcher = ALLOWED_TARGETS_PATTERN.matcher(system);
            if (!matcher.find()) {
                return List.of("FINISH");
            }
            String[] parts = matcher.group(1).split(",");
            List<String> targets = new ArrayList<>();
            for (String p : parts) {
                String trimmed = p.trim();
                if (!trimmed.isEmpty()) {
                    targets.add(trimmed);
                }
            }
            return targets;
        }

        private static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse("");
        }

        private static String fullText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining("\n"));
        }

        private static ChatResponse textResponse(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder()
                    .model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL)
                    .build();
        }
    }

    private record CapturedRun(
            long runId,
            Object result,
            boolean degraded,
            boolean failed,
            String summary,
            String errorType,
            String errorMessage,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory,
            Long firstFeedbackMs) {
    }

    private static final class InMemoryRunStore {
        private final AtomicLong seq = new AtomicLong(1000L);
        private final ConcurrentHashMap<Long, GoldenCase> casesByRunId = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, Boolean> runningByRunId = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, CompletableFuture<CapturedRun>> futuresByRunId =
                new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, CapturedRun> completedByRunId = new ConcurrentHashMap<>();

        long create(GoldenCase goldenCase) {
            long id = seq.incrementAndGet();
            if (goldenCase != null) {
                casesByRunId.put(id, goldenCase);
            }
            runningByRunId.put(id, Boolean.TRUE);
            futuresByRunId.put(id, new CompletableFuture<>());
            return id;
        }

        GoldenCase caseFor(long runId) {
            return casesByRunId.get(runId);
        }

        boolean isRunning(long runId) {
            return Boolean.TRUE.equals(runningByRunId.get(runId));
        }

        void complete(long runId, Object result, boolean degraded, String summary,
                      AgentOrchestration orchestration, List<AgentTrajectoryEvent> trajectory,
                      Long firstFeedbackMs) {
            runningByRunId.put(runId, Boolean.FALSE);
            CapturedRun run = new CapturedRun(
                    runId, result, degraded, false, summary, "", "", orchestration, trajectory, firstFeedbackMs);
            completedByRunId.put(runId, run);
            CompletableFuture<CapturedRun> f = futuresByRunId.get(runId);
            if (f != null) {
                f.complete(run);
            }
        }

        void fail(long runId, String errorType, String errorMessage, List<AgentTrajectoryEvent> trajectory) {
            if (!Boolean.TRUE.equals(runningByRunId.get(runId))) {
                return;
            }
            runningByRunId.put(runId, Boolean.FALSE);
            CapturedRun run = new CapturedRun(
                    runId, null, true, true, "", errorType, errorMessage, null, trajectory, null);
            completedByRunId.put(runId, run);
            CompletableFuture<CapturedRun> f = futuresByRunId.get(runId);
            if (f != null) {
                f.complete(run);
            }
        }

        CapturedRun get(long runId) {
            return completedByRunId.get(runId);
        }

        CapturedRun await(long runId, long timeoutSeconds) throws Exception {
            CompletableFuture<CapturedRun> f = futuresByRunId.get(runId);
            if (f == null) {
                throw new IllegalStateException("未找到异步运行记录: " + runId);
            }
            return f.get(timeoutSeconds, TimeUnit.SECONDS);
        }
    }

    /**
     * 测试夹具上下文桥接器：在不修改生产 {@link DeterministicFactCollector} 线程池与 Semaphore 并发模型的前提下，
     * 将调用线程上的合成用例 {@link #CURRENT_WORKER_CASE} 透传给并发执行的离线夹具工具。
     */
    private static final class CaseContextPropagatingFactCollector extends DeterministicFactCollector {

        CaseContextPropagatingFactCollector(AiAgentProperties properties, RoleAgentResultAssembler assembler) {
            super(properties, assembler);
        }

        @Override
        public com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot.StudentFactsSnapshot collectStudentFacts(
                StudentAgentScopeResolver.StudentScope scope,
                DrivingAgentToolContext ctx,
                DrivingAgentToolRegistry toolRegistry,
                AgentTrajectoryRecorder recorder,
                long remainingTimeoutMillis,
                LocalDateTime factCutoffAt) {
            GoldenCase captured = CURRENT_WORKER_CASE.get();
            List<DrivingAgentTool> wrapped = toolRegistry.names().stream()
                    .map(toolRegistry::require)
                    .map(delegate -> (DrivingAgentTool) new DrivingAgentTool() {
                        @Override
                        public String name() {
                            return delegate.name();
                        }

                        @Override
                        public Object execute(DrivingAgentToolContext context) {
                            GoldenCase previous = CURRENT_WORKER_CASE.get();
                            CURRENT_WORKER_CASE.set(captured);
                            try {
                                return delegate.execute(context);
                            } finally {
                                if (previous == null) {
                                    CURRENT_WORKER_CASE.remove();
                                } else {
                                    CURRENT_WORKER_CASE.set(previous);
                                }
                            }
                        }
                    })
                    .toList();
            return super.collectStudentFacts(
                    scope, ctx, new DrivingAgentToolRegistry(wrapped), recorder, remainingTimeoutMillis, factCutoffAt);
        }

        @Override
        public com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot.RoleFactsSnapshot collectRoleFacts(
                RoleAgentAnalysisType analysisType,
                AgentScope scope,
                int periodDays,
                LocalDateTime factCutoffAt,
                RoleAgentToolRegistry toolRegistry,
                AgentTrajectoryRecorder recorder,
                long remainingTimeoutMillis) {
            GoldenCase captured = CURRENT_WORKER_CASE.get();
            List<RoleAgentTool> wrapped = toolRegistry.names().stream()
                    .map(toolRegistry::require)
                    .map(delegate -> (RoleAgentTool) new RoleAgentTool() {
                        @Override
                        public String name() {
                            return delegate.name();
                        }

                        @Override
                        public RoleAgentType owner() {
                            return delegate.owner();
                        }

                        @Override
                        public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                            GoldenCase previous = CURRENT_WORKER_CASE.get();
                            CURRENT_WORKER_CASE.set(captured);
                            try {
                                return delegate.execute(context);
                            } finally {
                                if (previous == null) {
                                    CURRENT_WORKER_CASE.remove();
                                } else {
                                    CURRENT_WORKER_CASE.set(previous);
                                }
                            }
                        }
                    })
                    .toList();
            return super.collectRoleFacts(
                    analysisType, scope, periodDays, factCutoffAt,
                    new RoleAgentToolRegistry(wrapped), recorder, remainingTimeoutMillis);
        }
    }

    private record FixtureRuntime(
            AgentGraphExecutionService executionService,
            AgentGraphAsyncExecutor asyncExecutor,
            DrivingAdviceAgentService studentService,
            RoleAgentRuntime roleRuntime,
            RoleAgentRequestParser requestParser,
            AiRequestGuard requestGuard,
            InMemoryRunStore runStore,
            AiAgentRunService liveRunService,
            BizAiAgentRunMapper liveRunMapper,
            ConfigurableApplicationContext liveContext,
            AgentRunEventHub eventHub,
            DeterministicFactCollector l2Collector) {

        void shutdown() {
            asyncExecutor.shutdown();
            if (l2Collector != null) {
                l2Collector.shutdown();
            }
            if (eventHub != null) {
                eventHub.shutdown();
            }
            if (liveContext != null) {
                liveContext.close();
            }
        }
    }
}
