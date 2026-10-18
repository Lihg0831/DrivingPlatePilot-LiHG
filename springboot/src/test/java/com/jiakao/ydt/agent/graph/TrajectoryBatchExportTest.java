package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryBatchExportService;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryBatchRunner;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryExportRun;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批量场景导出与独立批量 runner（设计 §11.4，计划 Task 13 Step 1/Step 4）。
 *
 * <p><b>被证明的行为</b>：</p>
 * <ol>
 *   <li>一次导出至少 3 个<strong>独立</strong>场景，每个场景一行 JSON，且每行都带
 *       {@code decisions} 并以 {@code FINISH} 收尾；</li>
 *   <li>每行同时满足两处合同：§11.4 的
 *       {@code scenario/messages/outputs/decisions/final_output/orchestration}，
 *       以及"graphId / 角色 / 服务端请求摘要 / decisions / 事件 / 终态 / deliveryHash"；</li>
 *   <li>{@code TrajectoryBatchRunner} 在<strong>默认 profile 下不存在</strong>，
 *       只在 {@code trajectory-batch} 下被创建（真实组件扫描，不是反射读注解）；</li>
 *   <li>runner 的每一个场景都交给<strong>与生产相同的</strong>
 *       {@link AgentGraphExecutionService#executeSync}，自己不复制任何图/工具/格式化逻辑；</li>
 *   <li>导出行不含完整 prompt、JWT、手机号、SQL、密码或真实 API key。</li>
 * </ol>
 */
class TrajectoryBatchExportTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String STUDENT_GRAPH = "student_driving_graph";
    private static final String COACH_GRAPH = "coach_teaching_graph";
    private static final String STUDENT_ROLE = "STUDENT";
    private static final String COACH_ROLE = "COACH";
    private static final String STUDENT_AGENT_TYPE = "STUDENT_DRIVING";
    private static final String COACH_AGENT_TYPE = "COACH_TEACHING";
    private static final String MODEL = "qwen-plus";
    private static final String STUDENT_DELIVERY = "# 学习计划：先复习交通标志";
    private static final String COACH_DELIVERY = "# 教学计划：学员甲需补理论";

    /** 场景输入里出现的敏感形态：导出行只能带脱敏摘要。 */
    private static final String SENSITIVE_INPUT =
            "学员 13800138000 说 password=SuperSecret123，db=jdbc:mysql://10.0.0.9:3306/driving";

    private final TrajectoryBatchExportService exporter = new TrajectoryBatchExportService(JSON);

    // ------------------------------------------------------------------
    // Step 1（brief 逐字）：至少三个独立场景、decisions 以 FINISH 结尾
    // ------------------------------------------------------------------

    @Test
    void exportsAtLeastThreeIndependentScenariosEndingInFinish() {
        List<String> lines = exporter.export(List.of(
                studentRun(1L, "student-no-exam-history"),
                studentRun(2L, "student-weak-traffic-signs"),
                coachRun(3L, "coach-teaching-plan")));

        assertThat(lines).hasSize(3);
        assertThat(lines).allSatisfy(line -> assertThat(line).contains("\"decisions\"", "FINISH"));
        assertThat(lines)
                .as("每条 decisions 都必须以 FINISH 结尾（不是随便某处出现过 FINISH）")
                .allSatisfy(line -> {
                    JsonNode decisions = tree(line).get("decisions");
                    assertThat(decisions.isArray()).isTrue();
                    assertThat(decisions).isNotEmpty();
                    assertThat(decisions.get(decisions.size() - 1).asText()).isEqualTo("FINISH");
                });
        assertThat(lines).extracting(line -> tree(line).get("scenario").asText())
                .doesNotHaveDuplicates();
    }

    /** 空场景文件（空文件 / 全是空行）：文案说的是"场景文件为空"，而不是"导出调用为空"。 */
    @Test
    void anEmptyScenarioFileIsReportedAsSuch() {
        assertThatThrownBy(() -> exporter.export(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("批量场景文件为空");
    }

    @Test
    void everyExportLineCarriesTheBatchShapeAndTheRunEvidence() throws Exception {
        String line = exporter.export(List.of(studentRun(1L, "student-no-exam-history"))).get(0);
        JsonNode node = JSON.readTree(line);

        // §11.4 的批量输出形状
        assertThat(node.get("scenario").asText()).isEqualTo("student-no-exam-history");
        assertThat(node.get("messages").isArray()).isTrue();
        assertThat(node.get("messages")).isNotEmpty();
        assertThat(node.get("outputs").isObject()).isTrue();
        assertThat(node.get("outputs").has("student_study_plan")).isTrue();
        assertThat(node.get("final_output").asText()).isEqualTo(STUDENT_DELIVERY);
        assertThat(node.get("orchestration").get("finalAuthor").asText())
                .isEqualTo("study_plan_author");

        // 每个运行一行的证据形状
        assertThat(node.get("runId").asLong()).isEqualTo(1L);
        assertThat(node.get("graphId").asText()).isEqualTo(STUDENT_GRAPH);
        assertThat(node.get("role").asText()).isEqualTo(STUDENT_ROLE);
        assertThat(node.get("agentType").asText()).isEqualTo(STUDENT_AGENT_TYPE);
        assertThat(node.get("request").get("graphId").asText()).isEqualTo(STUDENT_GRAPH);
        assertThat(node.get("request").get("internalGoal").asText())
                .isEqualTo(AgentGraphExecutionService.STUDENT_GOAL);
        assertThat(requestKeys(node)).as("服务端请求摘要的键集合与运行记录口径一致")
                .containsExactlyInAnyOrderElementsOf(AgentGraphExecutionService.STUDENT_REQUEST_KEYS);

        assertThat(node.get("decisions")).extracting(JsonNode::asText)
                .containsExactly("fact_expert", "FINISH");

        assertThat(node.get("events").isArray())
                .as("trajectory_json 的裸数组合同在导出里同样成立")
                .isTrue();
        assertThat(node.get("events")).hasSize(6);
        assertThat(node.get("events").get(0).get("event").asText()).isEqualTo("route");
        assertThat(node.get("events").get(0).get("runId").asLong())
                .as("事件带 runId：单独搬运事件数组也不会丢行上下文")
                .isEqualTo(1L);

        assertThat(node.get("terminal").get("status").asText())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(node.get("terminal").get("degraded").asBoolean()).isFalse();
        assertThat(node.get("deliveryHash").asText()).hasSize(64);
    }

    @Test
    void theThreeScenariosStayDistinctAndTheExportIsDeterministic() {
        List<TrajectoryExportRun> runs = List.of(
                studentRun(1L, "student-no-exam-history"),
                studentRun(2L, "student-weak-traffic-signs"),
                coachRun(3L, "coach-teaching-plan"));

        List<String> first = exporter.export(runs);

        assertThat(exporter.export(runs))
                .as("同输入必须得到逐字相同的输出（批量证据可对比、可回归）")
                .isEqualTo(first);
        assertThat(first).extracting(line -> tree(line).get("scenario").asText())
                .containsExactly("student-no-exam-history", "student-weak-traffic-signs",
                        "coach-teaching-plan");
        assertThat(first).extracting(line -> tree(line).get("runId").asLong())
                .containsExactly(1L, 2L, 3L);
        assertThat(first).extracting(line -> tree(line).get("role").asText())
                .containsExactly(STUDENT_ROLE, STUDENT_ROLE, COACH_ROLE);
    }

    @Test
    void exportLinesNeverCarryPromptSecretsOrSql() {
        String line = exporter.export(List.of(studentRun(1L, "student-no-exam-history"))).get(0);

        assertThat(line)
                .doesNotContain("13800138000", "SuperSecret123", "jdbc:", "请只依据闭集")
                .satisfies(exported -> assertThat(RoleAgentSensitiveDataPolicy.redactModelText(exported))
                        .as("导出行必须已经是脱敏结果：再脱敏一次不改变它")
                        .isEqualTo(exported));
    }

    // ------------------------------------------------------------------
    // 独立批量 runner：默认 profile 不存在，且走生产执行服务
    // ------------------------------------------------------------------

    @Test
    void batchRunnerIsAbsentFromTheDefaultProfileAndCreatedByItsOwnProfile() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(AgentGraphExecutionService.class,
                        () -> mock(AgentGraphExecutionService.class))
                .withBean(TrajectoryBatchExportService.class, () -> exporter)
                .withBean(ObjectMapper.class, () -> JSON)
                .withUserConfiguration(BatchRunnerScan.class);

        runner.run(context -> assertThat(context)
                .as("默认 profile 绝不创建批量 runner（它不进生产启动路径）")
                .doesNotHaveBean(TrajectoryBatchRunner.class));

        runner.withPropertyValues("spring.profiles.active=" + TrajectoryBatchRunner.PROFILE)
                .run(context -> {
                    assertThat(context)
                            .as("只有 trajectory-batch profile 才创建批量 runner")
                            .hasSingleBean(TrajectoryBatchRunner.class);
                    TrajectoryBatchRunner batch = context.getBean(TrajectoryBatchRunner.class);
                    assertThat(batch.inputPath())
                            .isEqualTo(Path.of("logs/trajectory-batch-input.jsonl"));
                    assertThat(batch.outputPath())
                            .as("批量输出不与轨迹 JSONL 共用文件：两种行形状不能混在一个文件里")
                            .isEqualTo(Path.of("logs/trajectory-batch-output.jsonl"));
                });
    }

    /**
     * <strong>身份守卫</strong>：批量模式的身份来自输入 JSONL，而每个场景都走
     * {@code executeSync} → {@code AiAgentRunService.start}，所以它<strong>会写真实运行记录</strong>。
     * profile 的真实入口因此要求显式确认；默认（未确认）必须直接失败，而不是静默写生产库。
     */
    @Test
    void theBatchProfileRefusesToRunWithoutExplicitPersistenceConfirmation(@TempDir Path temp) {
        TrajectoryBatchRunner unconfirmed = new TrajectoryBatchRunner(
                mock(AgentGraphExecutionService.class), exporter, JSON,
                temp.resolve("in.jsonl").toString(), temp.resolve("out.jsonl").toString(), false);

        assertThat(unconfirmed.persistConfirmed()).isFalse();
        assertThatThrownBy(() -> unconfirmed.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TrajectoryBatchRunner.CONFIRM_PERSIST_PROPERTY,
                        "biz_ai_agent_run")
                .hasMessageContaining("role/userId");

        TrajectoryBatchRunner confirmed = new TrajectoryBatchRunner(
                mock(AgentGraphExecutionService.class), exporter, JSON,
                temp.resolve("in.jsonl").toString(), temp.resolve("out.jsonl").toString(), true);
        assertThat(confirmed.persistConfirmed()).isTrue();
        assertThatThrownBy(() -> confirmed.run(null))
                .as("确认之后才真的去读输入文件（这里文件不存在，因此是读文件失败而不是守卫失败）")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("无法读取批量场景文件");
    }

    @Test
    void theProfileCreatedRunnerDefaultsToUnconfirmedPersistence() {
        new ApplicationContextRunner()
                .withBean(AgentGraphExecutionService.class,
                        () -> mock(AgentGraphExecutionService.class))
                .withBean(TrajectoryBatchExportService.class, () -> exporter)
                .withBean(ObjectMapper.class, () -> JSON)
                .withUserConfiguration(BatchRunnerScan.class)
                .withPropertyValues("spring.profiles.active=" + TrajectoryBatchRunner.PROFILE)
                .run(context -> assertThat(
                        context.getBean(TrajectoryBatchRunner.class).persistConfirmed())
                        .as("默认必须是否认的：忘记确认就拒绝运行，而不是写生产库")
                        .isFalse());
    }

    @Test
    void batchRunnerRunsEveryScenarioThroughTheProductionExecutionService(@TempDir Path temp)
            throws Exception {
        AgentGraphExecutionService service = mock(AgentGraphExecutionService.class);
        when(service.executeSync(any(), any())).thenReturn(
                execution(1L, STUDENT_GRAPH, STUDENT_ROLE, STUDENT_AGENT_TYPE, STUDENT_DELIVERY),
                execution(2L, STUDENT_GRAPH, STUDENT_ROLE, STUDENT_AGENT_TYPE, STUDENT_DELIVERY),
                execution(3L, COACH_GRAPH, COACH_ROLE, COACH_AGENT_TYPE, COACH_DELIVERY));
        Path input = writeScenarios(temp.resolve("scenarios.jsonl"));
        Path output = temp.resolve("out.jsonl");
        TrajectoryBatchRunner runner = new TrajectoryBatchRunner(
                service, exporter, JSON, input.toString(), output.toString(), true);

        List<String> lines = runner.runFile(input, output);

        ArgumentCaptor<AgentGraphRequest> requests =
                ArgumentCaptor.forClass(AgentGraphRequest.class);
        verify(service, times(3)).executeSync(any(), requests.capture());
        assertThat(requests.getAllValues()).extracting(AgentGraphRequest::input)
                .containsExactly(SENSITIVE_INPUT, "复习交通标志", "上月教学风险");
        assertThat(requests.getAllValues().get(2).roleEntrance())
                .as("角色场景必须走角色入口（分析类型随请求一起传递）")
                .isTrue();
        assertThat(requests.getAllValues().get(0).roleEntrance()).isFalse();

        assertThat(lines).hasSize(3);
        assertThat(Files.readAllLines(output, StandardCharsets.UTF_8))
                .as("输出 JSONL 每行一个场景")
                .hasSize(3);
        assertThat(tree(lines.get(2)).get("agentType").asText()).isEqualTo(COACH_AGENT_TYPE);
        assertThat(tree(lines.get(0)).get("scenario").asText())
                .isEqualTo("student-no-exam-history");
        assertThat(tree(lines.get(0)).get("request").get("internalGoal").asText())
                .isEqualTo(AgentGraphExecutionService.STUDENT_GOAL);
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static JsonNode tree(String line) {
        try {
            return JSON.readTree(line);
        }
        catch (JsonProcessingException error) {
            throw new IllegalStateException("导出行必须是合法 JSON", error);
        }
    }

    /** JSON 对象的键集合（保持文件里的顺序）。 */
    private static List<String> requestKeys(JsonNode node) {
        List<String> keys = new ArrayList<>();
        node.get("request").fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private static TrajectoryExportRun studentRun(long runId, String scenario) {
        return TrajectoryExportRun.of(
                execution(runId, STUDENT_GRAPH, STUDENT_ROLE, STUDENT_AGENT_TYPE, STUDENT_DELIVERY),
                scenario, studentRequestSummary());
    }

    private static TrajectoryExportRun coachRun(long runId, String scenario) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("graphId", COACH_GRAPH);
        summary.put("agentType", COACH_AGENT_TYPE);
        summary.put("analysisType", "TEACHING_PLAN");
        summary.put("periodDays", 30);
        summary.put("focus", RoleAgentSensitiveDataPolicy.redactModelText("上月教学风险"));
        return TrajectoryExportRun.of(
                execution(runId, COACH_GRAPH, COACH_ROLE, COACH_AGENT_TYPE, COACH_DELIVERY),
                scenario, summary);
    }

    private static Map<String, Object> studentRequestSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("graphId", STUDENT_GRAPH);
        summary.put("agentType", STUDENT_AGENT_TYPE);
        summary.put("subject", 1);
        summary.put("windowDays", 30);
        summary.put("goal", RoleAgentSensitiveDataPolicy.redactModelText(SENSITIVE_INPUT));
        summary.put("internalGoal", AgentGraphExecutionService.STUDENT_GOAL);
        summary.put("topK", 3);
        return summary;
    }

    /** 一次已完成的运行：轨迹来自权威 recorder，终态来自生产 {@link AgentGraphResult}。 */
    private static AgentGraphExecutionService.Execution execution(long runId, String graphId,
                                                                  String roleCode, String agentType,
                                                                  String delivery) {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(graphId, roleCode);
        recorder.useGraphModel(MODEL);
        recorder.useRunId(runId);
        recorder.beginTurn(1);
        recordRoute(recorder, "fact_expert");
        recorder.useOutputKey("student_fact_digest");
        recorder.recordModel(AgentTrajectoryEvent.MODEL, "fact_expert", MODEL,
                "你是调度者，只依据闭集选择下一个目标。", SENSITIVE_INPUT, "档案摘要：弱项交通标志",
                AgentTrajectoryRecorder.UsageReport.provider(120, 8), 12L, null, "student_fact_digest");
        recorder.recordTool("STUDENT_PROFILE", "{\"studentId\":13800138000}", true,
                RoleAgentSensitiveDataPolicy.redactModelText("档案：弱项为交通标志"));
        recorder.recordModel(AgentTrajectoryEvent.MODEL, "fact_expert", MODEL,
                "你是调度者，只依据闭集选择下一个目标。", SENSITIVE_INPUT, "档案摘要：弱项交通标志",
                AgentTrajectoryRecorder.UsageReport.provider(200, 30), 40L, null, "student_fact_digest");
        recorder.beginTurn(2);
        recordRoute(recorder, "FINISH");
        recorder.useOutputKey("student_study_plan");
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "study_plan_author", MODEL, "",
                delivery, null, 0L, "");

        AgentGraphResult result = new AgentGraphResult(
                graphId, AgentGraphResult.STATUS_COMPLETED, delivery,
                new AgentOrchestration(graphId, roleCode, 2, 4, 505, 49, 554,
                        "study_plan_author", "", false, ""),
                recorder.events());
        return new AgentGraphExecutionService.Execution(
                runId, graphId, agentType, result,
                new AgentGraphResultAssembler.Assembly(
                        result, AgentCompatibilityFormatter.Narrative.empty(), false, ""),
                recorder,
                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.of(2026, 9, 10, 9, 0)),
                null, null);
    }

    private static void recordRoute(AgentTrajectoryRecorder recorder, String decision) {
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", MODEL,
                "你是调度者，只依据闭集选择下一个目标。", SENSITIVE_INPUT,
                "{\"agent\":\"" + decision + "\"}", AgentTrajectoryRecorder.UsageReport.provider(90, 6),
                5L, null, "");
        recorder.relabelLastWithDecision(decision);
    }

    private static Path writeScenarios(Path file) throws Exception {
        List<String> lines = new ArrayList<>();
        lines.add("{\"scenario\":\"student-no-exam-history\",\"role\":\"STUDENT\",\"userId\":501,"
                + "\"subject\":1,\"periodDays\":30,\"topK\":3,\"input\":\"" + SENSITIVE_INPUT + "\"}");
        lines.add("{\"scenario\":\"student-weak-traffic-signs\",\"role\":\"STUDENT\",\"userId\":502,"
                + "\"subject\":1,\"periodDays\":30,\"topK\":3,\"input\":\"复习交通标志\"}");
        lines.add("{\"scenario\":\"coach-teaching-plan\",\"role\":\"COACH\",\"userId\":7,"
                + "\"graphId\":\"" + COACH_GRAPH + "\",\"agentType\":\"" + COACH_AGENT_TYPE + "\","
                + "\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":30,\"input\":\"上月教学风险\"}");
        Files.write(file, lines, StandardCharsets.UTF_8);
        return file;
    }

    /** 只把 {@code TrajectoryBatchRunner} 装进容器：真实组件扫描因此真实评估 {@code @Profile}。 */
    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = TrajectoryBatchRunner.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = TrajectoryBatchRunner.class))
    static class BatchRunnerScan {
    }
}
