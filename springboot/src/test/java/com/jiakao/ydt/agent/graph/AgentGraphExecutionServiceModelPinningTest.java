package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.AgentRawChatModelFactory;
import com.jiakao.ydt.agent.modelconfig.DefaultAgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ByteArrayResource;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T1-6 acceptance tests for {@link AgentGraphExecutionService} & {@link AgentGraphRegistry}
 * per-run model snapshot pinning (SPEC-01 FR-01-05/09, §11, §13, AC-01-05/06/10).
 */
class AgentGraphExecutionServiceModelPinningTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 11, 24, 10, 0);
    private static final String COACH_DELIVERY = "学员甲：最近模拟成绩 55，平均分 58。";

    private AiAgentProperties properties;
    private DrivingAgentToolRegistry drivingTools;
    private RoleAgentToolRegistry roleTools;
    private GraphToolCallbackFactory toolCallbackFactory;
    private AgentScopeResolver scopes;
    private AiAgentRunService runService;
    private AgentModelConfigProperties modelConfigProperties;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;
    private SysAgentModelConfigMapper configMapper;
    private AgentModelResolver modelResolver;
    private boolean emptyRoleFacts;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);

        drivingTools = drivingTools();
        roleTools = roleTools();
        toolCallbackFactory = new GraphToolCallbackFactory(drivingTools, roleTools, new ObjectMapper());
        scopes = mock(AgentScopeResolver.class);
        when(scopes.resolve(any())).thenReturn(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 7L, "本人名下且同校的报名学员"));

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(88L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(88L);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(88L);

        modelConfigProperties = new AgentModelConfigProperties();
        modelConfigProperties.setConfigEnabled(true);
        modelConfigProperties.setMasterKey(TEST_MASTER_KEY);
        modelConfigProperties.setKeyVersion(1);
        modelConfigProperties.setProvider("DASHSCOPE_NATIVE");
        modelConfigProperties.setBaseUrl("https://dashscope.aliyuncs.com");
        modelConfigProperties.setApiKey("sk-env-dashscope");
        modelConfigProperties.setModel("qwen-plus");

        crypto = new AgentModelConfigCrypto(modelConfigProperties);
        validator = new AgentModelConfigValidator(modelConfigProperties, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        configMapper = mock(SysAgentModelConfigMapper.class);
        modelResolver = spy(new DefaultAgentModelResolver(
                modelConfigProperties,
                new AgentModelConfigRepository(configMapper),
                crypto,
                validator));
    }

    @Test
    void syncSubmissionResolvesOnceWritesPinWithNullGraphIdAndUsesSingleModelAcrossAllStages() {
        SysAgentModelConfig globalRow = encryptedRow(
                AgentModelScope.GLOBAL, 3, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-global-secret", true);
        SysAgentModelConfig coachRow = new SysAgentModelConfig();
        coachRow.setScopeCode("COACH");
        coachRow.setRevision(2);
        coachRow.setModelName("deepseek-reasoner");
        coachRow.setUseConfig(true);

        when(configMapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(configMapper.selectLatestByScope("COACH")).thenReturn(coachRow);

        RecordingStubModel coachStub = new RecordingStubModel(
                "coach_expert", "coach_author",
                // First draft violates fact gate (99 not in facts) -> forces FinalAuthorRetry + CompatibilityFormatter!
                "学员甲：最近模拟成绩 99。",
                COACH_DELIVERY);
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatModel fallbackRaw = prompt -> {
            fallbackCalls.incrementAndGet();
            throw new AssertionError("Fallback agentGraphChatModel must NOT be called when pinned model is active");
        };
        TracedChatModel fallbackTraced = new TracedChatModel(
                fallbackRaw, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        AgentRawChatModelFactory factory = (config, timeout) -> {
            assertThat(config.modelName()).isEqualTo("deepseek-reasoner");
            assertThat(config.provider()).isEqualTo(AgentModelProvider.OPENAI_COMPATIBLE);
            assertThat(config.apiKey()).isEqualTo("sk-global-secret");
            return coachStub;
        };
        AgentModelClientCache cache = new AgentModelClientCache(factory);
        AgentGraphRegistry registry = registry(fallbackTraced);
        AgentGraphExecutionService service = executionService(registry, fallbackTraced, modelResolver, cache);

        AgentGraphExecutionService.Execution execution = service.executeSync(
                coach(7L),
                AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "关注风险", 30));

        // 1. Resolved exactly once per submission
        verify(modelResolver, times(1)).resolve("COACH");

        // 2. Sync start persists AgentModelRunPin and keeps graph_id = null until terminal complete()
        ArgumentCaptor<AgentModelRunPin> pinCaptor = ArgumentCaptor.forClass(AgentModelRunPin.class);
        verify(runService).start(
                any(), eq("COACH_TEACHING"), any(), any(), anyLong(),
                eq(AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS), isNull(), pinCaptor.capture());
        AgentModelRunPin pin = pinCaptor.getValue();
        assertThat(pin.scope()).isEqualTo(AgentModelScope.COACH);
        assertThat(pin.globalRevision()).isEqualTo(3);
        assertThat(pin.roleRevision()).isEqualTo(2);
        assertThat(pin.modelName()).isEqualTo("deepseek-reasoner");
        assertThat(pin.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(pin.source()).isEqualTo(AgentModelConfigSource.ROLE);
        assertThat(pin.toString()).doesNotContain("sk-global-secret");

        // 3. Fallback model was never touched; pinned model served route, expert, author, retry, AND formatter
        assertThat(fallbackCalls.get()).isZero();
        assertThat(coachStub.prompts()).hasSizeGreaterThanOrEqualTo(6);
        assertThat(coachStub.sawStage("ROUTE")).isTrue();
        assertThat(coachStub.sawStage("EXPERT")).isTrue();
        assertThat(coachStub.sawStage("AUTHOR")).isTrue();
        assertThat(coachStub.sawStage("RETRY")).isTrue();
        assertThat(coachStub.sawStage("FORMATTER")).isTrue();

        assertThat(coachStub.prompts()).allSatisfy(prompt -> {
            assertThat(prompt.getOptions()).isInstanceOf(OpenAiChatOptions.class);
            assertThat(prompt.getOptions().getModel()).isEqualTo("deepseek-reasoner");
        });
        assertThat(execution.recorder().events())
                .filteredOn(e -> !e.model().isEmpty())
                .allSatisfy(e -> assertThat(e.model()).isEqualTo("deepseek-reasoner"));
        assertThat(execution.assembly().retried()).isTrue();
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        verify(runService).complete(
                any(), eq(88L), any(), any(), eq(false), any(),
                eq("coach_teaching_graph"), any(), any());
    }

    @Test
    void resolutionFailureHappensBeforeRunStartLeavingZeroOrphanRunningRows() {
        when(configMapper.selectLatestByScope("GLOBAL")).thenReturn(null);
        when(configMapper.selectLatestByScope("COACH")).thenReturn(null);
        modelConfigProperties.setApiKey(""); // missing ENV fallback key -> BusinessException(400)

        TracedChatModel fallbackTraced = new TracedChatModel(
                prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("unused")))),
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentModelClientCache cache = new AgentModelClientCache((cfg, timeout) -> fallbackTraced);
        AgentGraphExecutionService service = executionService(
                registry(fallbackTraced), fallbackTraced, modelResolver, cache);

        assertThatThrownBy(() -> service.executeSync(
                coach(7L),
                AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未配置可用的 Agent 模型");

        verifyNoInteractions(runService);
    }

    @Test
    void concurrentRunsForDifferentRolesStayIsolatedWithZeroCrossTalk() throws Exception {
        SysAgentModelConfig globalRow = encryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "sk-global-dash", true);
        SysAgentModelConfig coachRow = encryptedRow(
                AgentModelScope.COACH, 4, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-coach", "sk-coach-deepseek", true);
        SysAgentModelConfig studentRow = encryptedRow(
                AgentModelScope.STUDENT, 2, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-student-max", "sk-student-dash", true);

        when(configMapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(configMapper.selectLatestByScope("COACH")).thenReturn(coachRow);
        when(configMapper.selectLatestByScope("STUDENT")).thenReturn(studentRow);

        CountDownLatch bothInFlight = new CountDownLatch(2);
        CountDownLatch releaseBoth = new CountDownLatch(1);

        RecordingStubModel coachModel = new RecordingStubModel(
                "coach_expert", "coach_author", COACH_DELIVERY, COACH_DELIVERY,
                bothInFlight, releaseBoth);
        RecordingStubModel studentModel = new RecordingStubModel(
                "student_expert", "student_author",
                studentReport("本人：最近模拟成绩 88。"),
                studentReport("本人：最近模拟成绩 88。"),
                bothInFlight, releaseBoth);

        AgentRawChatModelFactory factory = (config, timeout) -> switch (config.modelName()) {
            case "deepseek-coach" -> coachModel;
            case "qwen-student-max" -> studentModel;
            default -> throw new AssertionError("Unexpected model: " + config.modelName());
        };
        AgentModelClientCache cache = new AgentModelClientCache(factory);
        TracedChatModel fallbackTraced = new TracedChatModel(
                prompt -> {
                    throw new AssertionError("Fallback model must not be called");
                },
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentGraphExecutionService service = executionService(
                registry(fallbackTraced), fallbackTraced, modelResolver, cache);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AgentGraphExecutionService.Execution> coachFuture = pool.submit(() ->
                    service.executeSync(coach(7L), AgentGraphRequest.forRole(
                            "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30)));
            Future<AgentGraphExecutionService.Execution> studentFuture = pool.submit(() ->
                    service.executeSync(student(501L), AgentGraphRequest.forStudent(
                            "STUDY_PLAN", "复习交通标志", 30, 1, 3)));

            assertThat(bothInFlight.await(10, TimeUnit.SECONDS))
                    .as("Both runs must execute concurrently in flight")
                    .isTrue();
            releaseBoth.countDown();

            AgentGraphExecutionService.Execution coachExec = coachFuture.get(10, TimeUnit.SECONDS);
            AgentGraphExecutionService.Execution studentExec = studentFuture.get(10, TimeUnit.SECONDS);

            assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
            assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);

            assertThat(coachModel.prompts()).isNotEmpty().allSatisfy(prompt -> {
                assertThat(prompt.getOptions()).isInstanceOf(OpenAiChatOptions.class);
                assertThat(prompt.getOptions().getModel()).isEqualTo("deepseek-coach");
            });
            assertThat(studentModel.prompts()).isNotEmpty().allSatisfy(prompt -> {
                assertThat(prompt.getOptions()).isInstanceOf(DashScopeChatOptions.class);
                assertThat(prompt.getOptions().getModel()).isEqualTo("qwen-student-max");
            });

            assertThat(coachExec.recorder().events())
                    .filteredOn(e -> !e.model().isEmpty())
                    .allSatisfy(e -> assertThat(e.model()).isEqualTo("deepseek-coach"));
            assertThat(studentExec.recorder().events())
                    .filteredOn(e -> !e.model().isEmpty())
                    .allSatisfy(e -> assertThat(e.model()).isEqualTo("qwen-student-max"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void masterSwitchDisabledFallsBackToEnvWithoutReadingDbAndPersistsEnvPin() {
        modelConfigProperties.setConfigEnabled(false);

        RecordingStubModel envModel = new RecordingStubModel(
                "coach_expert", "coach_author", COACH_DELIVERY, COACH_DELIVERY);
        AgentModelClientCache cache = new AgentModelClientCache((config, timeout) -> {
            assertThat(config.source()).isEqualTo(AgentModelConfigSource.ENV);
            assertThat(config.modelName()).isEqualTo("qwen-plus");
            assertThat(config.provider()).isEqualTo(AgentModelProvider.DASHSCOPE_NATIVE);
            return envModel;
        });
        TracedChatModel fallbackTraced = new TracedChatModel(
                prompt -> {
                    throw new AssertionError("Fallback singleton should not be called directly when resolver resolves ENV");
                },
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentGraphExecutionService service = executionService(
                registry(fallbackTraced), fallbackTraced, modelResolver, cache);

        AgentGraphExecutionService.Execution execution = service.executeSync(
                coach(7L),
                AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30));

        verifyNoInteractions(configMapper);
        ArgumentCaptor<AgentModelRunPin> pinCaptor = ArgumentCaptor.forClass(AgentModelRunPin.class);
        verify(runService).start(
                any(), eq("COACH_TEACHING"), any(), any(), anyLong(),
                anyLong(), isNull(), pinCaptor.capture());
        assertThat(pinCaptor.getValue().source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(pinCaptor.getValue().globalRevision()).isNull();
        assertThat(pinCaptor.getValue().roleRevision()).isNull();
        assertThat(pinCaptor.getValue().modelName()).isEqualTo("qwen-plus");
        assertThat(execution.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    @Test
    void noDataExecutionStillPersistsPinOnStartAndCompletesWithoutCallingModel() {
        emptyRoleFacts = true;
        SysAgentModelConfig globalRow = encryptedRow(
                AgentModelScope.GLOBAL, 5, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-nodata-key", true);
        when(configMapper.selectLatestByScope("GLOBAL")).thenReturn(globalRow);
        when(configMapper.selectLatestByScope("COACH")).thenReturn(null);

        AtomicInteger factoryCalls = new AtomicInteger();
        AgentModelClientCache cache = new AgentModelClientCache((config, timeout) -> {
            factoryCalls.incrementAndGet();
            throw new AssertionError("Model should not be created when noDataExecution short-circuits");
        });
        TracedChatModel fallbackTraced = new TracedChatModel(
                prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("unused")))),
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentGraphExecutionService service = executionService(
                registry(fallbackTraced), fallbackTraced, modelResolver, cache);

        // Note: pre-existing noDataExecution calls runService.complete(...) before constructing Execution(null, ...),
        // which throws NullPointerException("graphResult") after complete() has already persisted the terminal row.
        assertThatThrownBy(() -> service.executeSync(
                coach(7L),
                AgentGraphRequest.forRole(
                        "coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "risk", 30)))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("graphResult");

        assertThat(factoryCalls.get()).isZero();
        ArgumentCaptor<AgentModelRunPin> pinCaptor = ArgumentCaptor.forClass(AgentModelRunPin.class);
        verify(runService).start(any(), eq("COACH_TEACHING"), any(), any(), anyLong(),
                anyLong(), isNull(), pinCaptor.capture());
        assertThat(pinCaptor.getValue().globalRevision()).isEqualTo(5);
        assertThat(pinCaptor.getValue().modelName()).isEqualTo("deepseek-chat");
        ArgumentCaptor<Object> resultCaptor = ArgumentCaptor.forClass(Object.class);
        verify(runService).complete(any(), eq(88L), resultCaptor.capture(), any(), eq(false), any(),
                eq("coach_teaching_graph"), any(), any());
        assertThat(resultCaptor.getValue())
                .isInstanceOfSatisfying(com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse.class,
                        resp -> assertThat(resp.resultState()).isEqualTo("NO_DATA"));
    }

    private AgentGraphExecutionService executionService(
            AgentGraphRegistry registry,
            TracedChatModel fallbackModel,
            AgentModelResolver resolver,
            AgentModelClientCache cache) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("trajectoryStructuredLogger", new TrajectoryStructuredLogger());
        return new AgentGraphExecutionService(
                properties,
                registry,
                fallbackModel,
                new RoleAgentProfileRegistry(),
                scopes,
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                ragAssembler(),
                runService,
                resolver,
                cache,
                beanFactory.getBeanProvider(TrajectoryStructuredLogger.class));
    }

    private AgentGraphRegistry registry(TracedChatModel fallbackModel) {
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ByteArrayResource(TEST_YAML.getBytes(StandardCharsets.UTF_8))),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                fallbackModel,
                new StudentAgentScopeResolver(),
                scopes,
                toolCallbackFactory);
    }

    private SysAgentModelConfig encryptedRow(
            AgentModelScope scope,
            int revision,
            AgentModelProvider provider,
            String baseUrl,
            String modelName,
            String plainKey,
            boolean useConfig) {
        AgentModelConfigCrypto.EncryptedKey enc = crypto.encrypt(plainKey, scope, revision);
        SysAgentModelConfig row = new SysAgentModelConfig();
        row.setScopeCode(scope.name());
        row.setRevision(revision);
        row.setProviderType(provider.name());
        row.setBaseUrl(baseUrl);
        row.setModelName(modelName);
        row.setApiKeyCiphertext(enc.ciphertext());
        row.setApiKeyNonce(enc.nonce());
        row.setApiKeyFingerprint(enc.fingerprint());
        row.setApiKeyBoundOrigin(validator.normalizeOrigin(baseUrl));
        row.setKeyVersion(enc.keyVersion());
        row.setUseConfig(useConfig);
        return row;
    }

    private DrivingAgentToolRegistry drivingTools() {
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, "学员档案可用", "张三")),
                drivingTool(WrongBookTool.NAME, ctx ->
                        new WrongBookTool.Result(1, 3, 4, List.of(), Map.of("交通标志", 2), Map.of("判断题", 1))),
                drivingTool(MockExamStatsTool.NAME, ctx ->
                        new MockExamStatsTool.Stats(1, 2, 86.0, 88, 50.0, List.of(84, 88),
                                "上升", List.of(11L), List.of("交通标志"), List.of("判断题"))),
                drivingTool(DrivingKnowledgeTool.NAME, ctx ->
                        new DrivingKnowledgeTool.Result(List.of(new RagSearchItem(
                                "question:11", 11L, 1, 2, "交通标志", "题库证据：交通标志共 2 类。",
                                Map.of(), 0.92f))))));
    }

    private static DrivingAgentTool drivingTool(String name, Function<DrivingAgentToolContext, Object> body) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return body.apply(context);
            }
        };
    }

    private RoleAgentToolRegistry roleTools() {
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        List<RoleAgentTool> tools = owners.entrySet().stream()
                .map(entry -> roleTool(entry.getKey(), entry.getValue()))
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
                if (emptyRoleFacts) {
                    return new RoleAgentFactBundle(context.analysisType(),
                            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), AS_OF);
                }
                return new RoleAgentFactBundle(
                        context.analysisType(),
                        List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                                2L, "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, AS_OF)),
                        List.of(),
                        List.of(),
                        List.of(new RoleAgentFactRows.TheoryPracticeRow(
                                2L, "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                                new BigDecimal("50.0"), 5, AS_OF, AS_OF)),
                        List.of(),
                        List.of(),
                        AS_OF);
            }
        };
    }

    private static RagContextAssembler ragAssembler() {
        AiRagProperties rag = new AiRagProperties();
        rag.setEnabled(true);
        return new RagContextAssembler(rag, new RagProperties(), mock(RagSearchService.class));
    }

    private static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    private static SecurityUser coach(long id) {
        return new SecurityUser(id, "coach", "", "COACH", 11L, true);
    }

    private static String studentReport(String lead) {
        return """
                ## 每日题量
                %s
                ## 复习频次
                复习频次按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                错题集中在交通标志与判断题两类，按错题本的既有题型逐类复练。
                ## 薄弱章节分布
                薄弱章节以交通标志为主，其次是判断题相关的章节内容。
                ## 针对性练习动作
                动作：复练交通标志类题目。目标：交通标志最多。完成标准：同类型题能连续两次做对。
                ## 下一步行动
                1. 核对交通标志错题记录，确认错因归类。
                2. 复练同类型题目，观察是否仍在同一章节出错，并做好记录。
                """.formatted(lead);
    }

    private static final String TEST_YAML = """
            graphs:
              - graphId: student_driving_graph
                roleCode: STUDENT
                agentType: STUDENT_DRIVING
                supervisor:
                  name: student_supervisor
                  system_prompt: |
                    学生测试调度者。
                  instruction: 决定下一步调用哪个专家，或返回 FINISH。
                  allowed_targets: [student_expert, student_author, FINISH]
                experts:
                  - name: student_expert
                    description: 学生知识专家
                    system_prompt: |
                      你是学生知识检索专家，只允许调用 KNOWLEDGE_SEARCH。
                    output_key: student_knowledge
                    tools: [KNOWLEDGE_SEARCH]
                    is_final_author: false
                  - name: student_author
                    description: 学生最终作者
                    system_prompt: |
                      你是学生最终作者，只产出交付物。
                    output_key: student_delivery
                    tools: []
                    is_final_author: true
                guardrails:
                  maxRounds: 10
                  maxLlmCalls: 20
                  maxTotalTokens: 60000
                  finalAuthorReserveMillis: 15000
              - graphId: coach_teaching_graph
                roleCode: COACH
                agentType: COACH_TEACHING
                supervisor:
                  name: coach_supervisor
                  system_prompt: |
                    教练测试调度者。
                  instruction: 决定下一步调用哪个专家，或返回 FINISH。
                  allowed_targets: [coach_expert, coach_author, FINISH]
                experts:
                  - name: coach_expert
                    description: 教练取证专家
                    system_prompt: |
                      你是教练取证专家，只允许调用 KNOWLEDGE_SEARCH。
                    output_key: coach_digest
                    tools: [KNOWLEDGE_SEARCH]
                    is_final_author: false
                  - name: coach_author
                    description: 教练最终作者
                    system_prompt: |
                      你是教练最终作者，只产出交付物。
                    output_key: coach_delivery
                    tools: []
                    is_final_author: true
                guardrails:
                  maxRounds: 10
                  maxLlmCalls: 20
                  maxTotalTokens: 60000
                  finalAuthorReserveMillis: 15000
            """;

    static final class RecordingStubModel implements ChatModel {

        private static final String FORMATTER_MARKER = "兼容格式化器";
        private static final String RETRY_MARKER = "上一版交付物未通过服务端事实约束";

        private final String expertTarget;
        private final String authorTarget;
        private final String initialAuthorDelivery;
        private final String retryDelivery;
        private final CountDownLatch arrivalLatch;
        private final CountDownLatch releaseLatch;
        private final AtomicBoolean barrierSignaled = new AtomicBoolean();

        private final List<Prompt> prompts = new CopyOnWriteArrayList<>();
        private final List<String> stages = new CopyOnWriteArrayList<>();
        private final AtomicBoolean expertDone = new AtomicBoolean();
        private final AtomicBoolean toolCalled = new AtomicBoolean();

        RecordingStubModel(
                String expertTarget,
                String authorTarget,
                String initialAuthorDelivery,
                String retryDelivery) {
            this(expertTarget, authorTarget, initialAuthorDelivery, retryDelivery, null, null);
        }

        RecordingStubModel(
                String expertTarget,
                String authorTarget,
                String initialAuthorDelivery,
                String retryDelivery,
                CountDownLatch arrivalLatch,
                CountDownLatch releaseLatch) {
            this.expertTarget = expertTarget;
            this.authorTarget = authorTarget;
            this.initialAuthorDelivery = initialAuthorDelivery;
            this.retryDelivery = retryDelivery;
            this.arrivalLatch = arrivalLatch;
            this.releaseLatch = releaseLatch;
        }

        List<Prompt> prompts() {
            return List.copyOf(prompts);
        }

        boolean sawStage(String stage) {
            return stages.contains(stage);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return dispatch(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(dispatch(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("stub").build();
        }

        private ChatResponse dispatch(Prompt prompt) {
            prompts.add(prompt);
            maybeWaitAtBarrier();
            String system = systemText(prompt);
            String all = instructionText(prompt);
            if (all.contains(FORMATTER_MARKER)) {
                stages.add("FORMATTER");
                return response("{}");
            }
            if (all.contains(RETRY_MARKER)) {
                stages.add("RETRY");
                return response(retryDelivery);
            }
            if (system.contains("Allowed targets:")) {
                stages.add("ROUTE");
                if (all.contains("final author is locked")) {
                    return response("{\"agent\":\"FINISH\"}");
                }
                if (!expertDone.get()) {
                    return response("{\"agent\":\"" + expertTarget + "\"}");
                }
                return response("{\"agent\":\"" + authorTarget + "\"}");
            }
            if (system.contains(DrivingKnowledgeTool.NAME)) {
                stages.add("EXPERT");
                if (toolCalled.compareAndSet(false, true)) {
                    return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                            .content("调用检索")
                            .toolCalls(List.of(new AssistantMessage.ToolCall(
                                    "call-1", "function", DrivingKnowledgeTool.NAME, "{}")))
                            .build())));
                }
                expertDone.set(true);
                return response("专家取证完成。");
            }
            stages.add("AUTHOR");
            return response(initialAuthorDelivery);
        }

        private void maybeWaitAtBarrier() {
            if (arrivalLatch != null && releaseLatch != null && barrierSignaled.compareAndSet(false, true)) {
                arrivalLatch.countDown();
                try {
                    if (!releaseLatch.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent test barrier timeout");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted at barrier", e);
                }
            }
        }

        private static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse("");
        }

        private static String instructionText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .map(Message::getText)
                    .filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.joining("\n"));
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
