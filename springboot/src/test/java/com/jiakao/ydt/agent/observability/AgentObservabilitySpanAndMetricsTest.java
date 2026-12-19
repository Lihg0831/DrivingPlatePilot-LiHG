package com.jiakao.ydt.agent.observability;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryReplayService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.jdbc.BadSqlGrammarException;
import reactor.core.publisher.Flux;

import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SPEC-03 M1 (T3-1 ~ T3-3) TDD RED tests:
 * - AgentTrajectoryEvent 31-component canonical + legacy compatibility + historical 24-field JSON deserialization
 * - Paired monotonic spans, failure end spans, truncation at 200, dual-stream separation
 * - Token & tool call aggregation (PROVIDER/ESTIMATE/MIXED, cachedTokens null vs 0, firstFeedbackMs stream vs blocking)
 * - TrajectoryReplayService ignoring SPAN events
 * - Thread pool read-only snapshot accessors
 * - AiAgentRunService schema-lag BadSqlGrammarException fallback & single terminal UPDATE
 */
class AgentObservabilitySpanAndMetricsTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    @BeforeAll
    static void initMyBatisPlusTableInfo() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "obs-test");
        assistant.setCurrentNamespace(AgentObservabilitySpanAndMetricsTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
    }

    @Test
    void trajectoryEventSupports31FieldsLegacyConstructorsAndHistorical24FieldDeserialization() throws Exception {
        // 31-component canonical constructor
        AgentTrajectoryEvent spanEvent = new AgentTrajectoryEvent(
                0, AgentTrajectoryEvent.SPAN, 42L, "student_driving_graph", "STUDENT",
                "fact_expert", "qwen-plus", 1, 2, "", "", 0, "", 0, "", 100, 50, 150,
                AgentTrajectoryEvent.USAGE_PROVIDER, "student_fact_digest", 123L,
                "开始取证", List.of(), false,
                AgentTrajectoryEvent.SPAN_EXPERT, "sp-1", "sp-0", 15L,
                AgentTrajectoryEvent.SPAN_STARTED, "", 32);

        assertThat(spanEvent.spanType()).isEqualTo("EXPERT");
        assertThat(spanEvent.spanId()).isEqualTo("sp-1");
        assertThat(spanEvent.parentSpanId()).isEqualTo("sp-0");
        assertThat(spanEvent.startedAtMs()).isEqualTo(15L);
        assertThat(spanEvent.status()).isEqualTo("STARTED");
        assertThat(spanEvent.errorCategory()).isEmpty();
        assertThat(spanEvent.cachedTokens()).isEqualTo(32);

        // Legacy 24-component constructor delegates safely
        AgentTrajectoryEvent legacy24 = new AgentTrajectoryEvent(
                0, AgentTrajectoryEvent.MODEL, 42L, "student_driving_graph", "STUDENT",
                "fact_expert", "qwen-plus", 1, 0, "", "", 10, "in", 20, "out",
                10, 20, 30, AgentTrajectoryEvent.USAGE_PROVIDER, "k", 5L, "ok", List.of(), false);
        assertThat(legacy24.spanType()).isEmpty();
        assertThat(legacy24.spanId()).isEmpty();
        assertThat(legacy24.parentSpanId()).isEmpty();
        assertThat(legacy24.startedAtMs()).isNull();
        assertThat(legacy24.status()).isEmpty();
        assertThat(legacy24.errorCategory()).isEmpty();
        assertThat(legacy24.cachedTokens()).isNull();

        // Historical 24-field JSON deserialization via AiHistoryJsonCodec
        String historical24Json = """
                {
                  "seq": 0,
                  "event": "route",
                  "runId": 10,
                  "graphId": "student_driving_graph",
                  "role": "STUDENT",
                  "agent": "supervisor",
                  "model": "qwen-plus",
                  "turn": 1,
                  "llmCallIndex": 0,
                  "systemPromptHash": "abc",
                  "decision": "fact_expert",
                  "inputChars": 12,
                  "inputHash": "h1",
                  "outputChars": 8,
                  "outputHash": "h2",
                  "promptTokens": 10,
                  "completionTokens": 5,
                  "totalTokens": 15,
                  "usageSource": "provider",
                  "outputKey": "",
                  "durationMs": 42,
                  "summary": "fact_expert",
                  "toolCalls": [],
                  "degraded": false
                }
                """;
        AiHistoryJsonCodec codec = new AiHistoryJsonCodec(JSON);
        JsonNode tree = codec.readTree(historical24Json, "test");
        AgentTrajectoryEvent deserialized = codec.readObject(tree, AgentTrajectoryEvent.class, "test");
        assertThat(deserialized.spanType()).isEmpty();
        assertThat(deserialized.spanId()).isEmpty();
        assertThat(deserialized.parentSpanId()).isEmpty();
        assertThat(deserialized.status()).isEmpty();
        assertThat(deserialized.errorCategory()).isEmpty();
        assertThat(deserialized.startedAtMs()).isNull();
        assertThat(deserialized.cachedTokens()).isNull();

        // Closed-set validation
        assertThatThrownBy(() -> new AgentTrajectoryEvent(
                0, AgentTrajectoryEvent.SPAN, 1L, "g", "STUDENT", "a", "m", 0, 0, "", "", 0, "", 0, "",
                0, 0, 0, "", "", 0L, "", List.of(), false,
                "INVALID_SPAN", "sp-1", "", 0L, "STARTED", "", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentTrajectoryEvent(
                0, AgentTrajectoryEvent.SPAN, 1L, "g", "STUDENT", "a", "m", 0, 0, "", "", 0, "", 0, "",
                0, 0, 0, "", "", 0L, "", List.of(), false,
                "ROUTE", "sp-1", "", 0L, "UNKNOWN_STATUS", "", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recorderMaintainsDualStreamsPairedSpansRedactionAndTruncationAt200() {
        long origin = System.nanoTime();
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.useTimelineOrigin(origin, 12L);
        recorder.useRunId(77L);

        // Emit paired spans across all 8 span types, including nested TOOL inside EXPERT and FAILED span
        var q = recorder.beginSpan(AgentTrajectoryEvent.SPAN_QUEUE, "async_queue", "", "排队等待 12ms");
        recorder.endSpan(q, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "排队完成");

        var route = recorder.beginSpan(AgentTrajectoryEvent.SPAN_ROUTE, "supervisor", "", "路由开始");
        recorder.beginTurn(1);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus",
                "sys", "in", "{\"agent\":\"fact_expert\"}",
                AgentTrajectoryRecorder.UsageReport.provider(20, 5), 10L, "fact_expert", "");
        recorder.endSpan(route, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "路由 -> fact_expert");

        var expert = recorder.beginSpan(AgentTrajectoryEvent.SPAN_EXPERT, "fact_expert", "",
                "专家取证 13800138000 Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc");
        assertThat(recorder.currentSpanId()).isEqualTo(expert.spanId());

        var tool = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "MOCK_EXAM_STATS",
                recorder.currentSpanId(), "调用工具");
        recorder.recordTool("MOCK_EXAM_STATS", "{}", false, "");
        recorder.endSpan(tool, AgentTrajectoryEvent.SPAN_FAILED, "TOOL_ERROR", "工具超时");
        assertThat(recorder.currentSpanId()).isEqualTo(expert.spanId());
        recorder.endSpan(expert, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "专家完成");
        assertThat(recorder.currentSpanId()).isEmpty();

        // Standard graph stream stays gapless seq=0..n-1 with zero SPAN events
        assertThat(recorder.events()).hasSize(2);
        assertThat(recorder.events()).extracting(AgentTrajectoryEvent::seq).containsExactly(0, 1);
        assertThat(recorder.events()).noneMatch(e -> AgentTrajectoryEvent.SPAN.equals(e.event()));

        // Span stream contains paired STARTED/terminal events and redacts secrets
        List<AgentTrajectoryEvent> spans = recorder.spanEvents();
        assertThat(spans).hasSize(8);
        assertThat(spans).allMatch(e -> AgentTrajectoryEvent.SPAN.equals(e.event()));
        assertThat(spans.get(4).summary()).doesNotContain("13800138000", "eyJhbGciOiJIUzI1NiJ9");
        assertThat(spans.get(5).parentSpanId()).isEqualTo(expert.spanId());
        assertThat(spans.get(6).spanId()).isEqualTo(tool.spanId());
        assertThat(spans.get(6).status()).isEqualTo(AgentTrajectoryEvent.SPAN_FAILED);
        assertThat(spans.get(6).errorCategory()).isEqualTo("TOOL_ERROR");
        assertThat(spans.get(6).durationMs()).isNotNegative();

        // Replay service ignores SPAN events even if given persistedEvents()
        TrajectoryReplayService replay = new TrajectoryReplayService();
        List<AgentTrajectoryEvent> persisted = recorder.persistedEvents();
        assertThat(persisted).hasSize(10);
        assertThat(replay.renderLines(persisted)).hasSize(2);
        assertThat(replay.replay(persisted).steps()).hasSize(2);

        // Truncation at MAX_SPAN_EVENTS (200)
        AgentTrajectoryRecorder capped = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        AgentTrajectoryRecorder.SpanHandle lastStarted = null;
        for (int i = 0; i < 150; i++) {
            var h = capped.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "T" + i, "", "s");
            if (capped.spanEvents().size() == AgentTrajectoryRecorder.MAX_SPAN_EVENTS - 1) {
                lastStarted = h;
            }
            capped.endSpan(h, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "e");
        }
        assertThat(capped.spanEvents()).hasSize(AgentTrajectoryRecorder.MAX_SPAN_EVENTS);
        AgentTrajectoryEvent prev = capped.spanEvents().get(AgentTrajectoryRecorder.MAX_SPAN_EVENTS - 2);
        AgentTrajectoryEvent last = capped.spanEvents().get(AgentTrajectoryRecorder.MAX_SPAN_EVENTS - 1);
        assertThat(last.spanId()).isEqualTo("sp-truncated");
        assertThat(last.summary()).isEqualTo("trajectory truncated");
        assertThat(last.decision()).isEqualTo("TRAJECTORY_TRUNCATED");
        assertThat(last.status()).isEqualTo(AgentTrajectoryEvent.SPAN_SKIPPED);
        if (lastStarted != null) {
            assertThat(prev.spanId()).isEqualTo(lastStarted.spanId());
            assertThat(prev.status()).isEqualTo(AgentTrajectoryEvent.SPAN_STARTED);
        }
    }

    @Test
    void tracedChatModelAndRecorderAggregateMixedUsageCachedTokensAndFirstFeedback() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        long workerStart = System.nanoTime() - Duration.ofMillis(20).toNanos();
        recorder.useTimelineOrigin(workerStart, null);
        recorder.markWorkerStarted(workerStart);

        // 1) Provider call with cachedTokens in nativeUsage (prompt_tokens_details.cached_tokens)
        ChatModel providerWithCache = stubModel(
                usageWithNative(100, 40, Map.of("prompt_tokens_details", Map.of("cached_tokens", 64))),
                "ok-1");
        TracedChatModel model1 = new TracedChatModel(providerWithCache, "qwen-plus");
        model1.call(new Prompt("p1"), new AgentModelCallScope(
                "student_driving_graph", "STUDENT", "supervisor", AgentTrajectoryEvent.ROUTE, recorder));

        // Blocking call leaves firstFeedbackMs null
        assertThat(recorder.metricsSnapshot(false, null).firstFeedbackMs()).isNull();

        // 2) Provider call WITHOUT cachedTokens -> cachedTokens on event must be null (not 0)
        ChatModel providerWithoutCache = stubModel(usageWithNative(50, 20, Map.of()), "ok-2");
        TracedChatModel model2 = new TracedChatModel(providerWithoutCache, "qwen-plus");
        model2.call(new Prompt("p2"), new AgentModelCallScope(
                "student_driving_graph", "STUDENT", "fact_expert", AgentTrajectoryEvent.MODEL, recorder));
        assertThat(recorder.events().get(1).cachedTokens()).isNull();

        // 3) Streaming call without usage -> ESTIMATE, and sets firstFeedbackMs >= 0
        ChatModel streamingNoUsage = stubModel(null, "请优先复习交通标志和交警手势高频错题。");
        TracedChatModel model3 = new TracedChatModel(streamingNoUsage, "qwen-plus");
        model3.stream(new Prompt("请帮我规划科目一接下来两周的学习重点和错题复习计划"), new AgentModelCallScope(
                "student_driving_graph", "STUDENT", "author", AgentTrajectoryEvent.MODEL, recorder))
                .blockLast();

        // Tool call recorded
        recorder.recordTool("WRONG_BOOK", "{}", true, "ok");

        AgentRunMetrics metrics = recorder.metricsSnapshot(true, "maxRounds");
        assertThat(metrics.llmCalls()).isEqualTo(3);
        assertThat(metrics.toolCalls()).isEqualTo(1);
        assertThat(metrics.inputTokens()).isGreaterThan(150L);
        assertThat(metrics.outputTokens()).isGreaterThan(60L);
        assertThat(metrics.cachedTokens()).isEqualTo(64L);
        assertThat(metrics.usageSource()).isEqualTo("MIXED");
        assertThat(metrics.firstFeedbackMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        assertThat(metrics.degradedReasonCode()).isEqualTo("MAX_ROUNDS");

        // When no provider supplies cachedTokens at all -> cachedTokens in snapshot MUST be null
        AgentTrajectoryRecorder noCacheRecorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        model2.call(new Prompt("p"), new AgentModelCallScope(
                "student_driving_graph", "STUDENT", "fact_expert", AgentTrajectoryEvent.MODEL, noCacheRecorder));
        AgentRunMetrics noCacheMetrics = noCacheRecorder.metricsSnapshot(false, null);
        assertThat(noCacheMetrics.usageSource()).isEqualTo("PROVIDER");
        assertThat(noCacheMetrics.cachedTokens()).isNull();
        assertThat(noCacheMetrics.degradedReasonCode()).isNull();

        // Zero LLM calls (e.g. NO_DATA short-circuit) -> usageSource is null
        AgentTrajectoryRecorder emptyRecorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        AgentRunMetrics emptyMetrics = emptyRecorder.metricsSnapshot(false, null);
        assertThat(emptyMetrics.llmCalls()).isZero();
        assertThat(emptyMetrics.usageSource()).isNull();
        assertThat(emptyMetrics.cachedTokens()).isNull();
    }

    @Test
    void threadPoolMonitoringAccessorsExposeReadOnlySnapshots() {
        AgentModelInvoker.PoolStats invokerStats = AgentModelInvoker.DeadlineAwareInvoker.poolStats();
        assertThat(invokerStats.maxPoolSize()).isEqualTo(32);
        assertThat(invokerStats.activeCount()).isGreaterThanOrEqualTo(0);
        assertThat(invokerStats.poolSize()).isGreaterThanOrEqualTo(0);
        assertThat(invokerStats.queueSize()).isGreaterThanOrEqualTo(0);
        assertThat(invokerStats.largestPoolSize()).isGreaterThanOrEqualTo(0);

        AgentGraphAsyncExecutor executor = new AgentGraphAsyncExecutor(
                mock(AgentGraphExecutionService.class), new AiAgentProperties());
        assertThat(executor.activeWorkerCount()).isGreaterThanOrEqualTo(0);
        assertThat(executor.largestPoolSize()).isGreaterThanOrEqualTo(0);
        executor.shutdown();
    }

    @Test
    void runServiceFallsBackGracefullyOnUnknownColumnDuringStartCompleteAndFailAndFiltersSpanEventsInDetail() {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        AiAgentRunService service = new AiAgentRunService(mapper, new AiHistoryJsonCodec(JSON));
        SecurityUser student = new SecurityUser(7L, "stu", "", "STUDENT", null, true);

        // start(..., queuedAt) retries without queuedAt when Unknown column occurs
        AtomicInteger insertCalls = new AtomicInteger();
        when(mapper.insert(any())).thenAnswer(inv -> {
            BizAiAgentRun row = inv.getArgument(0);
            if (insertCalls.getAndIncrement() == 0 && row.getQueuedAt() != null) {
                throw new BadSqlGrammarException("insert", "INSERT ...",
                        new SQLSyntaxErrorException("Unknown column 'queued_at' in 'field list'"));
            }
            row.setId(101L);
            return 1;
        });

        LocalDateTime queuedAt = LocalDateTime.now();
        long runId = service.start(student, "STUDENT_DRIVING", "t", Map.of("subject", 1),
                10_000L, 60_000L, "student_driving_graph", null, queuedAt);
        assertThat(runId).isEqualTo(101L);
        verify(mapper, times(2)).insert(any());

        // complete(..., AgentRunMetrics) retries without new columns on Unknown column (AC-03-02)
        BizAiAgentRun runningRow = new BizAiAgentRun();
        runningRow.setId(101L);
        runningRow.setUserId(7L);
        runningRow.setRoleCode("STUDENT");
        runningRow.setAgentType("STUDENT_DRIVING");
        runningRow.setStatus("RUNNING");
        runningRow.setStartedAt(LocalDateTime.now().minusSeconds(1));
        when(mapper.selectOne(any())).thenReturn(runningRow);

        AtomicInteger updateCalls = new AtomicInteger();
        when(mapper.update(any(), any(Wrapper.class))).thenAnswer(inv -> {
            BizAiAgentRun patch = inv.getArgument(0);
            if (updateCalls.getAndIncrement() == 0 && patch.getLlmCalls() != null) {
                throw new BadSqlGrammarException("update", "UPDATE ...",
                        new SQLSyntaxErrorException("Unknown column 'llm_calls' in 'field list'"));
            }
            return 1;
        });

        AgentRunMetrics metrics = new AgentRunMetrics(
                queuedAt, 15L, null, 3, 1, 100L, 50L, null, "PROVIDER", null);
        service.complete(student, 101L, Map.of("delivery", "ok"), List.of(),
                false, "summary", "student_driving_graph", null, List.of(), metrics);
        verify(mapper, times(2)).update(any(), any(Wrapper.class));

        // fail(..., AgentRunMetrics) also retries without new columns on Unknown column
        AtomicInteger failUpdateCalls = new AtomicInteger();
        when(mapper.update(any(), any(Wrapper.class))).thenAnswer(inv -> {
            BizAiAgentRun patch = inv.getArgument(0);
            if (failUpdateCalls.getAndIncrement() == 0 && patch.getDegradedReasonCode() != null) {
                throw new BadSqlGrammarException("update", "UPDATE ...",
                        new SQLSyntaxErrorException("Unknown column 'degraded_reason_code' in 'field list'"));
            }
            return 1;
        });
        service.fail(student, 101L, "TIMEOUT", "超时", List.of(),
                "student_driving_graph", List.of(),
                new AgentRunMetrics(queuedAt, 15L, null, 0, 0, 0L, 0L, null, null, "TIMEOUT"));
        verify(mapper, times(4)).update(any(), any(Wrapper.class));

        // detail() filters out SPAN events so AiAgentRunDetail.trajectory() stays untouched
        AgentTrajectoryRecorder rec = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        var sp = rec.beginSpan(AgentTrajectoryEvent.SPAN_ROUTE, "supervisor", "", "s");
        rec.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus",
                "s", "i", "o", AgentTrajectoryRecorder.UsageReport.provider(10, 5), 5L, "FINISH", "");
        rec.endSpan(sp, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "e");

        BizAiAgentRun stored = new BizAiAgentRun();
        stored.setId(101L);
        stored.setUserId(7L);
        stored.setRoleCode("STUDENT");
        stored.setAgentType("STUDENT_DRIVING");
        stored.setStatus("SUCCEEDED");
        stored.setDegraded(false);
        stored.setRequestJson("{\"graphId\":\"student_driving_graph\"}");
        stored.setResultJson("{\"delivery\":\"# ok\"}");
        stored.setTrajectoryJson(new AiHistoryJsonCodec(JSON).writeTrajectory(rec.persistedEvents()));
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(stored);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);

        AiAgentRunDetail studentDetail = service.detail(student, 101L);
        assertThat(studentDetail.trajectory()).isEmpty();
        assertThat(studentDetail.graphId()).isNull();

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        BizAiAgentRun adminStored = new BizAiAgentRun();
        adminStored.setId(102L);
        adminStored.setUserId(1L);
        adminStored.setRoleCode("ADMIN");
        adminStored.setAgentType("ADMIN_GOVERNANCE");
        adminStored.setStatus("SUCCEEDED");
        adminStored.setDegraded(false);
        adminStored.setRequestJson("{\"graphId\":\"admin_governance_graph\"}");
        adminStored.setResultJson("{\"delivery\":\"# ok\"}");
        adminStored.setTrajectoryJson(new AiHistoryJsonCodec(JSON).writeTrajectory(rec.persistedEvents()));
        when(mapper.selectOne(any())).thenReturn(adminStored);

        AiAgentRunDetail adminDetail = service.detail(admin, 102L);
        assertThat(adminDetail.trajectory()).hasSize(1);
        assertThat(adminDetail.trajectory().get(0).event()).isEqualTo(AgentTrajectoryEvent.ROUTE);
    }

    @Test
    void noDataExecutionCompletesWithoutNpeAndRecordsPersistAndQueueSpansAndMetrics() {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        when(mapper.insert(any())).thenAnswer(inv -> {
            BizAiAgentRun row = inv.getArgument(0);
            row.setId(202L);
            return 1;
        });
        BizAiAgentRun runningRow = new BizAiAgentRun();
        runningRow.setId(202L);
        runningRow.setUserId(11L);
        runningRow.setRoleCode("COACH");
        runningRow.setAgentType("COACH_TEACHING");
        runningRow.setStatus("RUNNING");
        runningRow.setStartedAt(LocalDateTime.now().minusSeconds(1));
        when(mapper.selectOne(any())).thenReturn(runningRow);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);

        AiAgentRunService realRunService = new AiAgentRunService(mapper, new AiHistoryJsonCodec(JSON));
        AiAgentProperties props = new AiAgentProperties();
        props.setEnabled(true);
        props.getRoleAgents().setEnabled(true);
        props.getRoleAgents().setCoachEnabled(true);

        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of());
        com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle emptyBundle =
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle(
                        com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType.TEACHING_PLAN,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.now());
        RoleAgentTool emptyCoachTool = new RoleAgentTool() {
            @Override
            public String name() {
                return "COACH_FACTS";
            }

            @Override
            public RoleAgentType owner() {
                return RoleAgentType.COACH_TEACHING;
            }

            @Override
            public com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle execute(RoleAgentToolContext ctx) {
                return emptyBundle;
            }
        };
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of(emptyCoachTool));
        AgentScopeResolver scopes = mock(AgentScopeResolver.class);
        when(scopes.resolve(any())).thenReturn(new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 7L, "本人名下且同校的报名学员"));
        TracedChatModel unusedModel = new TracedChatModel(
                stubModel(null, "unused"), AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        String yaml = """
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: 调度者
                      instruction: 决定下一步
                      allowed_targets: [coach_expert, coach_author, FINISH]
                    experts:
                      - name: coach_expert
                        description: 教练取证专家
                        system_prompt: 取证专家
                        output_key: coach_digest
                        tools: [COACH_FACTS]
                        is_final_author: false
                      - name: coach_author
                        description: 教练作者
                        system_prompt: 作者
                        output_key: coach_delivery
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: 10
                      maxLlmCalls: 20
                      maxTotalTokens: 60000
                """;
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(
                        new org.springframework.core.io.ByteArrayResource(
                                yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(props)),
                unusedModel,
                new StudentAgentScopeResolver(),
                scopes,
                new GraphToolCallbackFactory(drivingTools, roleTools, JSON));

        AgentGraphExecutionService execService = new AgentGraphExecutionService(
                props,
                registry,
                unusedModel,
                new RoleAgentProfileRegistry(),
                scopes,
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                mock(RagContextAssembler.class),
                realRunService);

        SecurityUser coach = new SecurityUser(11L, "coach11", "", "COACH", 7L, true);
        AgentGraphRequest request = AgentGraphRequest.forRole(
                "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "关注学员", 30);

        AgentGraphExecutionService.Execution execution = execService.executeSync(coach, request);
        assertThat(execution.graphResult()).isNull();
        assertThat(execution.assembly()).isNull();
        assertThat(execution.recorder()).isNotNull();
        assertThat(execution.degraded()).isFalse();
        assertThat(execution.roleResponse()).isNotNull();
        assertThat(execution.roleResponse().resultState()).isEqualTo("NO_DATA");

        assertThat(execution.recorder().spanEvents())
                .extracting(AgentTrajectoryEvent::spanType, AgentTrajectoryEvent::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(AgentTrajectoryEvent.SPAN_PERSIST, AgentTrajectoryEvent.SPAN_STARTED),
                        org.assertj.core.groups.Tuple.tuple(AgentTrajectoryEvent.SPAN_PERSIST, AgentTrajectoryEvent.SPAN_SUCCEEDED));

        AgentRunMetrics metrics = execution.recorder().metricsSnapshot(false, null);
        assertThat(metrics.llmCalls()).isZero();
        assertThat(metrics.toolCalls()).isZero();
        assertThat(metrics.usageSource()).isNull();
        assertThat(metrics.cachedTokens()).isNull();

        ArgumentCaptor<BizAiAgentRun> patchCaptor = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patchCaptor.capture(), any(Wrapper.class));
        assertThat(patchCaptor.getValue().getLlmCalls()).isZero();
        assertThat(patchCaptor.getValue().getUsageSource()).isNull();
        assertThat(patchCaptor.getValue().getTrajectoryJson()).contains("\"spanType\":\"PERSIST\"");
    }

    @Test
    void enforcePersistedCharBudgetTrimsSpansFirstThenOldestNonFinalizeEvents() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus",
                "step1", "in1", "out1", AgentTrajectoryRecorder.UsageReport.provider(10, 5), 5L, "fact_expert", "");
        recorder.recordModel(AgentTrajectoryEvent.MODEL, "fact_expert", "qwen-plus",
                "step2 " + "x".repeat(400), "in2", "out2",
                AgentTrajectoryRecorder.UsageReport.provider(10, 5), 5L, "FINISH", "");
        for (int i = 0; i < 20; i++) {
            var sp = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "TOOL_" + i, "", "summary " + "y".repeat(200));
            recorder.endSpan(sp, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "done " + "z".repeat(200));
        }
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "final_author", "qwen-plus",
                "in", "done", null, 0L, "FINISH");

        List<AgentTrajectoryEvent> full = recorder.persistedEvents();
        String fullJson = JSON.writeValueAsString(full);

        // 1) Budget smaller than full JSON but enough for graph events + some spans -> trims SPAN events with marker
        int spanTrimBudget = fullJson.length() / 2;
        List<AgentTrajectoryEvent> spanTrimmed = AgentTrajectoryRecorder.enforcePersistedCharBudget(full, spanTrimBudget);
        assertThat(JSON.writeValueAsString(spanTrimmed).length()).isLessThanOrEqualTo(spanTrimBudget);
        assertThat(spanTrimmed).anyMatch(e -> AgentTrajectoryEvent.SPAN.equals(e.event())
                && "sp-truncated".equals(e.spanId())
                && "TRAJECTORY_TRUNCATED".equals(e.decision()));
        assertThat(spanTrimmed).anyMatch(e -> AgentTrajectoryEvent.FINALIZE.equals(e.event()));

        // 2) Tighter budget that forces dropping oldest non-FINALIZE graph events while keeping FINALIZE
        int tightBudget = 1_500;
        List<AgentTrajectoryEvent> tightTrimmed = AgentTrajectoryRecorder.enforcePersistedCharBudget(full, tightBudget);
        assertThat(JSON.writeValueAsString(tightTrimmed).length()).isLessThanOrEqualTo(tightBudget);
        assertThat(tightTrimmed).anyMatch(e -> AgentTrajectoryEvent.FINALIZE.equals(e.event()));
    }

    @Test
    void trajectoryRecorderSupportsConcurrentSpanAndModelWritesWithoutLostEvents() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        int threads = 8;
        int iterations = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    for (int i = 0; i < iterations; i++) {
                        var sp = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "T_" + tid + "_" + i, "", "s");
                        recorder.recordModel(AgentTrajectoryEvent.MODEL, "expert_" + tid, "qwen-plus",
                                "ok", "in", "out", AgentTrajectoryRecorder.UsageReport.provider(2, 1), 1L, "", "k");
                        recorder.endSpan(sp, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "e");
                    }
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        List<AgentTrajectoryEvent> graphEvents = recorder.events();
        assertThat(graphEvents).hasSize(threads * iterations);
        for (int i = 0; i < graphEvents.size(); i++) {
            assertThat(graphEvents.get(i).seq()).isEqualTo(i);
        }

        List<AgentTrajectoryEvent> spans = recorder.spanEvents();
        assertThat(spans).hasSize(threads * iterations * 2);
        for (int i = 0; i < spans.size(); i++) {
            assertThat(spans.get(i).seq()).isEqualTo(i);
        }
    }

    @Test
    void executionRunFallsBackToNullTrajectoryWhenTrajectorySerializationExceedsStorageLimit() {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        when(mapper.insert(any())).thenAnswer(inv -> {
            BizAiAgentRun row = inv.getArgument(0);
            row.setId(303L);
            return 1;
        });
        BizAiAgentRun runningRow = new BizAiAgentRun();
        runningRow.setId(303L);
        runningRow.setUserId(11L);
        runningRow.setRoleCode("COACH");
        runningRow.setAgentType("COACH_TEACHING");
        runningRow.setStatus("RUNNING");
        runningRow.setStartedAt(LocalDateTime.now().minusSeconds(1));
        when(mapper.selectOne(any())).thenReturn(runningRow);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);

        AiHistoryJsonCodec failingCodec = new AiHistoryJsonCodec(JSON) {
            @Override
            public String writeTrajectory(Object events) {
                throw new BusinessException("Agent 轨迹超过存储上限");
            }
        };
        AiAgentRunService realRunService = new AiAgentRunService(mapper, failingCodec);
        AiAgentProperties props = new AiAgentProperties();
        props.setEnabled(true);
        props.getRoleAgents().setEnabled(true);
        props.getRoleAgents().setCoachEnabled(true);

        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of());
        com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle emptyBundle =
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle(
                        com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType.TEACHING_PLAN,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.now());
        RoleAgentTool emptyCoachTool = new RoleAgentTool() {
            @Override
            public String name() {
                return "COACH_FACTS";
            }

            @Override
            public RoleAgentType owner() {
                return RoleAgentType.COACH_TEACHING;
            }

            @Override
            public com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle execute(RoleAgentToolContext ctx) {
                return emptyBundle;
            }
        };
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of(emptyCoachTool));
        AgentScopeResolver scopes = mock(AgentScopeResolver.class);
        when(scopes.resolve(any())).thenReturn(new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 7L, "本人名下且同校的报名学员"));
        TracedChatModel unusedModel = new TracedChatModel(
                stubModel(null, "unused"), AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        String yaml = """
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: 调度者
                      instruction: 决定下一步
                      allowed_targets: [coach_expert, coach_author, FINISH]
                    experts:
                      - name: coach_expert
                        description: 教练取证专家
                        system_prompt: 取证专家
                        output_key: coach_digest
                        tools: [COACH_FACTS]
                        is_final_author: false
                      - name: coach_author
                        description: 教练作者
                        system_prompt: 作者
                        output_key: coach_delivery
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: 10
                      maxLlmCalls: 20
                      maxTotalTokens: 60000
                """;
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(
                        new org.springframework.core.io.ByteArrayResource(
                                yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(props)),
                unusedModel,
                new StudentAgentScopeResolver(),
                scopes,
                new GraphToolCallbackFactory(drivingTools, roleTools, JSON));

        AgentGraphExecutionService execService = new AgentGraphExecutionService(
                props,
                registry,
                unusedModel,
                new RoleAgentProfileRegistry(),
                scopes,
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                mock(RagContextAssembler.class),
                realRunService);

        SecurityUser coach = new SecurityUser(11L, "coach11", "", "COACH", 7L, true);
        AgentGraphRequest request = AgentGraphRequest.forRole(
                "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "关注学员", 30);

        AgentGraphExecutionService.Execution execution = execService.executeSync(coach, request);
        assertThat(execution.roleResponse()).isNotNull();
        assertThat(execution.roleResponse().resultState()).isEqualTo("NO_DATA");

        ArgumentCaptor<BizAiAgentRun> patchCaptor = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patchCaptor.capture(), any(Wrapper.class));
        assertThat(patchCaptor.getValue().getStatus()).isEqualTo("SUCCEEDED");
        assertThat(patchCaptor.getValue().getTrajectoryJson()).isNull();
        assertThat(patchCaptor.getValue().getLlmCalls()).isZero();
    }

    @Test
    void sensitiveDataPolicyRedactsBareBearerRawSqlAndJavaStackTraces() {
        String raw = """
                Bearer bareToken_abc123.def456
                ### SQL: SELECT id, phone FROM sys_user WHERE id = 1
                SELECT username, password FROM biz_student WHERE status = 1
                INSERT INTO biz_user(username, password) VALUES ('a', 'b')
                UPDATE biz_user SET password='secret' WHERE id=1
                DELETE FROM biz_user WHERE id=1
                java.lang.RuntimeException: boom
                \tat com.jiakao.ydt.service.impl.SecretServiceImpl.run(SecretServiceImpl.java:42)
                Caused by: java.sql.SQLSyntaxErrorException: Unknown column 'secret_col'
                建议优先复习科目一交通标志与交警手势高频错题。
                """;
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw);
        assertThat(redacted).doesNotContain(
                "bareToken_abc123",
                "### SQL:",
                "SELECT id, phone FROM sys_user",
                "SELECT username, password FROM biz_student",
                "INSERT INTO biz_user",
                "UPDATE biz_user SET",
                "DELETE FROM biz_user",
                "SecretServiceImpl.java:42",
                "Caused by:",
                "SQLSyntaxErrorException");
        assertThat(redacted).contains("[已隐藏]");
        assertThat(redacted).contains("建议优先复习科目一交通标志与交警手势高频错题。");
    }

    private static Usage usageWithNative(int prompt, int completion, Object nativeUsage) {
        return new Usage() {
            @Override
            public Integer getPromptTokens() {
                return prompt;
            }

            @Override
            public Integer getCompletionTokens() {
                return completion;
            }

            @Override
            public Object getNativeUsage() {
                return nativeUsage;
            }
        };
    }

    private static ChatModel stubModel(Usage usage, String reply) {
        ChatResponse response = usage == null
                ? new ChatResponse(List.of(new Generation(new AssistantMessage(reply))))
                : new ChatResponse(
                        List.of(new Generation(new AssistantMessage(reply))),
                        ChatResponseMetadata.builder().usage(usage).build());
        return new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return response;
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.just(response);
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("qwen-plus").build();
            }
        };
    }
}
