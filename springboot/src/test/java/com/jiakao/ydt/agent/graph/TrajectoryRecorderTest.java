package com.jiakao.ydt.agent.graph;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.trajectory.DatabaseTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.JsonlTrajectoryWriter;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryPersistenceConfiguration;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecord;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryReplayService;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryTurnLogWriter;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 轨迹事件完整字段、脱敏与并发记账合同（设计 §11.2，计划 Task 8 Step 1）。
 *
 * <p>被证明的行为：</p>
 * <ol>
 *   <li>事件字段齐全：{@code turn}/{@code llmCallIndex}/{@code model}/{@code systemPromptHash}/
 *       {@code inputHash}/{@code outputHash}/{@code usageSource}/token 与 {@code toolCalls}；</li>
 *   <li>只保存脱敏文本的 hash——JWT / jdbc SQL / 手机号 / 密码 / 邮箱 / 完整 prompt 都不落进事件；</li>
 *   <li>{@code systemPromptHash} 对不变的 prompt 配置稳定、prompt 一改就变；</li>
 *   <li>{@code usageSource} 只取 {@code provider} 或 {@code estimate}，两者不混；</li>
 *   <li>{@code eventsFrom(cursor)} 的 delta 与随后的写入原子成对：并发记账下 seq 不重不漏
 *       （Task 4 遗留项）。</li>
 * </ol>
 */
class TrajectoryRecorderTest {

    private static final String GRAPH_ID = "student_driving_graph";
    private static final String ROLE = "STUDENT";
    private static final String AGENT = "student_profile_expert";
    private static final String OUTPUT_KEY = "student_study_plan";
    private static final String ROUTING_SYSTEM_PROMPT = "你是调度者，只依据闭集选择下一个目标。";

    /** Task 13：一次运行的记录 ID（事件在产生点就带上它）。 */
    private static final long RUN_ID = 91L;

    /** 测试用的严格 ObjectMapper（与生产 codec 的 JSON 口径一致）。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 一次调用里同时出现的敏感形态：JWT、jdbc SQL、手机号、密码、邮箱。 */
    private static final String SENSITIVE_PROMPT = """
            请分析学员 13800138000 的档案。
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abcdefghijklmnop
            jdbc:mysql://10.0.0.9:3306/driving?user=root&password=SuperSecret123
            password=SuperSecret123
            contact: teacher@example.com""";

    @Test
    void modelEventContainsHashesUsageAndCallIndex() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useRunContext(AgentGraphRunContext.sync());
        TracedChatModel model = new TracedChatModel(new ProviderUsageChatModel(910, 188), "qwen-plus");

        // 前 7 次调用占用 llmCallIndex 0..6；本次是被断言的第 8 次真实调用（索引 7）。
        recorder.beginTurn(2);
        recorder.useOutputKey(OUTPUT_KEY);
        for (int index = 0; index < 7; index++) {
            recorder.recordModel(AgentTrajectoryEvent.MODEL, AGENT, "qwen-plus", "sys-" + index,
                    "in-" + index, "out-" + index,
                    new AgentTrajectoryRecorder.UsageReport(1, 1, "provider"), 1L, null, OUTPUT_KEY);
        }

        ChatResponse response = model.call(new Prompt(List.of(
                new SystemMessage("你是专家"), new UserMessage("hello"))), scope(recorder));

        AgentTrajectoryEvent event = recorder.last("model");

        assertThat(event.turn()).isEqualTo(2);
        assertThat(event.llmCallIndex()).isEqualTo(7);
        assertThat(event.model()).isEqualTo("qwen-plus");
        assertThat(event.systemPromptHash()).hasSize(64);
        assertThat(event.inputHash()).hasSize(64);
        assertThat(event.outputHash()).hasSize(64);
        assertThat(event.usageSource()).isEqualTo("provider");
        assertThat(event.toolCalls()).isNotNull();
        assertThat(event.promptTokens()).isEqualTo(910);
        assertThat(event.completionTokens()).isEqualTo(188);
        assertThat(event.totalTokens()).isEqualTo(1098);
        assertThat(event.outputKey()).isEqualTo(OUTPUT_KEY);
        assertThat(event.durationMs()).isNotNegative();
        assertThat(response.getResult().getOutput().getText()).isNotBlank();
        assertThat(recorder.llmCallCount()).isEqualTo(8);
    }

    @Test
    void providerAbsentUsageIsLabelledAsEstimateAndNeverMixed() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        TracedChatModel model = new TracedChatModel(new NoUsageChatModel(), "qwen-plus");

        model.call(new Prompt("请给出学习计划"), scope(recorder));

        AgentTrajectoryEvent event = recorder.last("model");
        assertThat(event.usageSource()).isEqualTo("estimate");
        assertThat(event.promptTokens()).isPositive();
        assertThat(event.completionTokens()).isPositive();
        assertThat(event.totalTokens()).isEqualTo(event.promptTokens() + event.completionTokens());
    }

    @Test
    void storedEventNeverContainsJwtSqlPhonePasswordOrFullPrompt() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        TracedChatModel model = new TracedChatModel(new NoUsageChatModel(), "qwen-plus");

        model.call(new Prompt(SENSITIVE_PROMPT), scope(recorder));

        AgentTrajectoryEvent event = recorder.last("model");
        String stored = String.join("|", event.summary(), event.inputHash(),
                event.outputHash(), event.systemPromptHash());
        assertThat(stored).doesNotContain("13800138000", "jdbc:", "SuperSecret123",
                "teacher@example.com", "eyJhbGciOiJIUzI1NiJ9");
        assertThat(event.summary()).doesNotContain("请分析学员");
        assertThat(event.summary().length())
                .as("摘要最多 200 字")
                .isLessThanOrEqualTo(AgentTrajectoryEvent.SUMMARY_MAX_CHARS);

        // hash 必须建立在脱敏后的文本上：把脱敏文本再喂进去必须得到同一个 hash。
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(SENSITIVE_PROMPT);
        assertThat(redacted).doesNotContain("13800138000", "SuperSecret123");
        assertThat(AgentTrajectoryRecorder.hashOf(redacted))
                .as("inputHash 是对脱敏文本的 SHA-256，不是对原文")
                .isEqualTo(event.inputHash())
                .isNotEqualTo(AgentTrajectoryRecorder.hashOf(SENSITIVE_PROMPT));
    }

    @Test
    void systemPromptHashIsStableForUnchangedConfigurationAndChangesWithTheRoutingPrompt() {
        TracedChatModel model = new TracedChatModel(new NoUsageChatModel(), "qwen-plus");

        String first = systemPromptHashOf(model, ROUTING_SYSTEM_PROMPT);

        assertThat(systemPromptHashOf(model, ROUTING_SYSTEM_PROMPT))
                .as("配置不变时 systemPromptHash 必须稳定")
                .isEqualTo(first);
        assertThat(systemPromptHashOf(model, ROUTING_SYSTEM_PROMPT + " 只返回 JSON。"))
                .as("路由 prompt 修改后 systemPromptHash 必须变化")
                .isNotEqualTo(first);
    }

    @Test
    void modelInputIsRedactedBeforeItIsHashed() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        TracedChatModel model = new TracedChatModel(new NoUsageChatModel(), "qwen-plus");

        model.call(new Prompt(SENSITIVE_PROMPT), scope(recorder));

        AgentTrajectoryEvent event = recorder.last("model");
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(SENSITIVE_PROMPT);
        assertThat(event.inputHash()).isEqualTo(AgentTrajectoryRecorder.hashOf(redacted));
        assertThat(event.inputChars()).isEqualTo(redacted.length());
    }

    /**
     * Task 4 的原子 delta 契约：每个 worker 在<strong>每个</strong>事件上都“先取 cursor、再写、
     * 再读 {@code eventsFrom(cursor)}”，最后断言
     * <ol>
     *   <li>每个 delta 都至少包含 worker 自己刚写下的那条（读发生在写之后）；</li>
     *   <li>所有 delta 的并集恰好等于全集——即没有任何已提交事件掉出所有 delta。</li>
     * </ol>
     *
     * <p>这样才真正测到 {@code eventsFrom(cursor)}：如果它退化成不加锁的 {@code subList} 拷贝，
     * 并发写入会让某些事件掉出所有区间，并集就会缺元素。</p>
     */
    @Test
    void eventDeltaIsAtomicWithWritesUnderConcurrentAccounting() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        int threads = 6;
        int perThread = 40;
        int expected = threads * perThread;
        List<List<AgentTrajectoryEvent>> deltas = java.util.Collections.synchronizedList(new ArrayList<>());

        runConcurrently(threads, index -> {
            int cursor = recorder.size();
            AgentTrajectoryEvent written = recorder.recordModel(AgentTrajectoryEvent.MODEL, AGENT,
                    "qwen-plus", "sys", "in", "out",
                    AgentTrajectoryRecorder.UsageReport.provider(1, 1), 1L, null, "student_study_plan");
            List<AgentTrajectoryEvent> delta = recorder.eventsFrom(cursor);
            synchronized (deltas) {
                deltas.add(delta);
            }
            assertThat(delta)
                    .as("delta 读必须覆盖 worker 自己刚写下的事件（读发生在写之后）")
                    .anySatisfy(event -> assertThat(event.seq()).isEqualTo(written.seq()));
        }, perThread);

        assertThat(recorder.size()).isEqualTo(expected);
        assertThat(recorder.events()).extracting(AgentTrajectoryEvent::seq)
                .doesNotHaveDuplicates()
                .containsExactlyElementsOf(IntStream.range(0, expected).boxed().toList());

        // 并集：每个已提交事件都至少出现在某个 delta 里（无缺口）。
        List<Integer> covered = new ArrayList<>();
        deltas.forEach(delta -> delta.forEach(event -> covered.add(event.seq())));
        assertThat(covered.stream().distinct().sorted().toList())
                .as("所有并发 delta 的并集必须恰好覆盖全部事件，无缺口")
                .containsExactlyElementsOf(IntStream.range(0, expected).boxed().toList());
        assertThat(deltas).hasSize(expected);
    }

    @Test
    void toolEventCarriesStructuredToolCallsAndNeverTheRawArguments() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useGraphModel("qwen-plus");
        String argsJson = "{\"studentId\":13800138000,\"password=SuperSecret123\":true}";

        AgentTrajectoryEvent event = recorder.recordTool("STUDENT_PROFILE", argsJson, true,
                RoleAgentSensitiveDataPolicy.redactModelText("档案结果"));

        assertThat(event.event()).isEqualTo(AgentTrajectoryEvent.TOOL);
        assertThat(event.model())
                .as("工具事件带本次运行的 pinned 图模型，而不是 null")
                .isEqualTo("qwen-plus");
        assertThat(event.toolCalls()).hasSize(1);
        AgentTrajectoryEvent.ToolCall call = event.toolCalls().get(0);
        assertThat(call.name()).isEqualTo("STUDENT_PROFILE");
        assertThat(call.ok()).isTrue();
        assertThat(call.argsHash()).hasSize(64);
        assertThat(call.resultChars()).isPositive();
        assertThat(event.usageSource())
                .as("工具事件不调用模型：来源为空串，而不是编一个 provider/estimate")
                .isEmpty();
        assertThat(event.totalTokens()).isZero();
        assertThat(event.systemPromptHash()).isEmpty();
        assertThat(event.llmCallIndex()).isEqualTo(recorder.llmCallCount());

        // 参数原文绝不落盘：hash 只对应脱敏后的参数文本。
        String stored = event.summary() + "|" + call.argsHash();
        assertThat(stored).doesNotContain("13800138000", "SuperSecret123");
        assertThat(call.argsHash())
                .isEqualTo(AgentTrajectoryRecorder.hashOf(
                        RoleAgentSensitiveDataPolicy.redactModelText(argsJson)));
    }

    @Test
    void everyNonEmptyUsageSourceIsExactlyProviderOrEstimate() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        TracedChatModel withUsage = new TracedChatModel(new ProviderUsageChatModel(5, 5), "qwen-plus");
        TracedChatModel withoutUsage = new TracedChatModel(new NoUsageChatModel(), "qwen-plus");

        withUsage.call(new Prompt("with usage"), scope(recorder));
        withoutUsage.call(new Prompt("without usage"), scope(recorder));
        recorder.recordTool("STUDENT_PROFILE", "{}", true, "ok");

        assertThat(recorder.events()).allSatisfy(event -> assertThat(event.usageSource())
                .as("非空 usageSource 必须恰为 provider 或 estimate（P33-3 不变式）")
                .satisfiesAnyOf(
                        source -> assertThat(source).isEqualTo(AgentTrajectoryEvent.USAGE_PROVIDER),
                        source -> assertThat(source).isEqualTo(AgentTrajectoryEvent.USAGE_ESTIMATE),
                        source -> assertThat(source).isEmpty()));
        assertThat(recorder.events())
                .filteredOn(event -> AgentTrajectoryEvent.TOOL.equals(event.event()))
                .allSatisfy(event -> assertThat(event.usageSource()).isEmpty());
    }

    @Test
    void parallelBranchReservationIsAtomicAcrossReserveAndRelease() throws Exception {
        AgentGraphRunContext runContext = AgentGraphRunContext.of(Duration.ofSeconds(40));
        AtomicInteger granted = new AtomicInteger();
        runConcurrently(4, index -> {
            AgentGraphRunContext.Reservation reservation = runContext.reserve(GRAPH_ID, AGENT);
            assertThat(reservation.granted()).isPositive();
            granted.incrementAndGet();
            // 立刻归还：只消耗 1ms 的“模型时间”，因此预算必须回到起点。
            runContext.release(reservation, Duration.ofMillis(1));
        }, 25);

        assertThat(granted.get()).isEqualTo(100);
        assertThat(runContext.remaining())
                .as("保留后立刻归还：100 次调用各自只消耗 1ms，剩余预算必须回到 40s 以内 200ms 的误差带")
                .isCloseTo(Duration.ofSeconds(40), Duration.ofMillis(200));
        assertThat(runContext.reserved()).isZero();
        assertThat(runContext.callsGranted()).isEqualTo(100);
    }

    // ------------------------------------------------------------------
    // Task 13: 持久化面向的 recorder（DB 载荷 + 可选 JSONL）与 runId
    // ------------------------------------------------------------------

    /**
     * brief Step 1 的等价合同：默认配置<strong>编码数据库载荷、不碰 JSONL</strong>。
     *
     * <p>{@code encode} 返回的就是调用方写进 {@code trajectory_json} 的那个字符串；默认配置
     * （{@link AiAgentProperties.Graph.Trajectory} 的缺省实例）必须给出非空载荷，而
     * {@code mirror} <strong>完全不碰</strong> JSONL writer——不是"写了再删"，而是根本没有交互。</p>
     */
    @Test
    void defaultsEncodeTheDatabasePayloadButNeverTouchJsonl() throws Exception {
        JsonlTrajectoryWriter jsonlWriter = mock(JsonlTrajectoryWriter.class);
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph().getTrajectory(), new AiHistoryJsonCodec(JSON),
                jsonlWriter, null);

        String payload = recorder.encode(record(RUN_ID));
        recorder.mirror(record(RUN_ID));

        assertThat(payload).isNotEmpty();
        assertThat(JSON.readTree(payload).isArray()).isTrue();
        verifyNoInteractions(jsonlWriter);
    }

    /** 落库载荷必须是与 Task 12 逐字一致的<strong>裸脱敏数组</strong>（不是包装对象）。 */
    @Test
    void databasePayloadIsABareRedactedEventArray() throws Exception {
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph().getTrajectory(), new AiHistoryJsonCodec(JSON), null,
                null);

        String payload = recorder.encode(record(RUN_ID));

        JsonNode tree = JSON.readTree(payload);
        assertThat(tree.isArray())
                .as("trajectory_json 是裸数组：Task 16 的读者按数组解析")
                .isTrue();
        assertThat(tree).hasSize(3);
        assertThat(tree.get(0).get("runId").asLong()).isEqualTo(RUN_ID);
        assertThat(payload)
                .contains("\"event\":\"route\"")
                .doesNotContain("13800138000", "SuperSecret123");
    }

    /** 数据库 sink 关闭时不产生载荷（调用方因此不写该列）。 */
    @Test
    void databaseDisabledEncodesNothing() {
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(false, false, "unused.jsonl"),
                new AiHistoryJsonCodec(JSON), null, null);

        assertThat(recorder.encode(record(RUN_ID))).isEmpty();
    }

    /** JSONL 只在 {@code jsonl-enabled=true} 时由 {@code mirror} 追加，一行一个运行。 */
    @Test
    void jsonlSinkAppendsOneJsonLinePerRunOnlyWhenEnabled(@TempDir Path temp) throws Exception {
        Path jsonlPath = temp.resolve("agent-trajectory.jsonl");
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(true, true, jsonlPath.toString()),
                new AiHistoryJsonCodec(JSON), new JsonlTrajectoryWriter(jsonlPath, JSON), null);

        recorder.mirror(record(RUN_ID));
        recorder.mirror(record(RUN_ID + 1));

        List<String> lines = Files.readAllLines(jsonlPath, StandardCharsets.UTF_8);
        assertThat(lines).hasSize(2);
        JsonNode first = JSON.readTree(lines.get(0));
        assertThat(first.get("runId").asLong()).isEqualTo(RUN_ID);
        assertThat(first.get("graphId").asText()).isEqualTo(GRAPH_ID);
        assertThat(first.get("events").isArray()).isTrue();
        assertThat(lines.get(1)).contains("\"runId\":" + (RUN_ID + 1));
    }

    /**
     * 默认配置（{@code jsonl-enabled=false}）<strong>没有任何文件副作用</strong>：
     * 既不在配置路径上创建文件，也不创建<em>真实的缺省路径</em>
     * （{@code logs/agent-trajectory.jsonl}，相对于测试工作目录 {@code springboot/}）。
     */
    @Test
    void defaultJsonlConfigurationCreatesNoFile(@TempDir Path temp) {
        AiAgentProperties.Graph.Trajectory defaults = new AiAgentProperties.Graph().getTrajectory();
        assertThat(defaults.isDatabaseEnabled()).isTrue();
        assertThat(defaults.isJsonlEnabled()).isFalse();
        assertThat(defaults.getJsonlPath()).isEqualTo("logs/agent-trajectory.jsonl");

        Path configured = temp.resolve("agent-trajectory.jsonl");
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(true, false, configured.toString()),
                new AiHistoryJsonCodec(JSON), new JsonlTrajectoryWriter(configured, JSON), null);

        recorder.mirror(record(RUN_ID));

        assertThat(Files.notExists(configured))
                .as("JSONL 默认关闭：配置路径上绝不能出现文件")
                .isTrue();
        Path realDefault = Path.of(defaults.getJsonlPath());
        assertThat(Files.notExists(realDefault))
                .as("真实的缺省路径 logs/agent-trajectory.jsonl 也绝不能被创建")
                .isTrue();
        Path realTurnLog = TrajectoryTurnLogWriter.pathFor(realDefault);
        assertThat(realTurnLog).hasToString(Path.of("logs/agent-trajectory.log").toString());
        assertThat(Files.notExists(realTurnLog))
                .as("人读轮次日志（共享同一开关）同样不能出现")
                .isTrue();
    }

    /**
     * §11.3 的<strong>完整性</strong>证明：人读轮次日志写的是<em>整条运行</em>——它与
     * {@code renderLines(events)} 逐行相同，包含 {@code route}/{@code model}/{@code tool}/
     * {@code guardrail}/{@code finalize} 全部事件类型。逐事件发射会漏掉没有专属日志方法的
     * 终态事件（{@code finalize}/{@code guardrail}），文件就成了渲染器的严格子集；
     * 由拿到全部事件的持久化缝一次写出之后，"文件 == 渲染结果"是构造性的。
     *
     * <p>行分隔符同样固定为 {@code "\n"}：Windows 上文件也必须与 {@code render(events)} 一致。</p>
     */
    @Test
    void turnLogMirrorsTheWholeRenderedRunIncludingFinalizeAndGuardrail(@TempDir Path temp)
            throws Exception {
        Path jsonlPath = temp.resolve("agent-trajectory.jsonl");
        Path turnLogPath = TrajectoryTurnLogWriter.pathFor(jsonlPath);
        TrajectoryReplayService replay = new TrajectoryReplayService();
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(true, true, jsonlPath.toString()),
                new AiHistoryJsonCodec(JSON), new JsonlTrajectoryWriter(jsonlPath, JSON),
                new TrajectoryTurnLogWriter(turnLogPath, replay));
        TrajectoryRecord fullRun = fullRunRecord(RUN_ID);

        recorder.mirror(fullRun);

        List<String> expected = replay.renderLines(fullRun.events());
        assertThat(expected)
                .as("fixture 必须同时含 guardrail 与 finalize，否则这条证明没有意义")
                .anySatisfy(line -> assertThat(line).contains("guardrail"))
                .anySatisfy(line -> assertThat(line).contains("#5 finalize"));
        assertThat(Files.readAllLines(turnLogPath, StandardCharsets.UTF_8))
                .as("人读轮次日志必须与 renderLines(events) 逐行相同（不是它的子集）")
                .isEqualTo(expected);
        assertThat(Files.readString(turnLogPath, StandardCharsets.UTF_8))
                .as("行分隔符固定为 \\n：Windows 上也与 render(events) 一致")
                .doesNotContain("\r")
                .isEqualTo(String.join("\n", expected) + "\n");
        assertThat(Files.readAllLines(jsonlPath, StandardCharsets.UTF_8))
                .as("轨迹 JSONL 仍然一行一个运行")
                .hasSize(1);
    }

    /**
     * 两个文件 sink 的开关是<strong>同一个 Bean 条件</strong>：默认 profile 下两者都不是 Bean，
     * {@code jsonl-enabled=true} 时两者都在——"结构性默认关闭"因此不靠读注解成立。
     */
    @Test
    void fileSinkBeansExistOnlyWhenTheJsonlSwitchIsOn() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(TrajectoryPersistenceConfiguration.class)
                .withBean(AiAgentProperties.class, AiAgentProperties::new)
                .withBean(ObjectMapper.class, () -> JSON)
                .withBean(AiHistoryJsonCodec.class, () -> new AiHistoryJsonCodec(JSON))
                .withBean(TrajectoryReplayService.class, TrajectoryReplayService::new);

        runner.run(context -> {
            assertThat(context.getBeansOfType(JsonlTrajectoryWriter.class))
                    .as("默认配置下轨迹 JSONL writer 不是 Bean")
                    .isEmpty();
            assertThat(context.getBeansOfType(TrajectoryTurnLogWriter.class))
                    .as("默认配置下人读轮次日志 writer 也不是 Bean")
                    .isEmpty();
            assertThat(context).hasSingleBean(TrajectoryRecorder.class);
        });

        runner.withPropertyValues("ai.agent.graph.trajectory.jsonl-enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(JsonlTrajectoryWriter.class);
                    assertThat(context).hasSingleBean(TrajectoryTurnLogWriter.class);
                    assertThat(context.getBean(TrajectoryTurnLogWriter.class).path())
                            .as("人读轮次日志路径由 jsonl-path 派生（同目录、扩展名换成 .log）")
                            .isEqualTo(Path.of("logs/agent-trajectory.log"));
                });
    }

    /**
     * JSONL 写入失败：只记结构化告警，<strong>不回显原文</strong>、
     * <strong>不改变已经产生的业务结果</strong>（异常不外抛、数据库载荷照常可用）。
     */
    @Test
    void jsonlWriteFailureIsWarnedWithoutLeakingTextOrChangingTheDatabaseResult(@TempDir Path temp)
            throws Exception {
        JsonlTrajectoryWriter failing = mock(JsonlTrajectoryWriter.class);
        String leaked = "无法写入 /tmp/x.jsonl：13800138000 password=SuperSecret123";
        doThrow(new IllegalStateException(leaked)).when(failing).append(any());
        TrajectoryRecorder recorder = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(true, true, temp.resolve("x.jsonl").toString()),
                new AiHistoryJsonCodec(JSON), failing, mock(TrajectoryTurnLogWriter.class));

        Logger logger = (Logger) LoggerFactory.getLogger(DatabaseTrajectoryRecorder.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            recorder.mirror(record(RUN_ID));
        }
        finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertThat(recorder.encode(record(RUN_ID)))
                .as("镜像失败不影响数据库载荷")
                .isNotEmpty();
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.WARN);
        assertThat(appender.list.get(0).getFormattedMessage())
                .contains("ai_agent_trajectory_jsonl", "outcome=failed", "errorType=IllegalStateException")
                .doesNotContain("13800138000", "SuperSecret123");
    }

    /**
     * §11.2 的 {@code runId} 裁定（Task 12 遗留项）：事件在产生点就带本次运行的 runId；
     * 旧的 22/23 参兼容构造器仍然可用，并把 runId 缺省为 0。
     *
     * <p>同一处也钉住 {@code requestId} 的绑定：结构化日志在产生点发射，因此请求上下文必须由
     * recorder 携带，而不是指望发射点的线程带着 MDC。</p>
     */
    @Test
    void eventsCarryTheRunIdAndTheCompatConstructorDefaultsToZero() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        assertThat(recorder.runId()).isZero();
        assertThat(recorder.requestId()).isEmpty();

        recorder.useRunId(RUN_ID);
        recorder.useRequestId("req-abc");
        AgentTrajectoryEvent event = recorder.recordModel(AgentTrajectoryEvent.MODEL, AGENT,
                "qwen-plus", "sys", "in", "out",
                AgentTrajectoryRecorder.UsageReport.provider(1, 1), 1L, null, OUTPUT_KEY);

        assertThat(recorder.runId()).isEqualTo(RUN_ID);
        assertThat(recorder.requestId()).isEqualTo("req-abc");
        assertThat(event.runId()).isEqualTo(RUN_ID);
        assertThat(recorder.last("model").runId()).isEqualTo(RUN_ID);

        AgentTrajectoryEvent legacy = new AgentTrajectoryEvent(3, "model", GRAPH_ID, ROLE, AGENT,
                "qwen-plus", 1, 2, "", "", 0, "", 0, "", 0, 0, 0, "", "", 0L, "", List.of());
        assertThat(legacy.runId()).isZero();
        assertThat(legacy.degraded()).isFalse();
    }

    private static List<AgentTrajectoryEvent> events() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useGraphModel("qwen-plus");
        recorder.useRunId(RUN_ID);
        recorder.beginTurn(1);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus", "sys",
                SENSITIVE_PROMPT, "{\"agent\":\"fact_expert\"}",
                AgentTrajectoryRecorder.UsageReport.provider(90, 6), 5L, null, "");
        recorder.relabelLastWithDecision("fact_expert");
        recorder.recordTool("STUDENT_PROFILE", "{\"studentId\":13800138000}", true,
                RoleAgentSensitiveDataPolicy.redactModelText("档案：弱项为交通标志"));
        recorder.useOutputKey(OUTPUT_KEY);
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "study_plan_author", "qwen-plus",
                "", "交付物", null, 0L, "");
        return recorder.events();
    }

    private static String systemPromptHashOf(TracedChatModel model, String systemPrompt) {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        model.call(new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage("in"))),
                scope(recorder));
        return recorder.last("model").systemPromptHash();
    }

    private static AgentModelCallScope scope(AgentTrajectoryRecorder recorder) {
        return new AgentModelCallScope(GRAPH_ID, ROLE, AGENT, AgentTrajectoryEvent.MODEL, recorder);
    }

    /** 持久化缝的信封：终态字面量与降级标记按终态写入的取值给出。 */
    private static TrajectoryRecord record(long runId) {
        return new TrajectoryRecord(runId, GRAPH_ID, ROLE, "STUDENT_DRIVING", "SUCCEEDED", false,
                events());
    }

    /**
     * 一次"全事件类型"的运行：route/model/tool/guardrail/finalize 各一条，用来证明人读轮次日志
     * 不会漏掉任何一类事件（尤其是没有专属 §11.5 日志方法的 guardrail 与 finalize）。
     */
    private static TrajectoryRecord fullRunRecord(long runId) {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useGraphModel("qwen-plus");
        recorder.useRunId(runId);
        recorder.beginTurn(1);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus", "sys",
                SENSITIVE_PROMPT, "{\"agent\":\"fact_expert\"}",
                AgentTrajectoryRecorder.UsageReport.provider(90, 6), 5L, null, "");
        recorder.relabelLastWithDecision("fact_expert");
        recorder.useOutputKey(OUTPUT_KEY);
        recorder.recordModel(AgentTrajectoryEvent.MODEL, "fact_expert", "qwen-plus", "sys",
                SENSITIVE_PROMPT, "档案摘要", AgentTrajectoryRecorder.UsageReport.provider(120, 8),
                12L, null, OUTPUT_KEY);
        recorder.recordTool("STUDENT_PROFILE", "{}", true, "档案");
        recorder.recordWithUsage(AgentTrajectoryEvent.GUARDRAIL, "supervisor", "qwen-plus", "",
                "", null, 0L, "maxLlmCalls");
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "study_plan_author", "qwen-plus",
                "", "交付物", null, 0L, "");
        return new TrajectoryRecord(runId, GRAPH_ID, ROLE, "STUDENT_DRIVING", "DEGRADED", true,
                recorder.events());
    }

    /** 并发跑同一段动作，检查计数最终一致。 */
    private static void runConcurrently(int threads, java.util.function.IntConsumer action, int perThread)
            throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Throwable> failures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int thread = 0; thread < threads; thread++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int index = 0; index < perThread; index++) {
                            action.accept(index);
                        }
                    }
                    catch (Throwable failure) {
                        synchronized (failures) {
                            failures.add(failure);
                        }
                    }
                    finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        }
        finally {
            pool.shutdownNow();
        }
        assertThat(failures).isEmpty();
    }

    // ------------------------------------------------------------------
    // 测试替身
    // ------------------------------------------------------------------

    /** provider 带 usage 的 stub：token 数写死，保证 {@code usageSource=provider}。 */
    private static final class ProviderUsageChatModel implements ChatModel {

        private final int promptTokens;
        private final int completionTokens;

        ProviderUsageChatModel(int promptTokens, int completionTokens) {
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(
                    List.of(new Generation(new AssistantMessage("学员学习计划：按科目推进"))),
                    ChatResponseMetadata.builder()
                            .usage(new DefaultUsage(promptTokens, completionTokens))
                            .build());
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-max").build();
        }
    }

    /** provider 不带 usage 的 stub：框架 {@code TokenCounter} 必须接手并标记 {@code estimate}。 */
    private static final class NoUsageChatModel implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(List.of(new Generation(
                    new AssistantMessage("学员学习计划：按科目推进，先补理论薄弱章节。"))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-max").build();
        }
    }
}
