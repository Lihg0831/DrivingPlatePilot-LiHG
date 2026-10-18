package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryReplayService;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 人读轮次日志与回放（设计 §11.3，计划 Task 13 Step 1）。
 *
 * <p><b>被证明的行为</b>：</p>
 * <ol>
 *   <li>每行是<em>一行</em>事件，携带 {@code seq(#N)}/{@code turn}/{@code llmCallIndex}/
 *       {@code event}/{@code agent}/{@code decision}/{@code outputKey}/{@code tool}/
 *       {@code duration}/{@code tokens}/{@code degraded}，以及脱敏后的 {@code summary}；</li>
 *   <li>只凭日志即可重放 {@code supervisor -> 专家A -> 专家B -> ... -> FINISH}：
 *       {@code #1 route -> fact_expert} … {@code #5 route -> FINISH}、{@code #6 finalize}
 *       这条子序列逐字成立；</li>
 *   <li>模型调用序号从 0 起<strong>连续</strong>，且最后一次路由决策是 {@code FINISH}
 *       （终止可验证）；</li>
 *   <li>日志里没有 prompt 原文、工具参数原文或敏感值。</li>
 * </ol>
 *
 * <p><b>与运行时 recorder 的分工</b>：本测试的输入永远来自权威的
 * {@link AgentTrajectoryRecorder}（先脱敏再 hash 的唯一入口），本类只做<em>呈现</em>，
 * 不重新解析也不重新脱敏。</p>
 */
class TrajectoryReplayTest {

    private static final String GRAPH_ID = "student_driving_graph";
    private static final String ROLE = "STUDENT";
    private static final String SUPERVISOR = "supervisor";
    private static final String FACT_EXPERT = "fact_expert";
    private static final String KNOWLEDGE_EXPERT = "knowledge_expert";
    private static final String FINAL_AUTHOR = "study_plan_author";
    private static final String MODEL = "qwen-plus";
    private static final String FACT_OUTPUT_KEY = "student_fact_digest";
    private static final String PLAN_OUTPUT_KEY = "student_study_plan";
    private static final String DELIVERY = "# 学习计划：先复习交通标志";

    /** 路由 system prompt：绝不能被写进人读日志。 */
    private static final String ROUTING_SYSTEM_PROMPT =
            "你是调度者，只依据闭集选择下一个目标，不得输出任何解释。";

    /** 含敏感形态的模型输入：人读日志里只能出现脱敏后的摘要。 */
    private static final String SENSITIVE_INPUT =
            "请分析学员 13800138000 的档案，Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abcdef";

    /** 含敏感形态的工具参数：绝不进人读日志。 */
    private static final String SENSITIVE_TOOL_ARGS =
            "{\"studentId\":13800138000,\"dsn\":\"jdbc:mysql://10.0.0.9:3306/driving?password=SuperSecret123\"}";

    private final TrajectoryReplayService replay = new TrajectoryReplayService();

    // ------------------------------------------------------------------
    // Step 1（brief 逐字）：顺序与 FINISH
    // ------------------------------------------------------------------

    @Test
    void readableLogRestoresAgentCallOrderAndFinish() {
        assertThat(replay.render(events())).containsSubsequence(
                "#1 route -> fact_expert", "#2 model fact_expert",
                "#3 tool STUDENT_PROFILE", "#4 model fact_expert",
                "#5 route -> FINISH", "#6 finalize");
    }

    // ------------------------------------------------------------------
    // 每行的字段清单
    // ------------------------------------------------------------------

    @Test
    void everyLineCarriesTheReplayFieldsAndStaysOnASingleLine() {
        List<String> lines = replay.renderLines(events());

        assertThat(lines)
                .as("一条事件恰好一行：行内换行会让人读日志无法按行回放")
                .hasSize(6);
        assertThat(lines).allSatisfy(line -> assertThat(line)
                .contains("runId=91", "turn=", "llmCallIndex=", "agent=", "decision=", "outputKey=",
                        "tool=", "duration=", "tokens=", "degraded=", "summary="));

        assertThat(lines.get(0))
                .startsWith("#1 route -> fact_expert")
                .contains("turn=1", "llmCallIndex=0", "agent=supervisor", "decision=fact_expert",
                        "degraded=false");
        assertThat(lines.get(2))
                .startsWith("#3 tool STUDENT_PROFILE")
                .contains("tool=STUDENT_PROFILE", "agent=STUDENT_PROFILE");
        assertThat(lines.get(3))
                .startsWith("#4 model fact_expert")
                .contains("outputKey=" + FACT_OUTPUT_KEY);
        assertThat(lines.get(5))
                .startsWith("#6 finalize")
                .contains("outputKey=" + PLAN_OUTPUT_KEY);
    }

    /**
     * 决策/节点名同样可能带换行或制表符（模型输出里的转义、多行 YAML 值），
     * "一条事件一行"必须是<strong>所有字段</strong>的结构性保证，而不是"摘要那一个字段恰好被压平了"。
     */
    @Test
    void aDecisionContainingLineBreaksCannotBreakTheOneEventPerLineGuarantee() {
        AgentTrajectoryRecorder recorder = recorder();
        recorder.beginTurn(1);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "super\nvisor", MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, "{\"agent\":\"fact\\nexpert\"}",
                AgentTrajectoryRecorder.UsageReport.provider(90, 6), 5L, null, "");
        recorder.relabelLastWithDecision("fact\nexpert\t-1");

        List<String> lines = replay.renderLines(recorder.events());

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0))
                .as("行内绝不能出现换行/回车/制表符：否则一条事件会被读成两条")
                .doesNotContain("\n", "\r", "\t")
                .startsWith("#1 route -> fact expert -1")
                .contains("agent=super visor");
    }

    @Test
    void tokenAndDurationFieldsComeFromTheRedactedEventItself() {
        List<String> lines = replay.renderLines(events());

        assertThat(lines.get(1))
                .contains("llmCallIndex=1", "tokens=120/8", "duration=12ms");
        assertThat(lines.get(2))
                .as("工具事件不调用模型：token 记 0/0，来源留在事件里")
                .contains("tokens=0/0");
    }

    // ------------------------------------------------------------------
    // 序号连续与终止可验证
    // ------------------------------------------------------------------

    @Test
    void replayedCallIndicesAreConsecutiveAndTheRunTerminatesWithFinish() {
        TrajectoryReplayService.Replay replayed = replay.replay(events());

        assertThat(replayed.steps()).extracting(TrajectoryReplayService.Step::event)
                .containsExactly("route", "model", "tool", "model", "route", "finalize");
        assertThat(replayed.steps()).extracting(TrajectoryReplayService.Step::seq)
                .containsExactly(0, 1, 2, 3, 4, 5);
        assertThat(replayed.modelCallIndices())
                .as("模型调用序号从 0 起连续（tool/finalize 复用当前序号）")
                .containsExactly(0, 1, 2, 3);
        assertThat(replayed.callIndicesAreConsecutive()).isTrue();
        assertThat(replayed.terminatesWithFinish()).isTrue();
        assertThat(replayed.routeTargets()).containsExactly(FACT_EXPERT, "FINISH");
    }

    @Test
    void twoExpertsReplayAsSupervisorToEachExpertThenFinish() {
        List<AgentTrajectoryEvent> multi = twoExpertEvents();
        TrajectoryReplayService.Replay replayed = replay.replay(multi);

        assertThat(replayed.routingSequence())
                .as("设计 §11.3 要求只凭日志即可重放 supervisor -> 专家A -> 专家B -> ... -> FINISH")
                .isEqualTo("supervisor -> fact_expert -> knowledge_expert -> FINISH");
        assertThat(replayed.callIndicesAreConsecutive()).isTrue();
        assertThat(replayed.terminatesWithFinish()).isTrue();
        assertThat(replay.renderLines(multi)).extracting(line -> line.substring(0, 2))
                .containsExactly("#1", "#2", "#3", "#4", "#5", "#6", "#7", "#8");
    }

    @Test
    void aRunThatNeverRoutedToFinishIsReportedAsNotTerminated() {
        List<AgentTrajectoryEvent> incomplete = replayEligibleEventsWithoutFinish();

        assertThat(replay.replay(incomplete).terminatesWithFinish())
                .as("没有 FINISH 的运行绝不能被人读日志说成已终止")
                .isFalse();
    }

    // ------------------------------------------------------------------
    // 脱敏
    // ------------------------------------------------------------------

    @Test
    void readableLogNeverCarriesPromptToolArgumentsOrSensitiveValues() {
        String rendered = replay.render(twoExpertEvents());

        assertThat(rendered)
                .doesNotContain("13800138000", "jdbc:", "SuperSecret123",
                        "eyJhbGciOiJIUzI1NiJ9", "请分析学员")
                .as("system prompt 与工具参数原文都不进人读日志（只留脱敏摘要）")
                .doesNotContain(ROUTING_SYSTEM_PROMPT, SENSITIVE_TOOL_ARGS);
    }

    // ------------------------------------------------------------------
    // 夹具：全部经权威 recorder 产生（先脱敏再 hash 的唯一入口）
    // ------------------------------------------------------------------

    private static List<AgentTrajectoryEvent> events() {
        AgentTrajectoryRecorder recorder = recorder();
        recorder.beginTurn(1);
        route(recorder, FACT_EXPERT);
        recorder.useOutputKey(FACT_OUTPUT_KEY);
        recorder.recordModel(AgentTrajectoryEvent.MODEL, FACT_EXPERT, MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, modelOutput(),
                AgentTrajectoryRecorder.UsageReport.provider(120, 8), 12L, null, FACT_OUTPUT_KEY);
        recorder.recordTool("STUDENT_PROFILE", SENSITIVE_TOOL_ARGS, true,
                RoleAgentSensitiveDataPolicy.redactModelText("档案：弱项为交通标志"));
        recorder.recordModel(AgentTrajectoryEvent.MODEL, FACT_EXPERT, MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, modelOutput(),
                AgentTrajectoryRecorder.UsageReport.provider(200, 30), 40L, null, FACT_OUTPUT_KEY);
        recorder.beginTurn(2);
        route(recorder, "FINISH");
        recorder.useOutputKey(PLAN_OUTPUT_KEY);
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, FINAL_AUTHOR, MODEL, "", DELIVERY,
                null, 0L, "");
        return recorder.events();
    }

    private static List<AgentTrajectoryEvent> twoExpertEvents() {
        AgentTrajectoryRecorder recorder = recorder();
        recorder.beginTurn(1);
        route(recorder, FACT_EXPERT);
        recorder.useOutputKey(FACT_OUTPUT_KEY);
        recorder.recordModel(AgentTrajectoryEvent.MODEL, FACT_EXPERT, MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, modelOutput(),
                AgentTrajectoryRecorder.UsageReport.provider(120, 8), 12L, null, FACT_OUTPUT_KEY);
        recorder.recordTool("STUDENT_PROFILE", SENSITIVE_TOOL_ARGS, true,
                RoleAgentSensitiveDataPolicy.redactModelText("档案：弱项为交通标志"));
        recorder.recordModel(AgentTrajectoryEvent.MODEL, FACT_EXPERT, MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, modelOutput(),
                AgentTrajectoryRecorder.UsageReport.provider(200, 30), 40L, null, FACT_OUTPUT_KEY);
        recorder.beginTurn(2);
        route(recorder, KNOWLEDGE_EXPERT);
        recorder.useOutputKey("student_knowledge_digest");
        recorder.recordTool("DRIVING_KNOWLEDGE", SENSITIVE_TOOL_ARGS, true,
                RoleAgentSensitiveDataPolicy.redactModelText("知识：交通标志三色含义"));
        route(recorder, "FINISH");
        recorder.useOutputKey(PLAN_OUTPUT_KEY);
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, FINAL_AUTHOR, MODEL, "", DELIVERY,
                null, 0L, "");
        return recorder.events();
    }

    private static List<AgentTrajectoryEvent> replayEligibleEventsWithoutFinish() {
        AgentTrajectoryRecorder recorder = recorder();
        recorder.beginTurn(1);
        route(recorder, FACT_EXPERT);
        recorder.useOutputKey(FACT_OUTPUT_KEY);
        recorder.recordModel(AgentTrajectoryEvent.MODEL, FACT_EXPERT, MODEL,
                ROUTING_SYSTEM_PROMPT, SENSITIVE_INPUT, modelOutput(),
                AgentTrajectoryRecorder.UsageReport.provider(120, 8), 12L, null, FACT_OUTPUT_KEY);
        return recorder.events();
    }

    private static AgentTrajectoryRecorder recorder() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(GRAPH_ID, ROLE);
        recorder.useGraphModel(MODEL);
        recorder.useRunId(91L);
        return recorder;
    }

    /** 一次真实路由调用 + 决策重新标注（与 TracedSupervisorEdgeAction 同一条路径）。 */
    private static void route(AgentTrajectoryRecorder recorder, String decision) {
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, SUPERVISOR, MODEL, ROUTING_SYSTEM_PROMPT,
                SENSITIVE_INPUT, "{\"agent\":\"" + decision + "\"}",
                AgentTrajectoryRecorder.UsageReport.provider(90, 6), 5L, null, "");
        recorder.relabelLastWithDecision(decision);
    }

    /** 含敏感形态的模型输出（recorder 会先脱敏再截断成摘要）。 */
    private static String modelOutput() {
        return "档案：弱项为交通标志\n联系 13800138000\npassword=SuperSecret123";
    }
}
