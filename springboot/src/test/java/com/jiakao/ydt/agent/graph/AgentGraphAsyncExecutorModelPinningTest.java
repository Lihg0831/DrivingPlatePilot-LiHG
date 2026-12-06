package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigRepository;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.DefaultAgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import java.io.Serializable;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T1-6 acceptance tests for async queue model snapshot pinning
 * (SPEC-01 FR-01-05, §13.1/§13.2, AC-01-05/06).
 */
class AgentGraphAsyncExecutorModelPinningTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String AUTHOR_REPORT = """
            ## 每日题量
            本人：最近模拟成绩 88。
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
            """;

    private AiAgentProperties properties;
    private AsyncExecutorTestFixture.RunStore runs;
    private AgentModelConfigProperties modelConfigProperties;
    private AgentModelConfigCrypto crypto;
    private AgentModelConfigValidator validator;
    private Map<String, SysAgentModelConfig> latestConfigs;
    private AgentModelResolver resolver;
    private AgentGraphExecutionService executionService;
    private AgentGraphAsyncExecutor executor;
    private CountDownLatch releaseWorker;

    private BarrierModel v1Model;
    private BarrierModel v2Model;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getGraph().getExecutor().setWorkers(1);
        properties.getGraph().getExecutor().setQueueCapacity(4);

        runs = new AsyncExecutorTestFixture.RunStore();

        modelConfigProperties = new AgentModelConfigProperties();
        modelConfigProperties.setConfigEnabled(true);
        modelConfigProperties.setMasterKey(TEST_MASTER_KEY);
        modelConfigProperties.setKeyVersion(1);
        modelConfigProperties.setProvider("DASHSCOPE_NATIVE");
        modelConfigProperties.setBaseUrl("https://dashscope.aliyuncs.com");
        modelConfigProperties.setApiKey("sk-env-key");
        modelConfigProperties.setModel("qwen-plus");

        crypto = new AgentModelConfigCrypto(modelConfigProperties);
        validator = new AgentModelConfigValidator(modelConfigProperties, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        latestConfigs = new ConcurrentHashMap<>();
        SysAgentModelConfigMapper configMapper = mock(SysAgentModelConfigMapper.class);
        when(configMapper.selectLatestByScope(anyString()))
                .thenAnswer(inv -> latestConfigs.get(inv.getArgument(0, String.class)));
        when(configMapper.selectByScopeAndRevision(anyString(), anyInt())).thenReturn(null);

        resolver = new DefaultAgentModelResolver(
                modelConfigProperties,
                new AgentModelConfigRepository(configMapper),
                crypto,
                validator);

        releaseWorker = new CountDownLatch(1);
        v1Model = new BarrierModel(releaseWorker, true);
        v2Model = new BarrierModel(releaseWorker, false);

        AgentModelClientCache cache = new AgentModelClientCache((config, timeout) -> switch (config.modelName()) {
            case "model-v1" -> {
                assertThat(config.apiKey()).isEqualTo("sk-v1-secret");
                yield v1Model;
            }
            case "model-v2" -> {
                assertThat(config.apiKey()).isEqualTo("sk-v2-secret");
                yield v2Model;
            }
            default -> throw new AssertionError("Unexpected model: " + config.modelName());
        });

        DrivingAgentToolRegistry drivingTools = drivingTools();
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of());
        GraphToolCallbackFactory toolCallbackFactory = new GraphToolCallbackFactory(
                drivingTools, roleTools, new ObjectMapper());
        TracedChatModel fallbackModel = new TracedChatModel(
                prompt -> {
                    throw new AssertionError("Fallback singleton model must not be called");
                },
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ByteArrayResource(YAML.getBytes(StandardCharsets.UTF_8))),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                fallbackModel,
                new StudentAgentScopeResolver(),
                mock(AgentScopeResolver.class),
                toolCallbackFactory,
                properties.getGraph());

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("trajectoryStructuredLogger", new TrajectoryStructuredLogger());

        executionService = new AgentGraphExecutionService(
                properties,
                registry,
                fallbackModel,
                new RoleAgentProfileRegistry(),
                mock(AgentScopeResolver.class),
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                ragAssembler(),
                runs.service(),
                resolver,
                cache,
                beanFactory.getBeanProvider(TrajectoryStructuredLogger.class));
        executor = new AgentGraphAsyncExecutor(executionService, properties);
    }

    @AfterEach
    void tearDown() {
        if (releaseWorker != null) {
            releaseWorker.countDown();
        }
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void queuedTaskRetainsSubmittedRevisionAndKeyEvenAfterNewerRevisionIsSavedBeforeWorkerStarts() {
        // Revision 1 active in DB
        latestConfigs.put("GLOBAL", encryptedRow(
                AgentModelScope.GLOBAL, 1, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://v1.example.com/v1", "model-v1", "sk-v1-secret", true));

        // 1. Occupy the single worker so subsequent submissions wait in the bounded queue
        AgentAsyncSubmission blocker = executor.submit(
                student(501L), studentRequest("blocker-task"));
        AsyncExecutorTestFixture.await("single worker enters v1Model barrier",
                () -> v1Model.enteredBarrier() >= 1);

        // 2. Submit target task while revision 1 is active -> queued behind blocker
        AgentAsyncSubmission queuedUnderV1 = executor.submit(
                student(501L), studentRequest("queued-during-v1"));
        assertThat(executor.queuedTaskCount()).isEqualTo(1);

        // Verify start() persisted revision 1 metadata immediately without secrets
        BizAiAgentRun queuedRow = runs.require(queuedUnderV1.runId());
        assertThat(queuedRow.getStatus()).isEqualTo("RUNNING");
        assertThat(queuedRow.getGraphId()).isEqualTo(AgentGraphExecutionService.STUDENT_GRAPH_ID);
        assertThat(queuedRow.getModelScopeCode()).isEqualTo("STUDENT");
        assertThat(queuedRow.getModelGlobalRevision()).isEqualTo(1);
        assertThat(queuedRow.getModelRoleRevision()).isNull();
        assertThat(queuedRow.getModelName()).isEqualTo("model-v1");
        assertThat(queuedRow.getModelBaseUrl()).isEqualTo("https://v1.example.com/v1");
        assertThat(queuedRow.getModelConfigSource()).isEqualTo("GLOBAL");
        assertThat(queuedRow.getRequestJson()).doesNotContain("sk-v1-secret");

        // 3. Save revision 2 BEFORE the queued task is picked up by the worker!
        latestConfigs.put("GLOBAL", encryptedRow(
                AgentModelScope.GLOBAL, 2, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://v2.example.com/v1", "model-v2", "sk-v2-secret", true));

        // 4. Submit a new task under revision 2
        AgentAsyncSubmission queuedUnderV2 = executor.submit(
                student(501L), studentRequest("submitted-after-v2"));
        BizAiAgentRun v2Row = runs.require(queuedUnderV2.runId());
        assertThat(v2Row.getModelGlobalRevision()).isEqualTo(2);
        assertThat(v2Row.getModelName()).isEqualTo("model-v2");
        assertThat(v2Row.getModelBaseUrl()).isEqualTo("https://v2.example.com/v1");

        // 5. Release worker and let all 3 tasks complete
        releaseWorker.countDown();
        AsyncExecutorTestFixture.await("all async tasks reach terminal state",
                () -> runs.countByStatus("RUNNING") == 0);

        BizAiAgentRun finishedBlocker = runs.require(blocker.runId());
        BizAiAgentRun finishedV1 = runs.require(queuedUnderV1.runId());
        BizAiAgentRun finishedV2 = runs.require(queuedUnderV2.runId());

        assertThat(finishedBlocker.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(finishedV1.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(finishedV2.getStatus()).isEqualTo("SUCCEEDED");

        // Task queued under v1 must ONLY have used v1Model (with model-v1 options), never v2Model
        assertThat(v1Model.promptsContaining("queued-during-v1")).isGreaterThanOrEqualTo(1);
        assertThat(v2Model.promptsContaining("queued-during-v1")).isZero();
        assertThat(v1Model.promptsContaining("submitted-after-v2")).isZero();
        assertThat(v2Model.promptsContaining("submitted-after-v2")).isGreaterThanOrEqualTo(1);

        assertThat(v1Model.prompts()).allSatisfy(p -> {
            assertThat(p.getOptions()).isInstanceOf(OpenAiChatOptions.class);
            assertThat(p.getOptions().getModel()).isEqualTo("model-v1");
        });
        assertThat(v2Model.prompts()).allSatisfy(p -> {
            assertThat(p.getOptions()).isInstanceOf(OpenAiChatOptions.class);
            assertThat(p.getOptions().getModel()).isEqualTo("model-v2");
        });

        assertThat(finishedV1.getModelGlobalRevision()).isEqualTo(1);
        assertThat(finishedV1.getModelName()).isEqualTo("model-v1");
        assertThat(finishedV1.getTrajectoryJson()).contains("model-v1").doesNotContain("sk-v1-secret");
        assertThat(finishedV2.getModelGlobalRevision()).isEqualTo(2);
        assertThat(finishedV2.getModelName()).isEqualTo("model-v2");
        assertThat(finishedV2.getTrajectoryJson()).contains("model-v2").doesNotContain("sk-v2-secret");
    }

    @Test
    void asyncResolutionFailureReleasesAdmissionCapacityAndCreatesZeroOrphanRows() {
        modelConfigProperties.setApiKey(""); // no DB rows + missing ENV key -> resolution throws 400

        int initialCapacity = executor.availableCapacity();
        assertThatThrownBy(() -> executor.submit(student(501L), studentRequest("should-fail")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未配置可用的 Agent 模型");

        assertThat(executor.availableCapacity())
                .as("Capacity semaphore must be released when prepareAsync fails on model resolution")
                .isEqualTo(initialCapacity);
        assertThat(runs.all())
                .as("Model resolution failure happens before AiAgentRunService.start: zero orphan rows")
                .isEmpty();
    }

    @Test
    void preparedHoldsImmutableSnapshotRedactsKeyAndRejectsSerialization() {
        latestConfigs.put("GLOBAL", encryptedRow(
                AgentModelScope.GLOBAL, 7, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://v1.example.com/v1", "model-v1", "sk-v1-secret", true));

        AtomicReference<AgentGraphExecutionService.Prepared> capturedPrepared = new AtomicReference<>();
        AgentGraphExecutionService spyService = new AgentGraphExecutionService(
                properties,
                new AgentGraphRegistry(
                        new AgentGraphConfigurationLoader(new ByteArrayResource(YAML.getBytes(StandardCharsets.UTF_8))),
                        new AgentGraphConfigurationValidator(drivingTools().names(), Set.of(),
                                AgentGraphConfigurationValidator.featureFlags(properties)),
                        new TracedChatModel(v1Model, "qwen-plus"),
                        new StudentAgentScopeResolver(),
                        mock(AgentScopeResolver.class),
                        new GraphToolCallbackFactory(drivingTools(), new RoleAgentToolRegistry(List.of()),
                                new ObjectMapper()),
                        properties.getGraph()),
                new TracedChatModel(v1Model, "qwen-plus"),
                new RoleAgentProfileRegistry(),
                mock(AgentScopeResolver.class),
                new StudentAgentScopeResolver(),
                drivingTools(),
                new RoleAgentFactCollector(new RoleAgentToolRegistry(List.of()), new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                ragAssembler(),
                runs.service(),
                resolver,
                new AgentModelClientCache((cfg, t) -> v1Model),
                null) {
            @Override
            public Execution execute(Prepared prepared) {
                capturedPrepared.set(prepared);
                return super.execute(prepared);
            }
        };

        releaseWorker.countDown();
        AgentGraphAsyncExecutor localExecutor = new AgentGraphAsyncExecutor(spyService, properties);
        try {
            localExecutor.submit(student(501L), studentRequest("check-prepared"));
            AsyncExecutorTestFixture.await("task finishes", () -> runs.countByStatus("RUNNING") == 0);
        } finally {
            localExecutor.shutdown();
        }

        AgentGraphExecutionService.Prepared prepared = capturedPrepared.get();
        assertThat(prepared).isNotNull();
        assertThat(prepared).isNotInstanceOf(Serializable.class);
        ResolvedAgentModelConfig snapshot = prepared.modelSnapshot();
        assertThat(snapshot).isNotNull();
        assertThat(snapshot.globalRevision()).isEqualTo(7);
        assertThat(snapshot.modelName()).isEqualTo("model-v1");
        assertThat(snapshot.toString()).contains("apiKey=[REDACTED]").doesNotContain("sk-v1-secret");
        assertThat(prepared.toString()).doesNotContain("sk-v1-secret");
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

    private static RagContextAssembler ragAssembler() {
        AiRagProperties rag = new AiRagProperties();
        rag.setEnabled(true);
        return new RagContextAssembler(rag, new RagProperties(), mock(RagSearchService.class));
    }

    private static AgentGraphRequest studentRequest(String input) {
        return AgentGraphRequest.forStudent("STUDY_PLAN", input, 30, 1, 3);
    }

    private static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    private static final String YAML = """
            graphs:
              - graphId: student_driving_graph
                roleCode: STUDENT
                agentType: STUDENT_DRIVING
                supervisor:
                  name: student_supervisor
                  system_prompt: |
                    异步固定测试调度者。
                  instruction: 决定下一步调用哪个专家，或返回 FINISH。
                  allowed_targets: [student_author, FINISH]
                experts:
                  - name: student_author
                    description: 异步固定测试最终作者
                    system_prompt: |
                      你是异步固定测试最终作者，只产出交付物。
                    output_key: student_delivery
                    tools: []
                    is_final_author: true
                guardrails:
                  maxRounds: 10
                  maxLlmCalls: 20
                  maxTotalTokens: 60000
                  finalAuthorReserveMillis: 15000
            """;

    static final class BarrierModel implements ChatModel {

        private static final String FORMATTER_MARKER = "兼容格式化器";

        private final CountDownLatch releaseLatch;
        private final boolean blockFirstCall;
        private final AtomicBoolean firstBlocked = new AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicInteger entered = new java.util.concurrent.atomic.AtomicInteger();
        private final List<Prompt> prompts = new CopyOnWriteArrayList<>();

        BarrierModel(CountDownLatch releaseLatch, boolean blockFirstCall) {
            this.releaseLatch = releaseLatch;
            this.blockFirstCall = blockFirstCall;
        }

        int enteredBarrier() {
            return entered.get();
        }

        List<Prompt> prompts() {
            return List.copyOf(prompts);
        }

        long promptsContaining(String text) {
            return prompts.stream()
                    .filter(p -> instructionText(p).contains(text))
                    .count();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return handle(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(handle(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("barrier").build();
        }

        private ChatResponse handle(Prompt prompt) {
            prompts.add(prompt);
            if (blockFirstCall && firstBlocked.compareAndSet(false, true)) {
                entered.incrementAndGet();
                try {
                    if (!releaseLatch.await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("BarrierModel timeout");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted", e);
                }
            }
            String system = systemText(prompt);
            String all = instructionText(prompt);
            if (all.contains(FORMATTER_MARKER)) {
                return response("{}");
            }
            if (system.contains("Allowed targets:")) {
                if (all.contains("final author is locked")) {
                    return response("{\"agent\":\"FINISH\"}");
                }
                return response("{\"agent\":\"student_author\"}");
            }
            return response(AUTHOR_REPORT);
        }

        private static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse("");
        }

        private static String instructionText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining("\n"));
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
