package com.jiakao.ydt.agent.graph.trajectory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.security.SecurityUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 独立批量场景 runner（设计 §11.4，计划 Task 13 Step 4）。
 *
 * <p><b>只在 {@value #PROFILE} profile 下存在</b>：它不在生产启动路径上，默认 profile 的容器里
 * 根本没有这个 Bean（{@code TrajectoryBatchExportTest} 用真实组件扫描证明这一点）。</p>
 *
 * <p><b>与生产同一条执行路径</b>：每个场景都调用
 * {@link AgentGraphExecutionService#executeSync}——也就是两个线上入口用的那一个方法，
 * 因此批量结果不可能与生产行为漂移：图、工具白名单、护栏、事实门禁、finalize、轨迹都由同一份
 * 实现产生。本类只做三件事：读场景 JSONL、把场景翻译成服务端请求、把
 * {@link TrajectoryExportRun} 交给 {@link TrajectoryBatchExportService} 写出去。</p>
 *
 * <p><b>输入 JSONL 一行一个场景</b>：</p>
 * <pre>
 * {"scenario":"student-no-exam-history","role":"STUDENT","userId":501,
 *  "subject":1,"periodDays":30,"topK":3,"input":"…"}
 * {"scenario":"coach-teaching-plan","role":"COACH","userId":7,
 *  "graphId":"coach_teaching_graph","agentType":"COACH_TEACHING",
 *  "analysisType":"TEACHING_PLAN","periodDays":30,"input":"…"}
 * </pre>
 * <p><b>⚠ 身份与真实写入（必须先读）</b>：本模式<strong>没有登录上下文</strong>，
 * {@code role}/{@code userId} 完全来自上面这个本地文件；而每个场景都会调用生产入口
 * {@link AgentGraphExecutionService#executeSync}，它会走 {@code AiAgentRunService.start}，
 * 因此输入文件里的身份<strong>会被真的写进 {@code biz_ai_agent_run} 的
 * {@code user_id}/{@code role_code}</strong>（连同结果与轨迹）。把 {@code trajectory-batch}
 * 指向生产数据源就等于以操作者选定的身份写真实运行记录，所以：</p>
 * <ol>
 *   <li>{@link #run(ApplicationArguments)}（profile 的真实入口）要求显式确认
 *       {@value #CONFIRM_PERSIST_PROPERTY}=true，否则直接失败，
 *       "误开 profile 就跑生产"不可能静默发生；</li>
 *   <li>确认之后仍然在启动时打一条 WARN，写明身份来自本地文件、运行记录会被真实写入。</li>
 * </ol>
 * <p>图 ID 仍然只能落在服务端目录内（执行服务会复核）。程序化入口
 * {@link #runFile(Path, Path)} 不重复这道确认（它是测试与诊断的装配缝），调用它的代码自己
 * 承担上面这条语义。</p>
 *
 * <p><b>路径</b>：输入 {@code ai.agent.graph.trajectory.batch-input-path}，
 * 输出 {@code ai.agent.graph.trajectory.batch-output-path}（<strong>不与</strong>轨迹 JSONL 的
 * {@code jsonl-path} 共用文件：那种文件里每行是一个运行的轨迹，这里每行是一个场景的导出，
 * 两种行形状混在一个文件里就没法逐行解析）。</p>
 */
@Component
@Profile(TrajectoryBatchRunner.PROFILE)
public class TrajectoryBatchRunner implements ApplicationRunner {

    /** 批量模式的 profile 名；默认 profile 不创建本 Bean。 */
    public static final String PROFILE = "trajectory-batch";

    /** 显式确认开关：批量模式会以输入文件里的身份写入真实运行记录。 */
    public static final String CONFIRM_PERSIST_PROPERTY =
            "ai.agent.graph.trajectory.batch-confirm-persist";

    private static final Logger log = LoggerFactory.getLogger(TrajectoryBatchRunner.class);

    /** 场景行缺省身份；批量模式是本地诊断工具，操作者可以在行内覆盖。 */
    private static final long DEFAULT_USER_ID = 1L;

    private static final String DEFAULT_ROLE = "STUDENT";

    private final AgentGraphExecutionService executionService;
    private final TrajectoryBatchExportService exportService;
    private final ObjectMapper json;
    private final Path inputPath;
    private final Path outputPath;
    private final boolean persistConfirmed;

    public TrajectoryBatchRunner(
            AgentGraphExecutionService executionService,
            TrajectoryBatchExportService exportService,
            ObjectMapper json,
            @Value("${ai.agent.graph.trajectory.batch-input-path:logs/trajectory-batch-input.jsonl}")
            String inputPath,
            @Value("${ai.agent.graph.trajectory.batch-output-path:logs/trajectory-batch-output.jsonl}")
            String outputPath,
            @Value("${" + CONFIRM_PERSIST_PROPERTY + ":false}") boolean persistConfirmed) {
        this.executionService = Objects.requireNonNull(executionService, "executionService");
        this.exportService = Objects.requireNonNull(exportService, "exportService");
        this.json = Objects.requireNonNull(json, "json");
        this.inputPath = Path.of(Objects.requireNonNull(inputPath, "inputPath"));
        this.outputPath = Path.of(Objects.requireNonNull(outputPath, "outputPath"));
        this.persistConfirmed = persistConfirmed;
    }

    /** 配置路径。 */
    public Path inputPath() {
        return inputPath;
    }

    /** 配置的输出路径。 */
    public Path outputPath() {
        return outputPath;
    }

    /** 是否显式确认了"会写入真实运行记录"。 */
    public boolean persistConfirmed() {
        return persistConfirmed;
    }

    /**
     * 批量模式入口：先要求显式确认（批量身份会落进真实运行记录），再读配置的输入 JSONL、
     * 写出每个场景一行 JSON。
     *
     * @throws IllegalStateException 没有设置 {@value #CONFIRM_PERSIST_PROPERTY}=true
     */
    @Override
    public void run(ApplicationArguments args) {
        if (!persistConfirmed) {
            throw new IllegalStateException("trajectory-batch 会按输入 JSONL 里的 role/userId 写入"
                    + "真实运行记录（biz_ai_agent_run.user_id/role_code）；确认目标数据源后设置 "
                    + CONFIRM_PERSIST_PROPERTY + "=true 才能运行");
        }
        log.warn("ai_agent_trajectory_batch outcome=starting input={} output={} "
                        + "note=run rows are persisted with operator-supplied role/userId",
                inputPath, outputPath);
        List<String> lines = runFile(inputPath, outputPath);
        log.info("ai_agent_trajectory_batch outcome=completed scenarios={} output={}",
                lines.size(), outputPath);
    }

    /** 读输入、跑场景、写输出；返回值同时便于测试与诊断。 */
    public List<String> runFile(Path input, Path output) {
        List<String> lines = runScenarios(readScenarios(input));
        writeLines(output, lines);
        return lines;
    }

    /** 读取场景 JSONL（空行忽略；坏行按行号报错，不回显原文）。 */
    public List<Scenario> readScenarios(Path input) {
        List<String> raw;
        try {
            raw = Files.readAllLines(input, StandardCharsets.UTF_8);
        }
        catch (IOException error) {
            throw new IllegalStateException("无法读取批量场景文件: " + input, error);
        }
        List<Scenario> scenarios = new ArrayList<>();
        for (int index = 0; index < raw.size(); index++) {
            String line = raw.get(index).trim();
            if (line.isEmpty()) {
                continue;
            }
            scenarios.add(scenario(line, index + 1));
        }
        return List.copyOf(scenarios);
    }

    /**
     * 每个场景一次 {@link AgentGraphExecutionService#executeSync}，然后交给导出服务编码。
     */
    public List<String> runScenarios(List<Scenario> scenarios) {
        List<TrajectoryExportRun> runs = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            SecurityUser user = new SecurityUser(scenario.userId(), "batch-" + scenario.userId(),
                    null, scenario.role(), null, true);
            AgentGraphExecutionService.Execution execution =
                    executionService.executeSync(user, requestFor(scenario));
            runs.add(TrajectoryExportRun.of(execution, scenario.name(),
                    requestSummary(scenario, execution)));
        }
        return exportService.export(runs);
    }

    /** 场景 -> 服务端请求：角色入口带分析类型，学生入口固定内部目标 {@code STUDY_PLAN}。 */
    private static AgentGraphRequest requestFor(Scenario scenario) {
        if (scenario.analysisType() != null && !scenario.analysisType().isBlank()) {
            return AgentGraphRequest.forRole(scenario.graphId(), scenario.agentType(),
                    scenario.analysisType(), scenario.input(), scenario.periodDays());
        }
        return AgentGraphRequest.forStudent(AgentGraphExecutionService.STUDENT_GOAL,
                scenario.input(), scenario.periodDays(), scenario.subject(), scenario.topK());
    }

    /**
     * 服务端请求摘要：键集合与运行记录的 {@code request_json} 口径一致
     * （{@link AgentGraphExecutionService#STUDENT_REQUEST_KEYS} /
     * {@link AgentGraphExecutionService#ROLE_REQUEST_KEYS}），文本走服务端同一份脱敏/限长规范化，
     * 因此导出行里不可能出现未脱敏的输入。
     */
    private static Map<String, Object> requestSummary(Scenario scenario,
                                                     AgentGraphExecutionService.Execution execution) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("graphId", execution.graphId());
        summary.put("agentType", execution.agentType());
        boolean roleEntrance = scenario.analysisType() != null && !scenario.analysisType().isBlank();
        if (roleEntrance) {
            summary.put("analysisType", scenario.analysisType());
            summary.put("periodDays", scenario.periodDays() == null
                    ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : scenario.periodDays());
            summary.put("focus", AgentGraphExecutionService.normalizeRequestText(scenario.input()));
            return summary;
        }
        summary.put("subject", scenario.subject() == null ? 1 : scenario.subject());
        // windowDays 是历史键名；值与执行服务的缺省口径一致。
        summary.put("windowDays", scenario.periodDays() == null
                ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : scenario.periodDays());
        summary.put("goal", AgentGraphExecutionService.normalizeRequestText(scenario.input()));
        summary.put(AgentGraphExecutionService.INTERNAL_GOAL_KEY,
                AgentGraphExecutionService.STUDENT_GOAL);
        summary.put("topK", scenario.topK() == null
                ? AgentGraphExecutionService.DEFAULT_TOP_K : scenario.topK());
        return summary;
    }

    private Scenario scenario(String line, int lineNumber) {
        JsonNode node;
        try {
            node = json.readTree(line);
        }
        catch (JsonProcessingException error) {
            throw new IllegalStateException("批量场景第 " + lineNumber + " 行不是合法 JSON", error);
        }
        if (node == null || !node.isObject()) {
            throw new IllegalStateException("批量场景第 " + lineNumber + " 行不是 JSON 对象");
        }
        return new Scenario(
                text(node, "scenario", "scenario-" + lineNumber),
                text(node, "role", DEFAULT_ROLE),
                node.hasNonNull("userId") ? node.get("userId").asLong() : DEFAULT_USER_ID,
                text(node, "graphId", null),
                text(node, "agentType", null),
                text(node, "analysisType", null),
                text(node, "input", ""),
                integer(node, "periodDays"),
                integer(node, "subject"),
                integer(node, "topK"));
    }

    private void writeLines(Path output, List<String> lines) {
        try {
            Path parent = output.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder payload = new StringBuilder();
            for (String line : lines) {
                payload.append(line).append('\n');
            }
            Files.writeString(output, payload.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING);
        }
        catch (IOException error) {
            throw new IllegalStateException("无法写入批量导出文件: " + output, error);
        }
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || value.asText().isBlank() ? fallback : value.asText();
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.canConvertToInt() ? null : value.asInt();
    }

    /**
     * 一个批量场景：标识 + 服务端请求字段。它<strong>不</strong>承载身份令牌或工具选择，
     * 图与工具白名单仍由服务端目录决定。
     *
     * @param name         场景名（导出行里的 {@code scenario}）
     * @param role         角色码（本地诊断模式由操作者给出）
     * @param userId       运行记录的用户 ID（本地诊断模式由操作者给出）
     * @param graphId      角色入口的图 ID；学生入口为 {@code null}（服务端选定）
     * @param agentType    角色入口的 agentType；学生入口为 {@code null}
     * @param analysisType 角色分析类型；非空即角色入口
     * @param input        任务文本（服务端会脱敏并限长）
     * @param periodDays   时间窗口；{@code null} 表示由执行服务取缺省
     * @param subject      学生科目；角色入口为 {@code null}
     * @param topK         学生证据条数；角色入口为 {@code null}
     */
    public record Scenario(
            String name,
            String role,
            long userId,
            String graphId,
            String agentType,
            String analysisType,
            String input,
            Integer periodDays,
            Integer subject,
            Integer topK) {

        public Scenario {
            name = name == null || name.isBlank() ? "scenario" : name;
            role = role == null || role.isBlank() ? DEFAULT_ROLE : role;
            input = input == null ? "" : input;
        }
    }
}
