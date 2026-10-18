package com.jiakao.ydt.agent.graph;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * §11.5 结构化日志边界（设计 §11.5）。
 *
 * <p><b>被证明的行为</b>（Important-1 修复之后：发射点在<em>产生点</em>，不在终态）：</p>
 * <ol>
 *   <li>真实的模型产生点（{@link TracedChatModel}）在一次调用返回时<strong>立刻</strong>发出一行
 *       {@code ai_agent_llm requestId=… runId=… graphId=… agent=… model=… llmCallIndex=…
 *       inTokens=… outTokens=… durationMs=…}，且恰好一行；</li>
 *   <li>真实的工具产生点（{@link GraphToolCallbackFactory} 的门 7）发出一行
 *       {@code ai_agent_tool}；</li>
 *   <li>没有专属日志方法的事件（{@code finalize}）<strong>不</strong>产生 §11.5 行：它的可读形式由
 *       §11.3 的人读轮次日志承担，而那一份由持久化缝写<em>整条运行</em>
 *       （见 {@code TrajectoryRecorderTest} 与 {@code AiAgentRunServiceTest}）；</li>
 *   <li>字段只来自 recorder 的脱敏元数据：没有 prompt 原文、工具参数原文、模型输出原文，
 *       也没有手机号 / JWT / SQL / 密码；</li>
 *   <li>{@code requestId} 用 recorder 上绑定的值（入口线程捕获），没绑定时回落到 MDC 的
 *       {@code -} —— 不依赖发射点线程带着 MDC。</li>
 * </ol>
 */
class TrajectoryStructuredLoggerTest {

    private static final long RUN_ID = 91L;
    private static final String REQUEST_ID = "req-abc-123";
    private static final String GRAPH_ID = "student_driving_graph";
    private static final String ROLE = "STUDENT";
    private static final String MODEL = "qwen-plus";

    /** 敏感原文：只经过 recorder（先脱敏再 hash），绝不进日志。 */
    private static final String SENSITIVE_INPUT =
            "学员 13800138000，Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc，"
                    + "jdbc:mysql://10.0.0.9:3306/driving?password=SuperSecret123";

    private static final String SENSITIVE_TOOL_ARGS =
            "{\"studentId\":13800138000,\"password=SuperSecret123\":true}";

    private final Logger logger = (Logger) LoggerFactory.getLogger(TrajectoryStructuredLogger.class);    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attachAppender() {
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    // ------------------------------------------------------------------
    // 产生点发射
    // ------------------------------------------------------------------

    @Test
    void theRealModelProducerEmitsTheDocumentedLineOnceImmediately() {
        AgentTrajectoryRecorder recorder = recorder();
        TracedChatModel model = tracedModel(new TrajectoryStructuredLogger());

        model.call(routingPrompt(), scope(recorder, AgentTrajectoryEvent.ROUTE, "supervisor"));

        assertThat(messages()).singleElement().asString()
                .startsWith("ai_agent_llm requestId=")
                .contains(" requestId=" + REQUEST_ID + " ", "runId=" + RUN_ID, "graphId=" + GRAPH_ID,
                        "agent=supervisor", "model=" + MODEL, "llmCallIndex=0", "inTokens=90",
                        "outTokens=6", "durationMs=");
    }

    @Test
    void theModelProducerEmitsNothingForAnEventThatIsNotARouteOrModelCall() {
        AgentTrajectoryRecorder recorder = recorder();
        TracedChatModel model = tracedModel(new TrajectoryStructuredLogger());

        model.recordFinalize(scope(recorder, AgentTrajectoryEvent.FINALIZE, "study_plan_author"),
                "# 交付物");

        assertThat(messages())
                .as("finalize 不是模型调用也不是工具调用：它只进轨迹与 §11.3 人读轮次日志，"
                        + "不进 §11.5 结构化日志")
                .isEmpty();
    }

    @Test
    void theRealToolProducerKeepsTheExistingAiAgentToolPrefix() {
        AgentTrajectoryRecorder recorder = recorder();
        GraphToolCallbackFactory factory = toolFactory(new TrajectoryStructuredLogger());

        factory.call("{}", toolContext(recorder), StudentProfileTool.NAME);

        assertThat(messages()).singleElement().asString()
                .startsWith("ai_agent_tool requestId=")
                .contains("runId=" + RUN_ID, "tool=STUDENT_PROFILE", "outcome=SUCCEEDED");
    }

    @Test
    void requestIdComesFromTheRecorderAndFallsBackToDashWhenNothingWasCaptured() {
        AgentTrajectoryRecorder bound = recorder();
        AgentTrajectoryRecorder unbound = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        unbound.useRunId(RUN_ID);
        TrajectoryStructuredLogger structured = new TrajectoryStructuredLogger();
        TracedChatModel model = tracedModel(structured);

        model.call(routingPrompt(), scope(bound, AgentTrajectoryEvent.ROUTE, "supervisor"));
        model.call(routingPrompt(), scope(unbound, AgentTrajectoryEvent.ROUTE, "supervisor"));

        assertThat(messages()).hasSize(2);
        assertThat(messages().get(0)).contains(" requestId=" + REQUEST_ID + " ");
        assertThat(messages().get(1)).contains(" requestId=- ");
    }

    // ------------------------------------------------------------------
    // 脱敏
    // ------------------------------------------------------------------

    @Test
    void logLinesNeverCarryPromptToolArgumentsOrModelOutputText() {
        AgentTrajectoryRecorder recorder = recorder();
        TrajectoryStructuredLogger structured = new TrajectoryStructuredLogger();
        GraphToolCallbackFactory factory = toolFactory(structured);

        tracedModel(structured).call(routingPrompt(),
                scope(recorder, AgentTrajectoryEvent.ROUTE, "supervisor"));
        factory.call("{}", toolContext(recorder), StudentProfileTool.NAME);

        assertThat(messages()).hasSize(2);
        assertThat(messages()).allSatisfy(line -> assertThat(line)
                .doesNotContain("13800138000", "SuperSecret123", "jdbc:", "eyJhbGciOiJIUzI1NiJ9",
                        "请分析", SENSITIVE_INPUT, SENSITIVE_TOOL_ARGS));

        // 被门 4 拒绝的调用连事件都不产生，因此也不可能有日志行——敏感参数在这里连
        // recorder 都到不了，更到不了日志。
        assertThatThrownBy(() -> factory.call(SENSITIVE_TOOL_ARGS, toolContext(recorder),
                StudentProfileTool.NAME)).isInstanceOf(SecurityException.class);
        assertThat(messages()).hasSize(2);
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static AgentTrajectoryRecorder recorder() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useGraphModel(MODEL);
        recorder.useRunId(RUN_ID);
        recorder.useRequestId(REQUEST_ID);
        recorder.beginTurn(1);
        return recorder;
    }

    /** 生产装配的模型入口：与 {@code AgentGraphModelConfiguration} 同一条构造路径。 */
    private static TracedChatModel tracedModel(TrajectoryStructuredLogger structured) {
        return new TracedChatModel(new ProviderUsageChatModel(),
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL, structured);
    }

    /** 生产装配的工具入口：注册表 + 身份 Scope + 角色卡白名单，全部走真实构造路径。 */
    private static GraphToolCallbackFactory toolFactory(TrajectoryStructuredLogger structured) {
        DrivingAgentTool profileTool = mock(DrivingAgentTool.class);
        when(profileTool.name()).thenReturn(StudentProfileTool.NAME);
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "ok", "本人"));
        return new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(profileTool)),
                new RoleAgentToolRegistry(List.of()),
                new ObjectMapper(), structured);
    }

    private static GraphToolCallbackFactory.GraphToolContext toolContext(
            AgentTrajectoryRecorder recorder) {
        return GraphToolCallbackFactory.GraphToolContext.of(
                GRAPH_ID, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                new StudentAgentScopeResolver().resolve(studentUser()),
                Set.of(StudentProfileTool.NAME), recorder);
    }

    private static Prompt routingPrompt() {
        return new Prompt(List.of(
                new SystemMessage("你是调度者，只依据闭集选择下一个目标。"),
                new UserMessage(SENSITIVE_INPUT)));
    }

    private static AgentModelCallScope scope(AgentTrajectoryRecorder recorder, String event,
                                             String agent) {
        return new AgentModelCallScope(GRAPH_ID, ROLE, agent, event, recorder);
    }

    private static SecurityUser studentUser() {
        return new SecurityUser(42L, "student", "", StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                true);
    }

    /** provider 带 usage 的消息模型：token 数写死，模型名由 pinned 入口覆盖为 qwen-plus。 */
    private static final class ProviderUsageChatModel implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(
                    List.of(new Generation(new AssistantMessage("{\"agent\":\"fact_expert\"}"))),
                    ChatResponseMetadata.builder().usage(new DefaultUsage(90, 6)).build());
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
