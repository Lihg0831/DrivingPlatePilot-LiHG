package com.jiakao.ydt.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.LocalAgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.graph.async.RedisAgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.controller.QuestionController;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.lifecycle.TableLifecycleArchiverService;
import com.jiakao.ydt.lifecycle.TableLifecycleProperties;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.realtime.InProcessRealtimeFanout;
import com.jiakao.ydt.realtime.RedisPubSubRealtimeFanout;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.RedisLuaRateLimitCounterStore;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.util.AmapSigUtil;
import jakarta.servlet.FilterChain;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 包 6 Gate 2 对抗性边界、并发、安全、依赖去重与 DDL/实体一致性探针测试。
 */
class Pkg6EdgeCaseChallengerTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    // ------------------------------------------------------------------
    // 1. DDL vs Entity & Archive INSERT-SELECT column parity
    // ------------------------------------------------------------------

    @Test
    void agentRunAndChatMessageDdlColumnsMatchEntitiesAndArchiveInsertSelect() throws Exception {
        Map<String, String> agentRunCols = new LinkedHashMap<>();
        agentRunCols.putAll(extractCreateTableColumns(
                Files.readString(MIGRATIONS_DIR.resolve("V20260729__ai_history_persistence.sql"), StandardCharsets.UTF_8),
                "biz_ai_agent_run"));
        agentRunCols.putAll(extractAlterAddColumns(
                Files.readString(MIGRATIONS_DIR.resolve("V20260916__agent_graph_trajectory.sql"), StandardCharsets.UTF_8),
                "biz_ai_agent_run"));
        agentRunCols.putAll(extractAlterAddColumns(
                Files.readString(MIGRATIONS_DIR.resolve("V20261124__agent_model_config.sql"), StandardCharsets.UTF_8),
                "biz_ai_agent_run"));
        agentRunCols.putAll(extractAlterAddColumns(
                Files.readString(MIGRATIONS_DIR.resolve("V20261208__agent_run_metrics.sql"), StandardCharsets.UTF_8),
                "biz_ai_agent_run"));

        String v20261235 = Files.readString(
                MIGRATIONS_DIR.resolve("V20261235__saas_pkg6_scaling_lease_and_lifecycle.sql"),
                StandardCharsets.UTF_8);
        agentRunCols.putAll(extractAlterAddColumns(v20261235, "biz_ai_agent_run"));

        Map<String, String> agentRunArchiveCols = extractCreateTableColumns(v20261235, "biz_ai_agent_run_archive");
        assertThat(agentRunArchiveCols).containsKey("source_id").containsKey("archived_at");
        for (Map.Entry<String, String> entry : agentRunCols.entrySet()) {
            String targetCol = "id".equals(entry.getKey()) ? "source_id" : entry.getKey();
            assertThat(agentRunArchiveCols)
                    .as("biz_ai_agent_run_archive must contain column %s", targetCol)
                    .containsKey(targetCol);
            assertThat(normalizeTypeForArchive(agentRunArchiveCols.get(targetCol)))
                    .as("Archive type parity for biz_ai_agent_run.%s", targetCol)
                    .isEqualTo(normalizeTypeForArchive(entry.getValue()));
        }

        // Verify TableInfoHelper entity column parity for BizAiAgentRun
        TableInfo runInfo = resolveTableInfo(BizAiAgentRun.class);
        assertThat(runInfo.getTableName()).isEqualTo("biz_ai_agent_run");
        Set<String> runEntityCols = new java.util.LinkedHashSet<>();
        runEntityCols.add(runInfo.getKeyColumn());
        for (TableFieldInfo field : runInfo.getFieldList()) {
            runEntityCols.add(field.getColumn());
            if (field.getColumn().startsWith("lease_")) {
                assertThat(field.isSelect())
                        .as("Schema-lag safety: %s must have select=false", field.getColumn())
                        .isFalse();
            }
        }
        assertThat(runEntityCols).containsExactlyInAnyOrderElementsOf(agentRunCols.keySet());

        // Verify BizAiAgentRunMapper.archiveBatchByIds INSERT-SELECT columns match DDL
        Method agentArchiveMethod = BizAiAgentRunMapper.class.getMethod("archiveBatchByIds", List.class, LocalDateTime.class);
        String agentInsertSql = String.join(" ", agentArchiveMethod.getAnnotation(Insert.class).value());
        List<String> agentInsertTargets = extractInsertColumns(agentInsertSql, "biz_ai_agent_run_archive");
        List<String> agentSelectCols = extractSelectColumnsBeforeFrom(agentInsertSql, "biz_ai_agent_run");
        assertThat(agentInsertTargets).hasSameSizeAs(agentSelectCols);
        assertThat(agentInsertTargets).containsExactlyInAnyOrderElementsOf(agentRunArchiveCols.keySet());
        for (String sel : agentSelectCols) {
            if (!"#{archivedAt}".equals(sel)) {
                assertThat(agentRunCols).containsKey(sel);
            }
        }

        // Verify biz_chat_message & biz_chat_message_archive parity
        String v20261225 = Files.readString(
                MIGRATIONS_DIR.resolve("V20261225__multi_role_im_and_feedback.sql"),
                StandardCharsets.UTF_8);
        Map<String, String> chatCols = extractCreateTableColumns(v20261225, "biz_chat_message");
        Map<String, String> chatArchiveCols = extractCreateTableColumns(v20261235, "biz_chat_message_archive");
        assertThat(chatArchiveCols).containsKey("source_id").containsKey("archived_at");
        for (Map.Entry<String, String> entry : chatCols.entrySet()) {
            String targetCol = "id".equals(entry.getKey()) ? "source_id" : entry.getKey();
            assertThat(chatArchiveCols).containsKey(targetCol);
            assertThat(normalizeTypeForArchive(chatArchiveCols.get(targetCol)))
                    .isEqualTo(normalizeTypeForArchive(entry.getValue()));
        }

        TableInfo chatInfo = resolveTableInfo(BizChatMessage.class);
        assertThat(chatInfo.getTableName()).isEqualTo("biz_chat_message");
        Set<String> chatEntityCols = new java.util.LinkedHashSet<>();
        chatEntityCols.add(chatInfo.getKeyColumn());
        for (TableFieldInfo field : chatInfo.getFieldList()) {
            chatEntityCols.add(field.getColumn());
        }
        assertThat(chatEntityCols).containsExactlyInAnyOrderElementsOf(chatCols.keySet());

        Method chatArchiveMethod = BizChatMessageMapper.class.getMethod("archiveBatchByIds", List.class, LocalDateTime.class);
        String chatInsertSql = String.join(" ", chatArchiveMethod.getAnnotation(Insert.class).value());
        List<String> chatInsertTargets = extractInsertColumns(chatInsertSql, "biz_chat_message_archive");
        List<String> chatSelectCols = extractSelectColumnsBeforeFrom(chatInsertSql, "biz_chat_message");
        assertThat(chatInsertTargets).hasSameSizeAs(chatSelectCols);
        assertThat(chatInsertTargets).containsExactlyInAnyOrderElementsOf(chatArchiveCols.keySet());
        for (String sel : chatSelectCols) {
            if (!"#{archivedAt}".equals(sel)) {
                assertThat(chatCols).containsKey(sel);
            }
        }
    }

    // ------------------------------------------------------------------
    // 2. Distributed SPI fault tolerance
    // ------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void redisRateLimitFallsBackToInMemoryOnRedisConnectionFailureAndRespectsCooldown() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenThrow(new RedisConnectionFailureException("Connection refused: 6379"));

        InMemoryRateLimitCounterStore fallback = new InMemoryRateLimitCounterStore();
        RedisLuaRateLimitCounterStore store = new RedisLuaRateLimitCounterStore(brokenRedis, fallback);

        assertThat(store.tryAcquire("rl:pub:login:1.2.3.4", 2, Duration.ofMillis(200))).isTrue();
        assertThat(store.tryAcquire("rl:pub:login:1.2.3.4", 2, Duration.ofMillis(200))).isTrue();
        assertThat(store.tryAcquire("rl:pub:login:1.2.3.4", 2, Duration.ofMillis(200))).isFalse();

        // Blank/null keys or non-positive limits pass cleanly without hitting Redis
        assertThat(store.tryAcquire(" ", 1, Duration.ofSeconds(10))).isTrue();
        assertThat(store.tryAcquire("rl:zero", 0, Duration.ofSeconds(10))).isTrue();

        // Cooldown prevents repeated Redis timeouts
        verify(brokenRedis, times(1)).execute(any(RedisScript.class), anyList(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisAgentAsyncCoordinatorRecoversFromFailuresAndExecutorReleasesSlotOnPrepareError() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        LocalAgentAsyncQueueCoordinator local = new LocalAgentAsyncQueueCoordinator();

        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new RedisConnectionFailureException("Redis connection lost"));
        doThrow(new RedisConnectionFailureException("Redis connection lost"))
                .when(zset).remove(anyString(), any());

        RedisAgentAsyncQueueCoordinator coordinator = new RedisAgentAsyncQueueCoordinator(redis, local);
        assertThat(coordinator.tryAcquireGlobalSlot("tok-a", 4, Duration.ofSeconds(45))).isTrue();
        // During cooldown, renew & release do not throw or hit Redis again
        coordinator.renewGlobalSlot("tok-a", Duration.ofSeconds(45));
        coordinator.releaseGlobalSlot("tok-a");
        verify(redis, times(1))
                .execute(any(RedisScript.class), anyList(), anyString(), anyString(), anyString(), anyString());
        verify(zset, never()).remove(anyString(), any());

        // Separate healthy coordinator verifies releaseGlobalSlot when prepareAsync fails
        AgentGraphExecutionService execService = mock(AgentGraphExecutionService.class);
        when(execService.prepareAsync(any(), any(), any()))
                .thenThrow(new BusinessException("非法科目"));
        AgentAsyncQueueCoordinator spyCoordinator = mock(AgentAsyncQueueCoordinator.class);
        when(spyCoordinator.tryAcquireGlobalSlot(anyString(), anyInt(), any())).thenReturn(true);

        AgentGraphAsyncExecutor executor = new AgentGraphAsyncExecutor(
                execService, new AiAgentProperties(), null, null, spyCoordinator, new ScalingProperties());
        try {
            SecurityUser student = new SecurityUser(7L, "stu7", "", "STUDENT", null, true);
            AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "科目一", 30, 1, 3);
            assertThatThrownBy(() -> executor.submit(student, req))
                    .isInstanceOf(BusinessException.class);
            verify(spyCoordinator, times(1)).releaseGlobalSlot(anyString());
            assertThat(executor.availableCapacity()).isEqualTo(executor.totalCapacity());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void redisPubSubFanoutSuppressesSelfEchoAndPushesLocallyOnRedisConnectionFailure() throws Exception {
        ChatWsSessionRegistry registry = mock(ChatWsSessionRegistry.class);
        AlertSseHub sseHub = mock(AlertSseHub.class);
        InProcessRealtimeFanout local = new InProcessRealtimeFanout(registry, sseHub);

        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        doThrow(new RedisConnectionFailureException("Redis down"))
                .when(brokenRedis).convertAndSend(anyString(), anyString());

        ScalingProperties props = new ScalingProperties();
        props.setNodeId("node-self");
        RedisPubSubRealtimeFanout fanout = new RedisPubSubRealtimeFanout(local, brokenRedis, objectMapper, props);

        ChatWsFrame frame = ChatWsFrame.of("MSG_NEW", 88L, Map.of("msgId", 9L));
        fanout.publishChatFrame(Set.of("USER:11"), frame);
        verify(registry, times(1)).sendToIdentity("USER:11", frame);

        // Self-echo suppression across all 4 channels
        fanout.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_FRAME,
                objectMapper.writeValueAsString(new RedisPubSubRealtimeFanout.ChatFrameEnvelope("node-self", Set.of("USER:11"), frame)));
        fanout.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_EVICT,
                objectMapper.writeValueAsString(new RedisPubSubRealtimeFanout.EvictEnvelope("node-self", "USER:11", "evict")));
        BizAlertNotification alert = new BizAlertNotification();
        alert.setId(5L);
        alert.setRecipientUserId(11L);
        fanout.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_ALERT_NEW,
                objectMapper.writeValueAsString(new RedisPubSubRealtimeFanout.AlertNewEnvelope("node-self", 11L, alert)));
        fanout.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_ALERT_UNREAD,
                objectMapper.writeValueAsString(new RedisPubSubRealtimeFanout.AlertUnreadEnvelope("node-self", 11L, 2L, 1L)));

        verify(registry, times(1)).sendToIdentity("USER:11", frame);
        verify(registry, never()).evictLocalIdentity(anyString(), anyString());
        verify(sseHub, never()).publishAlert(any(), any());
        verify(sseHub, never()).publishUnreadCount(any(), eq(2L), eq(1L));

        // Malformed payload does not throw
        fanout.handlePubSubMessage(RedisPubSubRealtimeFanout.CHANNEL_CHAT_FRAME, "{not-valid-json");
    }

    // ------------------------------------------------------------------
    // 3. TraceId injection & structured JSON security redaction
    // ------------------------------------------------------------------

    @Test
    void traceContextFilterRejectsInjectionPayloadsAndRestoresPriorMdcEvenOnException() throws Exception {
        TraceContextFilter filter = new TraceContextFilter();
        List<String> unsafeCandidates = List.of(
                "bad\r\nINFO forged-log",
                "bad\n\"level\":\"ERROR\"",
                "-starts-with-dash",
                "short",
                "x".repeat(65),
                "trace\u0000nullbyte",
                "trace with spaces");

        for (String bad : unsafeCandidates) {
            MDC.put(TraceMdcSupport.TRACE_ID_KEY, "prior-outer-trace-id");
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/test");
            req.addHeader(TraceMdcSupport.TRACE_ID_HEADER, bad);
            MockHttpServletResponse res = new MockHttpServletResponse();
            AtomicReference<String> insideMdc = new AtomicReference<>();

            filter.doFilter(req, res, (r, s) -> insideMdc.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY)));

            assertThat(insideMdc.get())
                    .as("Injection payload '%s' must be replaced by clean UUID", bad)
                    .matches("[a-f0-9]{32}");
            assertThat(res.getHeader(TraceMdcSupport.TRACE_ID_HEADER)).isEqualTo(insideMdc.get());
            assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isEqualTo("prior-outer-trace-id");
            MDC.clear();
        }

        // Restores prior MDC even when downstream filterChain throws
        MDC.put(TraceMdcSupport.TRACE_ID_KEY, "outer-trace-survives");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/boom");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain exploding = (r, s) -> {
            throw new IllegalStateException("downstream crash");
        };
        assertThatThrownBy(() -> filter.doFilter(req, res, exploding))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isEqualTo("outer-trace-survives");
    }

    @Test
    void structuredJsonEncoderRedactsBearerJwtApiKeysAndSecretsInJsonMode() throws Exception {
        LoggerContext context = new LoggerContext();
        LogbackMDCAdapter mdcAdapter = new LogbackMDCAdapter();
        context.setMDCAdapter(mdcAdapter);
        StructuredJsonEncoder encoder = new StructuredJsonEncoder("jiakao-ydt-test");
        encoder.setContext(context);
        encoder.start();

        Logger logger = context.getLogger("com.jiakao.ydt.security.ChallengerProbe");
        mdcAdapter.put(TraceMdcSupport.TRACE_ID_KEY, "trace-sec-001");
        try {
            String fakeJwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiI0MiJ9.signaturePartXYZ";
            RuntimeException root = new RuntimeException("db=jdbc:mysql://prod-host:3306/ydt secret=topSecret99");
            RuntimeException wrapped = new RuntimeException("call failed with sk-proj-abc123456789", root);
            LoggingEvent event = new LoggingEvent(
                    Logger.FQCN,
                    logger,
                    Level.ERROR,
                    "Auth header Bearer " + fakeJwt + " and \"password\":\"myPass123\" quote=\"x\"\nnewline",
                    wrapped,
                    null);

            String line = new String(encoder.encode(event), StandardCharsets.UTF_8);
            assertThat(line).endsWith("\n");
            String singleLine = line.substring(0, line.length() - 1);
            assertThat(singleLine).doesNotContain("\n").doesNotContain("\r");

            JsonNode json = objectMapper.readTree(singleLine);
            String msg = json.path("message").asText();
            String ex = json.path("exception").asText();
            assertThat(msg)
                    .doesNotContain(fakeJwt)
                    .doesNotContain("myPass123")
                    .contains("[已隐藏]");
            assertThat(ex)
                    .doesNotContain("sk-proj-abc123456789")
                    .doesNotContain("jdbc:mysql://")
                    .doesNotContain("topSecret99")
                    .contains("[已隐藏]");
        } finally {
            mdcAdapter.clear();
            encoder.stop();
        }
    }

    // ------------------------------------------------------------------
    // 4. Hutool removal differential probes
    // ------------------------------------------------------------------

    @Test
    void amapSigUtilMatchesReferenceMd5IncludingLeadingZeroBytes() throws Exception {
        // Precomputed MD5("a=24sec") = 0570dc2500bd617f24f778dca39202e0 (starts with 0x05 byte!)
        Map<String, Object> leadingZeroParams = new LinkedHashMap<>();
        leadingZeroParams.put("a", 24);
        leadingZeroParams.put("empty", "");
        leadingZeroParams.put("nullable", null);
        leadingZeroParams.put("sig", "should-be-ignored");

        String sig = AmapSigUtil.sign(leadingZeroParams, "sec");
        assertThat(sig)
                .hasSize(32)
                .isEqualTo("0570dc2500bd617f24f778dca39202e0")
                .startsWith("05");

        // Differential check against independent MessageDigest + sorted key=value&...
        Map<String, Object> multiParams = new LinkedHashMap<>();
        multiParams.put("waypoints", "114.31,30.52|114.35,30.55");
        multiParams.put("key", "test-amap-key");
        multiParams.put("origin", "114.30,30.50");
        multiParams.put("destination", "114.40,30.60");
        String actual = AmapSigUtil.sign(multiParams, "mySecret");

        MessageDigest md = MessageDigest.getInstance("MD5");
        String expectedCanonical = "destination=114.40,30.60&key=test-amap-key&origin=114.30,30.50&waypoints=114.31,30.52|114.35,30.55mySecret";
        String expectedHex = HexFormat.of().formatHex(md.digest(expectedCanonical.getBytes(StandardCharsets.UTF_8)));
        assertThat(actual).isEqualTo(expectedHex).hasSize(32);

        AmapSigUtil.appendSig(multiParams, "  mySecret  ");
        assertThat(multiParams.get("sig")).isEqualTo(expectedHex);
    }

    @Test
    void mockExamStatsToolHandlesMalformedDetailJsonWithoutThrowing() {
        BizMockExamMapper examMapper = mock(BizMockExamMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        when(questionQueryService.mapByIds(anyList())).thenReturn(Map.of());

        List<BizMockExam> exams = new ArrayList<>();
        List<String> malformedPayloads = Arrays.asList(
                null,
                "",
                "not-json",
                "{}",
                "[123, null, true]",
                "[{\"correct\":false,\"questionId\":\"not-a-number\"}]",
                "[{\"question_id\":101,\"correct\":false");
        for (int i = 0; i < malformedPayloads.size(); i++) {
            BizMockExam e = new BizMockExam();
            e.setId((long) (i + 1));
            e.setUserId(100L);
            e.setSubject(1);
            e.setScore(85 + i);
            e.setTotalCount(100);
            e.setDurationSec(600);
            e.setDetailJson(malformedPayloads.get(i));
            e.setCreateTime(LocalDateTime.now().minusDays(1));
            exams.add(e);
        }
        // Plus one valid wrong question entry mixed in
        BizMockExam valid = new BizMockExam();
        valid.setId(99L);
        valid.setUserId(100L);
        valid.setSubject(1);
        valid.setScore(92);
        valid.setTotalCount(100);
        valid.setDurationSec(500);
        valid.setDetailJson("[{\"question_id\":\"555\",\"correct\":\"false\"},{\"questionId\":556,\"right\":true}]");
        valid.setCreateTime(LocalDateTime.now());
        exams.add(valid);

        when(examMapper.selectList(any())).thenReturn(exams);
        MockExamStatsTool tool = new MockExamStatsTool(examMapper, questionQueryService);
        SecurityUser student = new SecurityUser(100L, "stu100", "", "STUDENT", null, true);
        DrivingAgentToolContext ctx = new DrivingAgentToolContext(
                student,
                new DrivingAgentRequest(1, 30, "STUDY_PLAN", 3),
                Map.of());

        MockExamStatsTool.Stats stats = tool.execute(ctx);
        assertThat(stats.examCount()).isEqualTo(exams.size());
        assertThat(stats.wrongQuestionIds()).containsExactly(555L);
    }

    @Test
    void questionControllerPoiImportHandlesNumericFormulaBlankCellsAndMissingHeaders() throws Exception {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        when(mapper.insert(any())).thenReturn(1);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));

        // 1) Numeric + formula + blank cells + trailing blank header column
        byte[] validXlsx;
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet();
            Row h = sheet.createRow(0);
            h.createCell(0).setCellValue("subject");
            h.createCell(1).setCellValue("qType");
            h.createCell(2).setCellValue("title");
            h.createCell(3).setCellValue("answer");
            h.createCell(4).setCellValue(""); // blank header should be ignored

            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellFormula("1+0");
            r1.createCell(1).setCellValue(1.0);
            r1.createCell(2).setCellValue("驾驶机动车在路口遇到停止信号时应停在何处？");
            r1.createCell(3).setCellValue("a");
            r1.createCell(4).setCellValue("ignored-extra-cell");

            // Blank cells row
            Row rBlank = sheet.createRow(2);
            rBlank.createCell(0).setBlank();
            rBlank.createCell(1).setCellValue("   ");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            validXlsx = out.toByteArray();
        }
        MockMultipartFile validFile = new MockMultipartFile(
                "file", "probe.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", validXlsx);
        R<Void> res = controller.importExcel(validFile);
        assertThat(res.getCode()).isZero();
        ArgumentCaptor<BizQuestion> captor = ArgumentCaptor.forClass(BizQuestion.class);
        verify(mapper, times(1)).insert(captor.capture());
        assertThat(captor.getValue().getSubject()).isEqualTo(1);
        assertThat(captor.getValue().getQType()).isEqualTo(1);
        assertThat(captor.getValue().getAnswer()).isEqualTo("A");

        // 2) Missing required header ('answer') -> clean BusinessException
        byte[] missingHeaderXlsx;
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet();
            Row h = sheet.createRow(0);
            h.createCell(0).setCellValue("subject");
            h.createCell(1).setCellValue("qType");
            h.createCell(2).setCellValue("title");
            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue(1);
            r1.createCell(1).setCellValue(1);
            r1.createCell(2).setCellValue("缺少答案列的测试题");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            missingHeaderXlsx = out.toByteArray();
        }
        MockMultipartFile missingHeaderFile = new MockMultipartFile(
                "file", "missing-header.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", missingHeaderXlsx);
        assertThatThrownBy(() -> controller.importExcel(missingHeaderFile))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("缺少必要列");
    }

    // ------------------------------------------------------------------
    // 5. TableLifecycleArchiverService bounds, flags, essence filter & reentrancy
    // ------------------------------------------------------------------

    @Test
    void lifecyclePropertiesClampBoundsAndMapperEnforcesPinnedEssenceZeroFilter() throws Exception {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setBatchSize(1);
        assertThat(props.effectiveBatchSize()).isEqualTo(50);
        props.setBatchSize(99_999);
        assertThat(props.effectiveBatchSize()).isEqualTo(2000);

        props.setMaxBatchesPerTable(0);
        assertThat(props.effectiveMaxBatchesPerTable()).isEqualTo(1);
        props.setMaxBatchesPerTable(10_000);
        assertThat(props.effectiveMaxBatchesPerTable()).isEqualTo(200);

        props.setBatchPauseMillis(-100L);
        assertThat(props.effectiveBatchPauseMillis()).isEqualTo(0L);
        props.setBatchPauseMillis(60_000L);
        assertThat(props.effectiveBatchPauseMillis()).isEqualTo(5_000L);

        Method selectChat = BizChatMessageMapper.class.getMethod(
                "selectLifecycleArchivableIds", LocalDateTime.class, int.class);
        String selectSql = String.join(" ", selectChat.getAnnotation(Select.class).value());
        assertThat(selectSql).contains("is_pinned_essence = 0");
    }

    @Test
    void lifecycleArchiverSkipsOverlappingRunsViaReentrancyGuard() throws Exception {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setBatchSize(10); // clamps to 50
        props.setMaxBatchesPerTable(1);
        props.setBatchPauseMillis(0L);

        BizAiAgentRunMapper agentMapper = mock(BizAiAgentRunMapper.class);
        CountDownLatch insideFirstRun = new CountDownLatch(1);
        CountDownLatch releaseFirstRun = new CountDownLatch(1);
        when(agentMapper.selectLifecycleArchivableIds(any(), eq(50))).thenAnswer(inv -> {
            insideFirstRun.countDown();
            releaseFirstRun.await(5, TimeUnit.SECONDS);
            return List.of();
        });

        TableLifecycleArchiverService service = new TableLifecycleArchiverService(
                props,
                new ScalingProperties(),
                agentMapper,
                mock(BizMockExamSessionMapper.class),
                mock(BizAlertNotificationMapper.class),
                mock(SysRefreshTokenMapper.class),
                mock(BizChatMessageMapper.class),
                null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<TableLifecycleArchiverService.LifecycleRunReport> first = pool.submit(
                    (Callable<TableLifecycleArchiverService.LifecycleRunReport>) service::runLifecycleCleanup);
            assertThat(insideFirstRun.await(5, TimeUnit.SECONDS)).isTrue();

            TableLifecycleArchiverService.LifecycleRunReport overlapping = service.runLifecycleCleanup();
            assertThat(overlapping.skipped()).isTrue();
            assertThat(overlapping.skipReason()).isEqualTo("LOCAL_LOCK_BUSY");

            releaseFirstRun.countDown();
            TableLifecycleArchiverService.LifecycleRunReport finished = first.get(5, TimeUnit.SECONDS);
            assertThat(finished.skipped()).isFalse();
        } finally {
            releaseFirstRun.countDown();
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static TableInfo resolveTableInfo(Class<?> entityClass) {
        TableInfo existing = TableInfoHelper.getTableInfo(entityClass);
        if (existing != null) {
            return existing;
        }
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(config, entityClass.getName());
        return TableInfoHelper.initTableInfo(assistant, entityClass);
    }

    private static Map<String, String> extractCreateTableColumns(String sql, String tableName) {
        Pattern p = Pattern.compile(
                "CREATE\\s+TABLE\\s+IF\\s+NOT\\s+EXISTS\\s+`" + Pattern.quote(tableName) + "`\\s*\\((.*?)\\)\\s*ENGINE=",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(sql);
        assertThat(m.find()).as("CREATE TABLE %s must exist", tableName).isTrue();
        return parseColumnLines(m.group(1));
    }

    private static Map<String, String> extractAlterAddColumns(String sql, String tableName) {
        Pattern p = Pattern.compile(
                "ALTER\\s+TABLE\\s+`" + Pattern.quote(tableName) + "`\\s*(.*?);",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(sql);
        Map<String, String> cols = new LinkedHashMap<>();
        while (m.find()) {
            String body = m.group(1);
            Matcher addCol = Pattern.compile(
                    "ADD\\s+COLUMN\\s+`([a-z0-9_]+)`\\s+([^,\\r\\n]+)",
                    Pattern.CASE_INSENSITIVE).matcher(body);
            while (addCol.find()) {
                cols.put(addCol.group(1), extractSqlType(addCol.group(2)));
            }
        }
        return cols;
    }

    private static Map<String, String> parseColumnLines(String body) {
        Map<String, String> cols = new LinkedHashMap<>();
        for (String rawLine : body.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (!line.startsWith("`")) {
                continue;
            }
            Matcher colMatcher = Pattern.compile("^`([a-z0-9_]+)`\\s+(.+)$").matcher(line);
            if (colMatcher.find()) {
                cols.put(colMatcher.group(1), extractSqlType(colMatcher.group(2)));
            }
        }
        return cols;
    }

    private static String extractSqlType(String definition) {
        Matcher m = Pattern.compile("^([a-z]+(?:\\([^)]+\\))?(?:\\s+UNSIGNED)?)", Pattern.CASE_INSENSITIVE)
                .matcher(definition.trim());
        return m.find() ? m.group(1).toLowerCase() : definition.trim().toLowerCase();
    }

    private static String normalizeTypeForArchive(String sqlType) {
        return sqlType.replaceAll("\\s+", " ").trim().toLowerCase();
    }

    private static List<String> extractInsertColumns(String sql, String tableName) {
        Pattern p = Pattern.compile(
                "INSERT\\s+IGNORE\\s+INTO\\s+" + Pattern.quote(tableName) + "\\s*\\((.*?)\\)\\s*SELECT",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(sql);
        assertThat(m.find()).as("INSERT IGNORE INTO %s must match", tableName).isTrue();
        return Arrays.stream(m.group(1).split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    private static List<String> extractSelectColumnsBeforeFrom(String sql, String sourceTable) {
        Pattern p = Pattern.compile(
                "SELECT\\s+(.*?)\\s+FROM\\s+" + Pattern.quote(sourceTable),
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(sql);
        assertThat(m.find()).as("SELECT ... FROM %s must match", sourceTable).isTrue();
        return Arrays.stream(m.group(1).split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }
}
