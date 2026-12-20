package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryReplayService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * M4 的占位图验收：<strong>完整轨迹在真实生产装配上可达</strong>。
 *
 * <p><b>为什么占位图现在真的能调工具</b>：Task 14 之前 {@code agent-graphs-test.yml} 的两张卡都是
 * {@code tools: []}，因此占位图只有 {@code route/model/finalize} 三个事件；{@code tool} 与
 * {@code formatter} 两步<strong>在占位图上根本不可达</strong>。本任务采用选项 (a)——给
 * {@code placeholder_fact_expert} 声明一个<strong>真实、已在生产注册表注册的只读工具</strong>
 * （{@link MockExamStatsTool#NAME}），于是
 * {@code route -> model -> tool -> model -> route -> model(author) -> FINISH -> finalize -> formatter}
 * 九步在占位图上逐字可达。占位卡片的"这是占位角色，仅用于验证编排，不产出业务结论"措辞
 * <strong>逐字保留</strong>；生产注册表（{@code agent-graphs.yml}）不含任何占位图或占位卡。</p>
 *
 * <p><b>没有做任何替换（无 option (b)）</b>：{@code tool} 步由占位专家自己发起、由真实
 * {@link GraphToolCallbackFactory} 的四道门执行；{@code formatter} 步属于<em>结果装配</em>
 * 路径（{@code AgentGraphResultAssembler}）而不是图，因此本测试在占位图跑完之后用同一次运行的
 * recorder/护栏把那一步真实跑一遍。两者都落在占位图这一条链路上，不需要引用生产学生图。</p>
 *
 * <p><b>formatter 为什么排在 finalize 之后</b>：兼容格式化经由同一个唯一的
 * {@link TracedChatModel} 入口、挂着同一次运行的 recorder 与护栏，因此它的模型调用同样写一条
 * {@code model} 轨迹事件（{@code agent} = final author）。本测试因此同时断言"图跑完了"
 * 与"装配路径上的格式化确实发生过"，而不是只断言一张更短的图内序列。</p>
 */
class PlaceholderGraphAcceptanceTest {

    private static final String TEST_YAML = "agent-graphs-test.yml";
    private static final String PRODUCTION_YAML = "agent-graphs.yml";
    private static final String PLACEHOLDER_GRAPH = "placeholder_graph";
    private static final String README = "docs/agent-supervisor-graph-readme.md";

    /** 占位专家真正调用的只读事实工具（归属 STUDENT_DRIVING，与学生图身份一致）。 */
    private static final String PLACEHOLDER_TOOL = MockExamStatsTool.NAME;

    /**
     * 占位图自己的完整序列（八步）：这正是设计 §11.3 与提示词第 7 节要求的轮次轨迹。
     *
     * <p>三个 {@code route} 决策全部来自 stub provider 的真实回复（不是编排层的步骤表），
     * 每一次 {@code model} 都对应一次真实（离线 stub）模型调用，
     * {@code tool} 是一次真实注册表里的只读工具执行。
     * {@code FINISH} 不是事件类型——它是第 3 条 {@code route} 的决策文本，
     * 由 {@code TracedSupervisorEdgeAction} 写进那条 route 事件的 {@code decision}/{@code summary}。</p>
     */
    private static final List<String> EXPECTED_GRAPH_SEQUENCE = List.of(
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.TOOL,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.FINALIZE);

    private static final List<String> EXPECTED_GRAPH_AGENTS = List.of(
            "placeholder_supervisor",
            "placeholder_fact_expert",
            PLACEHOLDER_TOOL,
            "placeholder_fact_expert",
            "placeholder_supervisor",
            "placeholder_author",
            "placeholder_supervisor",
            "placeholder_author");

    /**
     * 加上装配路径上的兼容格式化之后，完整序列多出第 9 步 {@code model}——
     * 它的 {@code agent} 是 final author，因为 formatter 的调用挂在 final author 的 scope 上。
     */
    private static final List<String> EXPECTED_FULL_SEQUENCE = List.of(
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.TOOL,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.MODEL,
            AgentTrajectoryEvent.ROUTE,
            AgentTrajectoryEvent.FINALIZE,
            AgentTrajectoryEvent.MODEL);

    private static final List<String> EXPECTED_FULL_AGENTS = List.of(
            "placeholder_supervisor",
            "placeholder_fact_expert",
            PLACEHOLDER_TOOL,
            "placeholder_fact_expert",
            "placeholder_supervisor",
            "placeholder_author",
            "placeholder_supervisor",
            "placeholder_author",
            "placeholder_author");

    private static final String FACT_OUTPUT = "占位事实输出：仅用于验证编排，不产出业务结论。";

    private static final String AUTHOR_OUTPUT = "占位交付物：仅用于验证编排，不产出业务结论。";

    private static final String FORMATTER_REPLY = "{\"summary\":\"占位交付物\"}";

    /**
     * 占位事实专家的 system prompt 里的稳定标记。
     *
     * <p>脚本按它——而不是按"system prompt 里是否出现某个工具名"——判断"现在轮到这个专家"，
     * 因为 {@code ReactAgent} 的 system message 是角色卡的 {@code system_prompt}，工具名只出现在
     * 模型 options 的 tool schema 里。占位卡片的措辞本身被本测试逐字锁定，因此这个标记是稳定的。</p>
     */
    private static final String PLACEHOLDER_FACT_EXPERT_MARKER = "只回显一段固定的占位文本";

    /**
     * 占位最终作者的 system prompt 里的稳定标记。
     *
     * <p>它是 {@code placeholder_author} 卡片自己的措辞（"把前序占位节点的输出拼成…"），
     * 与事实专家的标记互不重叠，因此脚本的两条分支是互斥的。</p>
     */
    private static final String PLACEHOLDER_AUTHOR_MARKER = "把前序占位节点的输出拼成";

    private ScriptedPlaceholderModel model;

    /**
     * {@link #realToolRegistries()} 的进程内缓存：真实工具 Bean 是只读的，重复组件扫描只是浪费。
     * 由 {@code synchronized} 方法保护，测试类本身没有并行执行。
     */
    private static ApplicationContextTools CACHED_TOOLS;

    @BeforeEach
    void scriptThePlaceholderRun() {
        model = new ScriptedPlaceholderModel();
    }

    // ------------------------------------------------------------------
    // 1. 完整轨迹（选项 (a) 的核心断言）
    // ------------------------------------------------------------------

    /** 九步序列逐字可达：占位图自己就走完了 {@code tool} 与 {@code model} 双轮 ReAct。 */
    @Test
    void placeholderGraphReachesTheWholeToolBearingSequence() {
        AgentGraphResult result = placeholderRun().result();

        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("route -> model -> tool -> model -> route -> model(author) -> FINISH(route) -> finalize")
                .containsExactlyElementsOf(EXPECTED_GRAPH_SEQUENCE);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::agent)
                .containsExactlyElementsOf(EXPECTED_GRAPH_AGENTS);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::seq)
                .as("seq 连续无缺口")
                .containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::llmCallIndex)
                .as("route/model 共用同一个调用序号空间；tool 不占序号（它不调用模型），"
                        + "因此 tool 事件与选出它的那次专家调用同号")
                .containsExactly(0, 1, 2, 2, 3, 4, 5, 6);
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::turn)
                .containsExactly(1, 1, 1, 1, 2, 2, 3, 3);
        assertThat(result.trajectory().get(6).decision())
                .as("FINISH 是第 3 条 route 的决策文本，不是一个事件类型")
                .isEqualTo("FINISH");
        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.delivery()).contains("占位交付物");
        assertThat(result.orchestration().llmCallCount())
                .as("3 次路由 + 2 次专家 ReAct 轮次 + 1 次 final author")
                .isEqualTo(6);
        assertThat(result.orchestration().turns()).isEqualTo(3);
        // §11.3 的人读轨迹：断言"一行一个事件、行里带 seq"，并把渲染文本放进**断言消息**——
        // 失败时它随断言一起打印（证据文件就是这样生成的），通过时不污染构建日志。
        List<String> renderedLines = new TrajectoryReplayService().renderLines(result.trajectory());
        assertThat(renderedLines)
                .as("人读轨迹必须一行一个事件且带 #seq：%n%s",
                        String.join(System.lineSeparator(), renderedLines))
                .hasSize(result.trajectory().size());
        assertThat(renderedLines.get(2))
                .as("第 3 行是那次真实工具执行：%n%s",
                        String.join(System.lineSeparator(), renderedLines))
                .contains("#3", AgentTrajectoryEvent.TOOL, PLACEHOLDER_TOOL);
    }

    /** 工具步骤的细节：结构化 toolCalls、脱敏参数 hash、以及工具名就是真实注册的只读工具。 */
    @Test
    void theToolStepIsARealRegisteredReadOnlyToolCall() {
        AgentGraphResult result = placeholderRun().result();

        AgentTrajectoryEvent toolEvent = result.trajectory().stream()
                .filter(event -> AgentTrajectoryEvent.TOOL.equals(event.event()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("占位图没有产生 tool 事件"));
        assertThat(toolEvent.toolCalls()).hasSize(1);
        assertThat(toolEvent.toolCalls().get(0).name()).isEqualTo(PLACEHOLDER_TOOL);
        assertThat(toolEvent.toolCalls().get(0).ok())
                .as("工具真的执行成功，而不是在某一扇门被拒绝")
                .isTrue();
        assertThat(toolEvent.toolCalls().get(0).argsHash()).hasSize(64);
        assertThat(toolEvent.usageSource())
                .as("工具事件不调用模型：usageSource 为空串")
                .isEmpty();
        assertThat(toolEvent.model())
                .as("tool 事件带着本次运行的 pinned 模型名")
                .isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        assertThat(toolEvent.summary())
                .as("工具结果按服务端口径脱敏后落进摘要，且是真实工具的输出（不是占位文本）")
                .doesNotContain("占位");
    }

    /**
     * FINISH 之后再跑的是装配路径上的兼容格式化：它在图结束之后产生，
     * 因此完整轨迹的最后一条 {@code model} 事件就是 formatter 的证据。
     */
    @Test
    void theCompatibilityFormatterRunsOnTheAssemblyPathAfterFinalize() {
        AgentGraphRegistry.TracedRun traced = placeholderRun();
        assertThat(model.calls())
                .as("图自己跑完时是 6 次真实模型调用：3 次路由 + 2 次专家 ReAct 轮次 + 1 次 final author")
                .hasSize(6);

        AgentGraphResultAssembler.Assembly assembly = assemble(traced);

        assertThat(assembly.run().trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("formatter 的模型调用排在 finalize 之后，是序列的最后一步")
                .containsExactlyElementsOf(EXPECTED_FULL_SEQUENCE);
        assertThat(assembly.run().trajectory()).extracting(AgentTrajectoryEvent::agent)
                .containsExactlyElementsOf(EXPECTED_FULL_AGENTS);
        assertThat(assembly.run().trajectory()).extracting(AgentTrajectoryEvent::llmCallIndex)
                .as("formatter 也占一个调用序号：图用 0..5，formatter 是 6")
                .containsExactly(0, 1, 2, 2, 3, 4, 5, 6, 6);
        assertThat(assembly.run().trajectory().get(7).event())
                .as("第 8 步是 finalize")
                .isEqualTo(AgentTrajectoryEvent.FINALIZE);
        assertThat(assembly.run().trajectory().get(8).event())
                .as("第 9 步是 formatter 自己的模型调用")
                .isEqualTo(AgentTrajectoryEvent.MODEL);
        assertThat(assembly.narrative().failed())
                .as("formatter 返回了合法 JSON，因此走成功出口而不是 FORMATTER_FAILURE 降级")
                .isFalse();
        assertThat(assembly.run().orchestration().degraded()).isFalse();
        assertThat(assembly.run().status())
                .as("图跑完 + 事实门禁通过 => completed")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(model.calls())
                .as("formatter 真的多发起了一次模型调用：图内 6 次 -> 装配后 7 次")
                .hasSize(7);
        assertThat(assembly.run().orchestration().llmCallCount())
                .as("这是**图结束时冻结**的编排计数（不含装配路径的 formatter）："
                        + "3 次路由 + 2 次专家 ReAct 轮次 + 1 次 final author = 6。"
                        + "formatter 会增加护栏的调用计数，但 orchestration 由 AgentGraphRegistry 在 "
                        + "finalize 之后装配，AgentGraphResultAssembler 只把 run.orchestration() 原样透传")
                .isEqualTo(6);
    }

    // ------------------------------------------------------------------
    // 2. 生产隔离
    // ------------------------------------------------------------------

    @Test
    void productionRegistryNeverContainsThePlaceholderGraphOrItsCards() {
        AgentGraphRegistry production = productionRegistry();
        AgentGraphRegistry placeholder = registry();

        assertThat(production.ids()).containsExactlyInAnyOrder(
                "student_driving_graph", "coach_teaching_graph",
                "school_operation_graph", "admin_governance_graph");
        assertThat(production.ids()).doesNotContain(PLACEHOLDER_GRAPH);

        assertThat(placeholder.ids()).containsExactly(PLACEHOLDER_GRAPH);
        assertThat(production.definition("student_driving_graph").experts())
                .extracting(AgentGraphDefinition.Expert::name)
                .doesNotContain("placeholder_fact_expert", "placeholder_author");
    }

    /**
     * 占位图上真正被执行的那个工具名，也在生产注册表里注册，且归属 {@code STUDENT_DRIVING}——
     * 因此"占位图能调工具"靠的是真实注册表里已存在的只读工具，不是测试专用的假工具。
     */
    @Test
    void theToolThePlaceholderCallsIsARealReadOnlyToolOfTheStudentGraph() {
        ApplicationContextTools tools = realToolRegistries();

        assertThat(tools.driving().names()).contains(PLACEHOLDER_TOOL);
        assertThat(GraphToolCallbackFactory.requiredScope(PLACEHOLDER_TOOL))
                .isEqualTo(GraphToolScope.STUDENT_DRIVING);
        assertThat(tools.productionDefinitions().stream()
                .filter(definition -> "student_driving_graph".equals(definition.graphId()))
                .flatMap(definition -> definition.experts().stream())
                .flatMap(expert -> expert.tools().stream()))
                .as("同一个只读工具在生产学生图里也由真实角色卡声明")
                .contains(PLACEHOLDER_TOOL);
    }

    // ------------------------------------------------------------------
    // 3. 五节 README 验收
    // ------------------------------------------------------------------

    @Test
    void theReadmeCoversExactlyTheFiveMandatedSectionsInOrder() {
        assertThat(readmeHeadings()).containsExactly(
                "如何新增一个角色/专家",
                "如何开关轨迹落盘",
                "三条护栏在哪配",
                "placeholder 与其他栈实现对应关系表",
                "上下文策略说明");
    }

    @Test
    void theReadmeDemonstratesTheConfigOnlyExpertAndKeepsTheCrossStackTableHonest() {
        String readme = readme();

        assertThat(readme)
                .as("§1 必须附真实命令")
                .contains("git diff --stat -- springboot/src/main/resources/agent-graphs.yml");
        assertThat(readme)
                .as("§1 的工具归属规则必须带上唯一豁免项，否则加知识卡的读者会误判")
                .contains("PUBLIC_EVIDENCE_TOOLS", "KNOWLEDGE_SEARCH");
        assertThat(readme)
                .as("§2 必须说清人读轮次日志是整条运行追加一次，而不是逐事件实时写")
                .contains("TrajectoryTurnLogWriter", "appendRun");

        // 跨栈映射表：断言**每一行**（row label -> row text），而不是只断言组件名出现在文档某处。
        // 只做 contains(name) 的话，组件被写错行、或只出现在正文里都能通过——那样这张表就失去了意义。
        // 合并策略一行用**代码里真实的常量名**（KeyStrategy.APPEND/REPLACE）而不是设计文档里的
        // 示意名（AppendStrategy/ReplaceStrategy）：README 的这一列必须对得上真实实现。
        Map<String, String> rows = crossStackRows();
        assertThat(rows.keySet()).containsExactly(
                "State 容器",
                "Append / Replace 键合并",
                "节点注册表",
                "条件路由",
                "透明入口",
                "专家 ReAct",
                "路由 LLM 调用",
                "交付物读取");
        assertThat(rows.get("State 容器")).contains("OverAllState", "KeyStrategyFactory");
        assertThat(rows.get("Append / Replace 键合并")).contains("KeyStrategy.APPEND", "KeyStrategy.REPLACE");
        assertThat(rows.get("节点注册表")).contains("StateGraph.addNode", "AgentGraphRegistry");
        assertThat(rows.get("条件路由")).contains("addConditionalEdges", "TracedSupervisorEdgeAction");
        assertThat(rows.get("透明入口")).contains("TransparentNode");
        assertThat(rows.get("专家 ReAct")).contains("ReactAgent", "AgentLlmNode", "AgentToolNode");
        assertThat(rows.get("路由 LLM 调用")).contains("TracedSupervisorEdgeAction", "route");
        assertThat(rows.get("交付物读取")).contains("final_author_key");
        // 每一行都必须给出"自研最小运行时"与"LangGraph"两列的对应物（表是四列的，不是两列）。
        assertThat(rows.values()).allSatisfy(row -> assertThat(row.split("\\|", -1)).hasSizeGreaterThanOrEqualTo(5));

        // §3 的三个默认值与两档 deadline。
        assertThat(readme).contains("maxRounds", "maxLlmCalls", "maxTotalTokens",
                "60000", "sync-max-execution-millis", "async-max-execution-millis");
        // §3 的护栏强制点必须逐条写清（三条护栏不在同一处检查）。
        assertThat(readme).contains("checkBeforeRouteStep", "checkBeforeModelStep",
                "checkAfterModelStep", "checkBeforeToolStep", "guardedTools");
        // §2 的落盘口径与 §5 的上下文策略。
        assertThat(readme).contains("ai.agent.graph.trajectory", "message-window", "known_outputs");
    }

    /**
     * 交叉栈映射表的行：row label（首列）-> 整行文本。
     *
     * <p><b>必须限定在"对应关系表"那一节内</b>：README §3 也有一张护栏表，全文扫表会把它的行
     * 也收进来。解析从该 H2 标题开始、到下一个 H2 标题为止。
     *
     * <p>只取 `| ` 开头的表行并跳过 Markdown 表头与分隔行，因此"组件名出现在正文里"不算通过——
     * 断定的是"该组件出现在它该在的那一行"。</p>
     */
    private static Map<String, String> crossStackRows() {
        Map<String, String> rows = new LinkedHashMap<>();
        boolean inSection = false;
        for (String line : readme().split("\r?\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("## ")) {
                inSection = trimmed.equals("## placeholder 与其他栈实现对应关系表");
                continue;
            }
            if (!inSection || !trimmed.startsWith("|")
                    || trimmed.startsWith("| ---") || trimmed.startsWith("| 契约要素")) {
                continue;
            }
            String[] cells = trimmed.split("\\|", -1);
            if (cells.length < 6) {
                continue;
            }
            String label = cells[1].trim();
            if (!label.isEmpty()) {
                rows.put(label, trimmed);
            }
        }
        return rows;
    }

    // ------------------------------------------------------------------
    // production wiring under test
    // ------------------------------------------------------------------

    /**
     * 跑一次占位图（生产形状：走 {@link AgentGraphRegistry#runTraced}，带上<strong>服务端</strong>
     * 知识通道的 subject）。
     *
     * <p>subject 必须由"服务端"给出，这不是测试的便利而是生产合同：{@code AgentGraphExecutionService}
     * 永远用服务端规范化后的学生请求填充 {@code KnowledgeInputs}（P43/P46），
     * {@code MOCK_EXAM_STATS} 这类事实工具因此总是拿到合法科目。这里照同一形状给值，
     * 于是占位图上的工具往返与生产路径完全同构。</p>
     */
    private AgentGraphRegistry.TracedRun placeholderRun() {
        return registry().runTraced(
                AgentGraphRequest.forStudent("STUDY_PLAN", "verify graph", null, 1, 3)
                        .withGraphId(PLACEHOLDER_GRAPH),
                studentUser(42L), Duration.ofSeconds(30),
                new GraphToolCallbackFactory.KnowledgeInputs(1, ""), 0L, "");
    }

    /**
     * 占位图注册表：严格 loader + 真实 validator（真实两张工具注册表 + 真实开关映射），
     * 因此 {@code agent-graphs-test.yml} 里声明的工具名必须在真实注册表里存在、且归属正确。
     *
     * <p>工具边界用真实 {@link GraphToolCallbackFactory} + 真实
     * {@link StudentAgentScopeResolver}：模型提出的工具调用走的是 Task 6 的四道门。</p>
     */
    private AgentGraphRegistry registry() {
        ApplicationContextTools tools = realToolRegistries();
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource(TEST_YAML)),
                new AgentGraphConfigurationValidator(tools.driving().names(), tools.role().names(),
                        AgentGraphConfigurationValidator.featureFlags(tools.properties())),
                new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new StudentAgentScopeResolver(),
                null,
                tools.factory());
    }

    /** 生产图注册表：只读 classpath:agent-graphs.yml（`AgentGraphTopologyTest` 有同一份断言）。 */
    private AgentGraphRegistry productionRegistry() {
        ApplicationContextTools tools = realToolRegistries();
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource(PRODUCTION_YAML)),
                new AgentGraphConfigurationValidator(tools.driving().names(), tools.role().names(),
                        AgentGraphConfigurationValidator.featureFlags(tools.properties())),
                new TracedChatModel(mock(ChatModel.class), AgentGraphModelConfiguration.AGENT_GRAPH_MODEL),
                new StudentAgentScopeResolver(),
                null,
                null);
    }

    /**
     * 真实工具 Bean（组件扫描）+ 真实注册表 + 真实四门工厂。
     *
     * <p>外部协作者（mapper / RAG / 题库服务）是 mock：{@link BizMockExamMapper} 明确返回空列表，
     * 因此工具走的是它自己的"无记录"分支，而不是被 Mockito 的 {@code null} 打成 NPE。</p>
     *
     * <p><b>静态缓存</b>：这些 Bean 是只读的（工具不持有运行状态，工厂只按名字查表），
     * 而 {@link ApplicationContextRunner} 每次启动一个上下文都要重新组件扫描。7 个测试里
     * 每个都会调它 1~2 次，不缓存就要起 ~10 个上下文（约 4.5s 纯启动开销）。</p>
     */
    private static synchronized ApplicationContextTools realToolRegistries() {
        if (CACHED_TOOLS == null) {
            AtomicReference<ApplicationContextTools> holder = new AtomicReference<>();
            new ApplicationContextRunner()
                    .withUserConfiguration(AiAgentProperties.class, RealToolBeansConfiguration.class)
                    .run(context -> {
                        DrivingAgentToolRegistry driving = context.getBean(DrivingAgentToolRegistry.class);
                        RoleAgentToolRegistry role = context.getBean(RoleAgentToolRegistry.class);
                        holder.set(new ApplicationContextTools(
                                context.getBean(AiAgentProperties.class),
                                driving,
                                role,
                                new GraphToolCallbackFactory(driving, role,
                                        Jackson2ObjectMapperBuilder.json().build()),
                                new AgentGraphConfigurationLoader(
                                        new ClassPathResource(PRODUCTION_YAML)).load()));
                    });
            CACHED_TOOLS = holder.get();
        }
        return CACHED_TOOLS;
    }

    /** 把一次运行交给结果装配器（生产路径的形状）：formatter 挂在同一次运行的 recorder/护栏上。 */
    private AgentGraphResultAssembler.Assembly assemble(AgentGraphRegistry.TracedRun traced) {
        AgentModelCallScope scope = new AgentModelCallScope(
                traced.result().graphId(), traced.result().orchestration().roleCode(),
                traced.result().orchestration().finalAuthor(), AgentTrajectoryEvent.MODEL,
                traced.recorder(), traced.guardrail());
        TracedChatModel tracedModel = new TracedChatModel(model,
                AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(
                new RoleAgentNarrativeVerifier(),
                AgentCompatibilityFormatter.forChatModel(tracedModel, scope),
                new RoleAgentNarrativeTemplates());
        return assembler.assemble(new AgentGraphResultAssembler.AssemblyRequest(
                traced.result(), traced.recorder(), "STUDY_PLAN",
                emptyFacts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(), "占位轨迹摘要",
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(tracedModel, scope, null)));
    }

    private static RoleAgentFactBundle emptyFacts() {
        return new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                LocalDateTime.of(2026, 9, 16, 9, 0));
    }

    private static List<String> readmeHeadings() {
        List<String> headings = new ArrayList<>();
        for (String line : readme().split("\r?\n")) {
            if (line.startsWith("## ")) {
                headings.add(line.substring(3).trim());
            }
        }
        return headings;
    }

    /**
     * README 位于仓库的 {@code docs/}（不是 {@code springboot} 的测试资源）。
     *
     * <p>两种工作目录都尝试：Maven 的 basedir 是 {@code springboot}，而 IDE 有时以仓库根为
     * 工作目录。找不到就显式失败，绝不静默跳过——M4 的文档验收必须真的发生在构建里。</p>
     */
    private static String readme() {
        Path direct = Path.of("..", README);
        Path fromRoot = Path.of(README);
        Path resolved = Files.isRegularFile(direct) ? direct
                : (Files.isRegularFile(fromRoot) ? fromRoot : null);
        if (resolved == null) {
            throw new AssertionError("M4 要求的 README 尚不存在: " + README);
        }
        try {
            return Files.readString(resolved, StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            throw new AssertionError("无法读取 " + resolved, ex);
        }
    }

    private static SecurityUser studentUser(Long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    /** 真实注册表 + 真实工厂的一次性快照。 */
    private record ApplicationContextTools(AiAgentProperties properties,
                                           DrivingAgentToolRegistry driving,
                                           RoleAgentToolRegistry role,
                                           GraphToolCallbackFactory factory,
                                           List<AgentGraphDefinition> productionDefinitions) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(basePackages = {"com.jiakao.ydt.agent.tool", "com.jiakao.ydt.agent.role.tool"})
    static class RealToolBeansConfiguration {

        @Bean
        RoleAgentFactMapper roleAgentFactMapper() {
            return mock(RoleAgentFactMapper.class);
        }

        @Bean
        RoleAgentFactReader roleAgentFactReader(RoleAgentFactMapper mapper) {
            return new RoleAgentFactReader(mapper);
        }

        @Bean
        RagSearchService ragSearchService() {
            return mock(RagSearchService.class);
        }

        @Bean
        QuestionQueryService questionQueryService() {
            return mock(QuestionQueryService.class);
        }

        /** 明确返回空列表：{@link MockExamStatsTool} 走"无记录"分支而不是被 null 打成 NPE。 */
        @Bean
        BizMockExamMapper bizMockExamMapper() {
            BizMockExamMapper mapper = mock(BizMockExamMapper.class);
            when(mapper.selectList(any())).thenReturn(List.of());
            return mapper;
        }

        @Bean
        BizWrongBookMapper bizWrongBookMapper() {
            return mock(BizWrongBookMapper.class);
        }

        @Bean
        AiRoleContextService aiRoleContextService() {
            return mock(AiRoleContextService.class);
        }

        @Bean
        BizQuestionActionMapper bizQuestionActionMapper() {
            return mock(BizQuestionActionMapper.class);
        }

        @Bean
        SysStudentMapper sysStudentMapper() {
            return mock(SysStudentMapper.class);
        }

        @Bean
        BizExamRegistrationMapper bizExamRegistrationMapper() {
            return mock(BizExamRegistrationMapper.class);
        }

        @Bean
        BizExamVenueMapper bizExamVenueMapper() {
            return mock(BizExamVenueMapper.class);
        }

        @Bean
        BizAppointmentMapper bizAppointmentMapper() {
            return mock(BizAppointmentMapper.class);
        }

        @Bean
        BizTrainingMapper bizTrainingMapper() {
            return mock(BizTrainingMapper.class);
        }
    }

    /**
     * 离线、确定性的占位 stub provider：按 system prompt 分派路由/专家，
     * 在占位专家第一次被调用时提出一次真实的工具调用。
     *
     * <p>它与生产 provider 的调用契约完全一致（{@code call}/{@code stream} 都可用），
     * 因此图链路解析到的就是本脚本，永远不产生 DashScope 流量。</p>
     */
    static final class ScriptedPlaceholderModel implements ChatModel {

        private static final int MAX_SCRIPTED_CALLS = 12;

        private static final String FORMATTER_MARKER = "兼容格式化器";

        private final List<Prompt> calls = new ArrayList<>();
        private int routeDecisions;
        private boolean toolRequested;

        @Override
        public ChatResponse call(Prompt prompt) {
            return next(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(next(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder()
                    .model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL)
                    .build();
        }

        List<Prompt> calls() {
            return List.copyOf(calls);
        }

        private ChatResponse next(Prompt prompt) {
            calls.add(prompt);
            if (calls.size() > MAX_SCRIPTED_CALLS) {
                throw new IllegalStateException("占位图没有收敛：stub provider 已服务 "
                        + calls.size() + " 次调用");
            }
            String system = systemText(prompt);
            if (allText(prompt).contains(FORMATTER_MARKER)) {
                return response(FORMATTER_REPLY);
            }
            if (system.contains("Allowed targets:")) {
                boolean locked = allText(prompt).contains("final author is locked");
                String target = locked ? "FINISH" : switch (routeDecisions++) {
                    case 0 -> "placeholder_fact_expert";
                    case 1 -> "placeholder_author";
                    default -> "FINISH";
                };
                return response("{\"agent\":\"" + target + "\"}");
            }
            if (!toolRequested && system.contains(PLACEHOLDER_FACT_EXPERT_MARKER)) {
                toolRequested = true;
                return new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .content("读取占位事实")
                        .toolCalls(List.of(new AssistantMessage.ToolCall(
                                "call-1", "function", PLACEHOLDER_TOOL, "{}")))
                        .build())));
            }
            if (system.contains(PLACEHOLDER_AUTHOR_MARKER)) {
                return response(AUTHOR_OUTPUT);
            }
            return response(FACT_OUTPUT);
        }

        static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .findFirst()
                    .orElse("");
        }

        private static String allText(Prompt prompt) {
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
