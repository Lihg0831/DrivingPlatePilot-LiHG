package com.jiakao.ydt.agent.graph;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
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
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Task 15 的离线异步执行器脚手架（<strong>不属于生产代码</strong>）。
 *
 * <p>它把"真实生产协作者 + 内存运行行"拼成一条完整的异步链路：</p>
 * <ol>
 *   <li>真实 {@link AgentGraphConfigurationLoader}/{@link AgentGraphConfigurationValidator}
 *       + 真实的 {@link AgentGraphRegistry}（最小学生图：一个知识专家 + 一个最终作者），
 *       唯一模型入口是 {@link TracedChatModel}；</li>
 *   <li>真实 {@link AgentGraphExecutionService}（含 120 秒异步档位、事实读取、事实门禁、
 *       兼容格式化与轨迹），事实工具是离线 stub；</li>
 *   <li>真实 {@link AiAgentRunService}（{@code start}/{@code fail}/{@code complete}/
 *       {@code recoverStale}/{@code list}）跑在一张<strong>内存行表</strong>上
 *       （{@link RunStore}），因此断言的 RUNNING/FAILED 与 {@code expires_at} 都是真实写入语义；</li>
 *   <li>真实 {@link AgentGraphAsyncExecutor}（4 工作线程 + 8 排队，来自
 *       {@code ai.agent.graph.executor} 的配置缺省）。</li>
 * </ol>
 *
 * <p>全部离线：stub {@link ChatModel}、stub 工具、内存行表；不触网、不连 MySQL、不写文件。
 * {@link #close()} 释放模型屏障并关闭线程池，因此任何用例都不会留下活着的线程池。</p>
 */
final class AsyncExecutorTestFixture implements AutoCloseable {

    /** 学生图的 graphId（与 {@code AgentGraphExecutionService.STUDENT_GRAPH_ID} 逐字一致）。 */
    static final String STUDENT_GRAPH_ID = "student_driving_graph";

    /** 最小图的最终作者卡名。 */
    static final String AUTHOR = "t15_author";

    /** 最小图的知识专家卡名。 */
    static final String KNOWLEDGE_EXPERT = "knowledge_expert";

    /** 通过事实门禁的学生交付物（数字与章节都来自下面的 stub 事实）。 */
    static final String AUTHOR_TEXT = "本人：最近模拟成绩 88。";

    /** 知识专家的输出：后续路由请求里出现它就说明知识专家已经跑过。 */
    static final String KNOWLEDGE_DIGEST = "检索词：交通标志；命中 1 条题库证据。";

    /**
     * 兼容格式化器的提示词标记（与 {@code AgentCompatibilityFormatter} 的 system prompt
     * 和 {@code AgentGraphExecutionServiceTest.GraphStubModel} 的判别标记同一字面量）。
     */
    static final String FORMATTER_MARKER = "兼容格式化器";

    /** final author 锁定后 Supervisor 提示词里的标记（与框架一致）。 */
    static final String FINAL_AUTHOR_LOCKED = "final author is locked";

    private final AiAgentProperties properties = new AiAgentProperties();
    private final RunStore runs = new RunStore();
    private final AsyncGraphModel model = new AsyncGraphModel();

    /** 图内知识专家真正调用 {@code KNOWLEDGE_SEARCH} 时记下的服务端入参。 */
    private final List<DrivingAgentToolContext> knowledgeContexts = new CopyOnWriteArrayList<>();

    private final AgentGraphRegistry registry;
    private final AgentGraphExecutionService executionService;
    private final AgentGraphAsyncExecutor executor;

    AsyncExecutorTestFixture() {
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        DrivingAgentToolRegistry drivingTools = drivingTools();
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(List.of());
        GraphToolCallbackFactory toolCallbacks = new GraphToolCallbackFactory(
                drivingTools, roleTools, new ObjectMapper());
        TracedChatModel traced = new TracedChatModel(
                model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ByteArrayResource(
                        YAML.getBytes(StandardCharsets.UTF_8))),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                traced,
                new StudentAgentScopeResolver(),
                mock(AgentScopeResolver.class),
                toolCallbacks,
                properties.getGraph());
        executionService = new AgentGraphExecutionService(
                properties,
                registry,
                traced,
                new RoleAgentProfileRegistry(),
                mock(AgentScopeResolver.class),
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, new RoleAgentResultAssembler()),
                new RoleAgentResultAssembler(),
                ragAssembler(),
                runs.service());
        executor = new AgentGraphAsyncExecutor(executionService, properties);
    }

    // ------------------------------------------------------------------
    // 被测对象与协作者的只读句柄
    // ------------------------------------------------------------------

    AgentGraphAsyncExecutor executor() {
        return executor;
    }

    AgentGraphRegistry registry() {
        return registry;
    }

    AgentGraphExecutionService executionService() {
        return executionService;
    }

    /** 夹具的 AI 配置（异步交易/容量/轨迹都用同一份实例）。 */
    AiAgentProperties properties() {
        return properties;
    }

    RunStore runs() {
        return runs;
    }

    AsyncGraphModel model() {
        return model;
    }

    List<DrivingAgentToolContext> knowledgeContexts() {
        return List.copyOf(knowledgeContexts);
    }

    /** 服务端请求：学生入口（内部目标 STUDY_PLAN、科目 1、窗口 30 天）。 */
    static AgentGraphRequest studentRequest() {
        return AgentGraphRequest.forStudent("STUDY_PLAN", "复习交通标志", 30, 1, 3);
    }

    /** 带自定义任务文本的学生请求（用例靠它区分"哪条运行真的开跑了"）。 */
    static AgentGraphRequest studentRequest(String input) {
        return AgentGraphRequest.forStudent("STUDY_PLAN", input, 30, 1, 3);
    }

    static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    /** 让最小图的路由先走知识专家（默认直接走最终作者）。 */
    void routeToKnowledgeExpertFirst() {
        model.routeToKnowledgeExpertFirst();
    }

    /** 放开 stub 模型的屏障：所有被挡住的图运行继续跑完。 */
    void releaseBlockedCalls() {
        model.releaseBlockedCalls();
    }

    @Override
    public void close() {
        model.releaseBlockedCalls();
        executor.shutdown();
    }

    /**
     * 轮询等待某个条件成立；超时则用断言给出可读的失败（而不是让测试挂死）。
     */
    static void await(String description, BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20L);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(5L);
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 " + description + " 时被中断", interrupted);
            }
        }
        assertThat(condition.getAsBoolean()).as(description).isTrue();
    }

    // ------------------------------------------------------------------
    // 最小图的工具（离线 stub，形状与生产工具一致）
    // ------------------------------------------------------------------

    private DrivingAgentToolRegistry drivingTools() {
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, context -> new StudentProfileTool.Result(
                        true, "学员档案：科目一模拟记录可用。", "张三")),
                drivingTool(WrongBookTool.NAME, context -> new WrongBookTool.Result(
                        1, 3, 4, List.of(), Map.of("交通标志", 2), Map.of("判断题", 1))),
                drivingTool(MockExamStatsTool.NAME, context -> new MockExamStatsTool.Stats(
                        1, 2, 86.0, 88, 50.0, List.of(84, 88), "上升", List.of(11L),
                        List.of("交通标志"), List.of("判断题"))),
                drivingTool(DrivingKnowledgeTool.NAME, this::knowledgeResult)));
    }

    /**
     * 知识工具的真实形状：没有服务端科目就抛（与生产 {@link DrivingKnowledgeTool} 一致）。
     *
     * <p>事实阶段的（可选）知识读取在模型首次被调用<strong>之前</strong>发生，这里让它失败——
     * 可选事实工具失败只降级（partial caveat）。这样 {@link #knowledgeContexts} 里留下的就
     * <strong>只</strong>可能是图内知识专家经服务端知识通道发起的那一次调用，
     * 断言因此不会因为事实阶段恰好带着合法科目而假通过。</p>
     */
    private Object knowledgeResult(DrivingAgentToolContext context) {
        if (!model.graphStarted()) {
            throw new IllegalStateException("事实阶段的知识读取失败（可选工具，不得回显）");
        }
        knowledgeContexts.add(context);
        Integer subject = context.request().subject();
        if (subject == null) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return new DrivingKnowledgeTool.Result(List.of(new RagSearchItem(
                "question:11", 11L, 1, 2, "交通标志", "题库证据：交通标志共 2 类。",
                Map.of(), 0.92f)));
    }

    private static DrivingAgentTool drivingTool(String name,
                                                java.util.function.Function<DrivingAgentToolContext, Object> body) {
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

    /**
     * 最小学生图：graphId/roleCode/agentType 与生产一致，只有一张知识卡与一张最终作者卡。
     *
     * <p>它走的是<strong>生产</strong> loader/validator，因此"图链路"是真实实现；
     * 生产 YAML 的四张图由 {@code AgentGraphTopologyTest} 等既有测试覆盖。</p>
     */
    private static final String YAML = """
            graphs:
              - graphId: student_driving_graph
                roleCode: STUDENT
                agentType: STUDENT_DRIVING
                supervisor:
                  name: t15_supervisor
                  system_prompt: |
                    Task 15 测试用的占位调度者，只做路由决策，不产出交付物。
                  instruction: 决定下一步调用哪个专家，或返回 FINISH。
                  allowed_targets: [knowledge_expert, t15_author, FINISH]
                experts:
                  - name: knowledge_expert
                    description: Task 15 测试的占位知识检索专家
                    system_prompt: |
                      你是题库知识检索专家，只允许调用 KNOWLEDGE_SEARCH。
                    output_key: t15_knowledge
                    tools: [KNOWLEDGE_SEARCH]
                    is_final_author: false
                  - name: t15_author
                    description: Task 15 测试的占位最终作者
                    system_prompt: |
                      你是占位最终作者，只产出交付物。
                    output_key: t15_delivery
                    tools: []
                    is_final_author: true
                guardrails:
                  maxRounds: 10
                  maxLlmCalls: 24
                  maxTotalTokens: 60000
                  finalAuthorReserveMillis: 15000
            """;

    // ------------------------------------------------------------------
    // 离线 stub provider（无跨调用可变状态，可被多个 worker 并发调用）
    // ------------------------------------------------------------------

    /**
     * 内容驱动的离线 stub provider：路由请求看历史里有没有知识专家的输出与 final author 锁定标记，
     * 专家请求看自己的角色卡 system prompt。除屏障（{@link #holdCalls}）之外没有跨调用状态，
     * 因此 4 个 worker 并发跑同一张图不会互相抢脚本。
     */
    static final class AsyncGraphModel implements ChatModel {

        private final AtomicInteger arrivals = new AtomicInteger();
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicBoolean holdCalls = new AtomicBoolean(true);
        private final AtomicBoolean routeToKnowledgeExpert = new AtomicBoolean();
        private final AtomicBoolean knowledgeToolIssued = new AtomicBoolean();

        /** 每次模型调用收到的提示词：用例用它证明"哪一条运行的输入真的走到了模型"。 */
        private final List<Prompt> prompts = new CopyOnWriteArrayList<>();

        /** 到达屏障（或已放开）的模型调用次数：饱和证明用的是"真的有 4 个 worker 在图里"。 */
        int arrivals() {
            return arrivals.get();
        }

        /** 提示词里出现过给定文本的调用次数（用来判断某一条运行是否真的开跑了）。 */
        long promptsContaining(String text) {
            return prompts.stream()
                    .filter(prompt -> instructionText(prompt).contains(text))
                    .count();
        }

        /** 图是否已经开跑：第一次模型调用之前都是事实阶段。 */
        boolean graphStarted() {
            return arrivals.get() > 0;
        }

        void routeToKnowledgeExpertFirst() {
            routeToKnowledgeExpert.set(true);
        }

        void holdCalls(boolean hold) {
            holdCalls.set(hold);
            if (!hold) {
                releaseBlockedCalls();
            }
        }

        void releaseBlockedCalls() {
            release.countDown();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            awaitBarrier();
            return dispatch(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            prompts.add(prompt);
            awaitBarrier();
            return Flux.just(dispatch(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder()
                    .model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        private void awaitBarrier() {
            arrivals.incrementAndGet();
            if (!holdCalls.get()) {
                return;
            }
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Task 15 测试的 stub 模型屏障超时");
                }
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Task 15 测试的 stub 模型被中断", interrupted);
            }
        }

        private ChatResponse dispatch(Prompt prompt) {
            String system = systemText(prompt);
            String all = instructionText(prompt);
            if (all.contains(FORMATTER_MARKER)) {
                return response("{}");
            }
            if (system.contains("Allowed targets:")) {
                if (all.contains(FINAL_AUTHOR_LOCKED)) {
                    return response("{\"agent\":\"FINISH\"}");
                }
                if (routeToKnowledgeExpert.get() && !all.contains(KNOWLEDGE_DIGEST)) {
                    return response("{\"agent\":\"" + KNOWLEDGE_EXPERT + "\"}");
                }
                return response("{\"agent\":\"" + AUTHOR + "\"}");
            }
            if (system.contains(DrivingKnowledgeTool.NAME)) {
                if (knowledgeToolIssued.compareAndSet(false, true)) {
                    return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                            .content("先查题库")
                            .toolCalls(List.of(new AssistantMessage.ToolCall(
                                    "call-1", "function", DrivingKnowledgeTool.NAME, "{}")))
                            .build())));
                }
                return response(KNOWLEDGE_DIGEST);
            }
            return response(AUTHOR_TEXT);
        }

        static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse("");
        }

        static String instructionText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .map(Message::getText)
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.joining("\n"));
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }

    // ------------------------------------------------------------------
    // 内存运行行表 + MyBatis mapper 桩（真实 AiAgentRunService 的存储）
    // ------------------------------------------------------------------

    /**
     * 内存运行行表：让<strong>真实</strong> {@link AiAgentRunService} 在离线下跑起来。
     *
     * <p>mapper 桩只实现本类用例真实走到的四条语句：{@code insert}、按 id（+ 可选
     * {@code status=RUNNING} 条件）的 {@code selectOne}/{@code update}、以及
     * {@code recoverStale} 的"属主 + RUNNING + 已过期"批量 {@code update}。
     * 于是 {@code expires_at}、条件终态写入与 stale 恢复都是真实语义，不是测试里另写的一份。
     * 见 {@code AiAgentRunServiceTest}：同一套"mock mapper + 真实服务"的装配方式。</p>
     */
    static final class RunStore {

        private static final AtomicBoolean MAPPING_READY = new AtomicBoolean();

        private final Map<Long, BizAiAgentRun> rows = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong(5_000L);
        private final AiAgentRunService service;

        RunStore() {
            initializeMapping();
            BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
            when(mapper.insert(any())).thenAnswer(invocation -> {
                BizAiAgentRun row = invocation.getArgument(0);
                long id = ids.incrementAndGet();
                row.setId(id);
                rows.put(id, row);
                return 1;
            });
            when(mapper.selectOne(any())).thenAnswer(invocation -> {
                Wrapper<BizAiAgentRun> wrapper = invocation.getArgument(0);
                Long id = boundId(wrapper);
                BizAiAgentRun row = id == null ? null : rows.get(id);
                if (row == null) {
                    return null;
                }
                return matchesCondition(wrapper, row) ? row : null;
            });
            when(mapper.update(any(), any())).thenAnswer(invocation -> {
                BizAiAgentRun patch = invocation.getArgument(0);
                Wrapper<BizAiAgentRun> wrapper = invocation.getArgument(1);
                List<BizAiAgentRun> targets = targetsOf(wrapper);
                targets.forEach(row -> apply(row, patch, wrapper));
                return targets.size();
            });
            when(mapper.selectPage(any(), any())).thenAnswer(invocation -> {
                Page<BizAiAgentRun> page = invocation.getArgument(0);
                Wrapper<BizAiAgentRun> wrapper = invocation.getArgument(1);
                List<BizAiAgentRun> matched = rows.values().stream()
                        .filter(row -> matchesCondition(wrapper, row))
                        .sorted(Comparator.comparing(BizAiAgentRun::getId).reversed())
                        .toList();
                page.setTotal(matched.size());
                page.setRecords(matched.stream().limit(page.getSize()).toList());
                return page;
            });
            this.service = new AiAgentRunService(mapper, new AiHistoryJsonCodec(new ObjectMapper()));
        }

        /** MyBatis-Plus 的 Lambda 列缓存需要 TableInfo：与 {@code AiAgentRunServiceTest} 同一初始化。 */
        private static void initializeMapping() {
            if (!MAPPING_READY.compareAndSet(false, true)) {
                return;
            }
            MapperBuilderAssistant assistant =
                    new MapperBuilderAssistant(new MybatisConfiguration(), "task15-async-executor-test");
            assistant.setCurrentNamespace(AsyncExecutorTestFixture.class.getName());
            TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
        }

        AiAgentRunService service() {
            return service;
        }

        List<BizAiAgentRun> all() {
            return rows.values().stream()
                    .sorted(Comparator.comparing(BizAiAgentRun::getId))
                    .toList();
        }

        long countByStatus(String status) {
            return rows.values().stream().filter(row -> status.equals(row.getStatus())).count();
        }

        BizAiAgentRun findLast() {
            return rows.values().stream()
                    .max(Comparator.comparing(BizAiAgentRun::getId))
                    .orElse(null);
        }

        BizAiAgentRun require(long runId) {
            BizAiAgentRun row = rows.get(runId);
            assertThat(row).as("运行行 %s 必须存在", runId).isNotNull();
            return row;
        }

        /** 把一行的 {@code expires_at} 拨到过去，模拟 worker 消失/服务重启后没人再写终态的行。 */
        void expire(long runId) {
            require(runId).setExpiresAt(LocalDateTime.now().minusSeconds(1));
        }

        /**
         * 一次 {@code update} 命中的行。
         *
         * <p>目标识别只认<strong>真正绑定到 {@code id} 列</strong>的那个具名参数（
         * {@link #boundId}），不再"扫到任意一个等于已知行 id 的 Long 就当目标"——userId 与 runId
         * 数值相同时也不会误伤。</p>
         */
        private List<BizAiAgentRun> targetsOf(Wrapper<BizAiAgentRun> wrapper) {
            Long id = boundId(wrapper);
            if (id != null) {
                BizAiAgentRun row = rows.get(id);
                return row == null || !matchesCondition(wrapper, row) ? List.of() : List.of(row);
            }
            // recoverStale：属主 + RUNNING + expires_at < now（now 是 expires_at 条件的绑定值）。
            Object bound = boundLessThan(wrapper, "expires_at");
            LocalDateTime deadline = bound instanceof LocalDateTime value ? value : LocalDateTime.now();
            return rows.values().stream()
                    .filter(row -> matchesCondition(wrapper, row))
                    .filter(row -> row.getExpiresAt() != null && row.getExpiresAt().isBefore(deadline))
                    .toList();
        }

        /** 绑定到 {@code id} 列的那个具名参数（没有 id 条件时为 {@code null}）。 */
        private static Long boundId(Wrapper<BizAiAgentRun> wrapper) {
            return boundValue(wrapper, "id") instanceof Long id ? id : null;
        }

        /**
         * 逐列核对等值条件：SQL 片段里出现 {@code user_id =}/{@code role_code =}/{@code agent_type =}/
         * {@code status =} 时，该列绑定的值必须与行一致。
         *
         * <p>这样分页的 {@code agent_type} 过滤与终态的 {@code status = 'RUNNING'} 条件都是<em>真的
         * 被核对过</em>的，而不是被夹具默默丢掉。</p>
         */
        private static boolean matchesCondition(Wrapper<BizAiAgentRun> wrapper, BizAiAgentRun row) {
            return matchesColumn(wrapper, "user_id", row.getUserId())
                    && matchesColumn(wrapper, "role_code", row.getRoleCode())
                    && matchesColumn(wrapper, "agent_type", row.getAgentType())
                    && matchesColumn(wrapper, "status", row.getStatus());
        }

        private static boolean matchesColumn(Wrapper<BizAiAgentRun> wrapper, String column, Object value) {
            Object bound = boundValue(wrapper, column);
            return bound == null || bound.equals(value);
        }

        /**
         * 从 SQL 片段里取某列<strong>等值</strong>条件绑定的具名参数值；没有该条件时返回 {@code null}。
         */
        private static Object boundValue(Wrapper<BizAiAgentRun> wrapper, String column) {
            return bound(wrapper, column, "=");
        }

        /** 同上，但取 {@code column < value} 形式（{@code recoverStale} 的过期条件）。 */
        private static Object boundLessThan(Wrapper<BizAiAgentRun> wrapper, String column) {
            return bound(wrapper, column, "<");
        }

        /**
         * 条件里"某一列 与 某个具名参数"的绑定值。
         *
         * <p>列名前面必须是行首、空白或左括号（MyBatis-Plus 会把整段括起来），因此
         * {@code id} 不会命中 {@code user_id}。占位符写作
         * {@code #{ew.paramNameValuePairs.MPGENVAL1}}，而参数表的键是最后一段
         * （{@code MPGENVAL1}），因此这里取最后一个点之后的部分。</p>
         */
        private static Object bound(Wrapper<BizAiAgentRun> wrapper, String column, String operator) {
            Matcher matcher = Pattern.compile(
                            "(?:^|[\\s(])" + column + "\\s*" + Pattern.quote(operator) + "\\s*#\\{([^}]+)}")
                    .matcher(wrapper.getSqlSegment());
            if (!matcher.find()) {
                return null;
            }
            String placeholder = matcher.group(1);
            int separator = placeholder.lastIndexOf('.');
            String key = separator < 0 ? placeholder : placeholder.substring(separator + 1);
            return paramsOf(wrapper).get(key);
        }

        /**
         * 条件里的具名参数（{@code id = #{...}} 的实际值）。{@link Wrapper} 是抽象基类，
         * 参数表在 {@link AbstractWrapper} 上——与 {@code AiAgentRunServiceTest} 读同一条通道。
         *
         * <p><strong>必须先取一次 {@code getSqlSegment()}</strong>：MyBatis-Plus 是在生成 SQL
         * 片段时才把条件值填进 {@code paramNameValuePairs} 的，早于它读会得到空表。</p>
         */
        private static Map<String, Object> paramsOf(Wrapper<BizAiAgentRun> wrapper) {
            if (!(wrapper instanceof AbstractWrapper<?, ?, ?> conditional)) {
                return Map.of();
            }
            conditional.getSqlSegment();
            return conditional.getParamNameValuePairs();
        }

        /**
         * 复制补丁里非 null 的字段（MyBatis-Plus 的 {@code NOT_NULL} 更新策略），
         * 并执行条件更新自带的 {@code setSql}（{@code recoverStale} 的
         * {@code duration_ms = TIMESTAMPDIFF(...)}）——绝不静默丢掉一条更新子句。
         */
        private static void apply(BizAiAgentRun row, BizAiAgentRun patch,
                                  Wrapper<BizAiAgentRun> wrapper) {
            if (patch.getGraphId() != null) {
                row.setGraphId(patch.getGraphId());
            }
            if (patch.getStatus() != null) {
                row.setStatus(patch.getStatus());
            }
            if (patch.getDegraded() != null) {
                row.setDegraded(patch.getDegraded());
            }
            if (patch.getResultJson() != null) {
                row.setResultJson(patch.getResultJson());
            }
            if (patch.getToolTraceJson() != null) {
                row.setToolTraceJson(patch.getToolTraceJson());
            }
            if (patch.getTrajectoryJson() != null) {
                row.setTrajectoryJson(patch.getTrajectoryJson());
            }
            if (patch.getSummary() != null) {
                row.setSummary(patch.getSummary());
            }
            if (patch.getErrorType() != null) {
                row.setErrorType(patch.getErrorType());
            }
            if (patch.getErrorMessage() != null) {
                row.setErrorMessage(patch.getErrorMessage());
            }
            if (patch.getCompletedAt() != null) {
                row.setCompletedAt(patch.getCompletedAt());
            }
            if (patch.getDurationMs() != null) {
                row.setDurationMs(patch.getDurationMs());
            }
            if (patch.getUpdateTime() != null) {
                row.setUpdateTime(patch.getUpdateTime());
            }
            applySqlSet(row, wrapper);
        }

        /**
         * {@code setSql} 的语义（{@code recoverStale} 写耗时）：
         * {@code duration_ms = TIMESTAMPDIFF(MICROSECOND, started_at, NOW(3)) / 1000}。
         */
        private static void applySqlSet(BizAiAgentRun row, Wrapper<BizAiAgentRun> wrapper) {
            if (!(wrapper instanceof AbstractWrapper<?, ?, ?> conditional)) {
                return;
            }
            String sqlSet = conditional.getSqlSet();
            if (sqlSet == null || !sqlSet.contains("duration_ms")) {
                return;
            }
            LocalDateTime end = row.getCompletedAt() == null ? LocalDateTime.now() : row.getCompletedAt();
            if (row.getStartedAt() != null) {
                row.setDurationMs(Math.max(0L, java.time.Duration.between(row.getStartedAt(), end).toMillis()));
            }
        }
    }

    // ------------------------------------------------------------------
    // 事务边界（Important 2：建行必须在交接之前提交）
    // ------------------------------------------------------------------

    /**
     * 记录事务边界的内存事务管理器（不碰数据库）：异步建行的 {@code REQUIRES_NEW} 语义靠它证明。
     *
     * <p>{@link AbstractPlatformTransactionManager} 负责传播语义（外层事务挂起/恢复），本类只记录
     * begin/commit 的先后。用例因此可以断言"建行事务在外层事务提交<strong>之前</strong>就提交了"——
     * 没有 {@code REQUIRES_NEW} 时建行只会加入外层事务，那个断言会失败。</p>
     */
    static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<String> events = new CopyOnWriteArrayList<>();
        private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return depth.get() > 0;
        }

        /**
         * 挂起 = "不动它"：本管理器的事务状态只在本线程的 {@code depth} 里，
         * 因此 {@code REQUIRES_NEW} 只需要再叠一层（{@code AbstractPlatformTransactionManager}
         * 默认会抛 {@code TransactionSuspensionNotSupportedException}，对内存管理器没有意义）。
         */
        @Override
        protected Object doSuspend(Object transaction) {
            return null;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            depth.set(depth.get() + 1);
            events.add("begin:" + definition.getPropagationBehavior());
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            depth.set(Math.max(0, depth.get() - 1));
            events.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            depth.set(Math.max(0, depth.get() - 1));
            events.add("rollback");
        }

        int commits() {
            return (int) events.stream().filter("commit"::equals).count();
        }

        boolean isActive() {
            return depth.get() > 0;
        }

        List<String> events() {
            return List.copyOf(events);
        }
    }

    /**
     * 用真实事务 AOP 代理包住夹具的执行服务：{@code @Transactional(REQUIRES_NEW)} 的建行语义
     * 只有在代理上才成立（直接 {@code new} 出来的实例上注解是惰性的）。
     */
    static AnnotationConfigApplicationContext transactionContext(
            RecordingTransactionManager transactions, AsyncExecutorTestFixture fixture) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean("task15TransactionManager", PlatformTransactionManager.class,
                () -> transactions);
        context.registerBean("task15ExecutionService", AgentGraphExecutionService.class,
                fixture::executionService);
        context.register(TransactionProxyConfiguration.class);
        context.refresh();
        return context;
    }

    /** {@code @EnableTransactionManagement} 的最小配置：让上面的执行服务 Bean 变成事务代理。 */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionProxyConfiguration {
    }
}
