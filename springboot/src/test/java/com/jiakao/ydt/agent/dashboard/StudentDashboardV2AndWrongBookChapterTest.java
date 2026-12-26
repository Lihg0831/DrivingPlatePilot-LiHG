package com.jiakao.ydt.agent.dashboard;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.controller.WrongBookController;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 5 (AC-STU-06 backend):
 * Verifies BusinessDashboardView additive v2 contracts (line-trend, ActionRoute allowlist,
 * quickActions), BusinessDashboardAssembler.assembleStudentV2 vs untouched v1 assembleStudent,
 * L2 v2 SSE/NO_DATA/final dashboard wiring, and WrongBookController chapter filtering.
 */
class StudentDashboardV2AndWrongBookChapterTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static final LocalDateTime AS_OF = TODAY.atTime(10, 0, 0);

    private final BusinessDashboardAssembler assembler = new BusinessDashboardAssembler();

    @BeforeAll
    static void initMybatisMappings() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "task5-dashboard-test");
        assistant.setCurrentNamespace(StudentDashboardV2AndWrongBookChapterTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizQuestion.class);
        TableInfoHelper.initTableInfo(assistant, BizWrongBook.class);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------
    // 1. ActionRoute allowlist & additive BusinessDashboardView compatibility
    // ------------------------------------------------------------------

    @Test
    void actionRouteEnforcesStrictPathAndQueryAllowlistAndSanitizesValues() {
        BusinessDashboardView.ActionRoute valid = BusinessDashboardView.ActionRoute.safeOrNull(
                " /app/wrong-book ",
                new LinkedHashMap<>(Map.of(
                        "subject", "1",
                        "chapter", "交通标志",
                        "mode", "smart-drill",
                        "count", "20",
                        "studentId", "999",
                        "redirect", "https://evil.example",
                        "blank", "   ")),
                "  去练该章错题  ");

        assertThat(valid).isNotNull();
        assertThat(valid.path()).isEqualTo("/app/wrong-book");
        assertThat(valid.query())
                .containsEntry("subject", "1")
                .containsEntry("chapter", "交通标志")
                .containsEntry("mode", "smart-drill")
                .containsEntry("count", "20")
                .doesNotContainKeys("studentId", "redirect", "blank");
        assertThat(valid.label()).isEqualTo("去练该章错题");

        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/mock-exam", Map.of(), "模拟")).isNotNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/mock-records", Map.of(), "记录")).isNotNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/exam-reg", Map.of(), "报考")).isNotNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/appointments", Map.of(), "预约")).isNotNull();

        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/agent-models", Map.of(), "模型")).isNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("javascript:alert(1)", Map.of(), "危险")).isNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("https://example.com/app/wrong-book", Map.of(), "外链")).isNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull("/app/wrong-book/../users", Map.of(), "遍历")).isNull();
        assertThat(BusinessDashboardView.ActionRoute.safeOrNull(null, Map.of(), "空")).isNull();

        assertThatThrownBy(() -> new BusinessDashboardView.ActionRoute("/app/agent-models", Map.of(), "越权"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> valid.query().put("mode", "hacked"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void chartSeriesHighlightItemAndDashboardViewSupportAdditiveFieldsAndLegacyJson() throws Exception {
        BusinessDashboardView.ActionRoute r1 = BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/mock-exam", Map.of("subject", "1", "mode", "wrong-book"), "开始错题巩固");
        BusinessDashboardView.ActionRoute r1Dup = BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/mock-exam", Map.of("mode", "wrong-book", "subject", "1"), "重复按钮");
        BusinessDashboardView.ActionRoute r2 = BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/mock-exam", Map.of("subject", "1", "mode", "simulation"), "开始全真模拟");
        BusinessDashboardView.ActionRoute r3 = BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/exam-reg", Map.of(), "查看考场报考");
        BusinessDashboardView.ActionRoute r4 = BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/appointments", Map.of(), "超出上限");

        BusinessDashboardView.ChartSeries line = new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_LINE_TREND,
                "近期模拟成绩走势",
                List.of(
                        new BusinessDashboardView.ChartItem("12-10", 84, "分", 0.84, BusinessDashboardView.TONE_WARNING),
                        new BusinessDashboardView.ChartItem("12-15", 92, "分", 0.92, BusinessDashboardView.TONE_GOOD)),
                90.0,
                "及格线 90 分");
        assertThat(line.type()).isEqualTo("line-trend");
        assertThat(line.referenceValue()).isEqualTo(90.0);
        assertThat(line.referenceLabel()).isEqualTo("及格线 90 分");

        BusinessDashboardView.HighlightItem hi = new BusinessDashboardView.HighlightItem(
                "交通标志", "HIGH", "重点攻克", "错题 8 题", "去复练", r1);
        BusinessDashboardView view = new BusinessDashboardView(
                new BusinessDashboardView.StatusBadge("ATTENTION", "冲刺查漏", "距考 7 天"),
                List.of(),
                List.of(line),
                List.of(hi),
                List.of("先练交通标志"),
                List.of(r1, r1Dup, r2, r3, r4));

        assertThat(view.quickActions()).hasSize(3);
        assertThat(view.quickActions()).extracting(BusinessDashboardView.ActionRoute::path)
                .containsExactly("/app/mock-exam", "/app/mock-exam", "/app/exam-reg");

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        String json = mapper.writeValueAsString(view);
        BusinessDashboardView roundTrip = mapper.readValue(json, BusinessDashboardView.class);
        assertThat(roundTrip.chartSeries().get(0).type()).isEqualTo("line-trend");
        assertThat(roundTrip.chartSeries().get(0).referenceValue()).isEqualTo(90.0);
        assertThat(roundTrip.highlights().get(0).actionRoute()).isEqualTo(r1);
        assertThat(roundTrip.quickActions()).hasSize(3);

        // Legacy v1 JSON without new optional fields still deserializes cleanly
        String legacyJson = """
                {
                  "statusBadge": {"level": "GOOD", "label": "备考状态良好", "headline": "稳步推进"},
                  "metricCards": [{"key": "exam_count", "label": "模拟次数", "value": "3", "unit": "次", "tone": "info", "hint": "统计"}],
                  "chartSeries": [{"type": "horizontal-bar", "title": "薄弱章节", "items": []}],
                  "highlights": [{"title": "高速公路", "level": "HIGH", "levelLabel": "重点攻克", "reason": "错题10题", "action": "复练"}],
                  "plainActions": ["复练高速公路"]
                }
                """;
        BusinessDashboardView legacy = mapper.readValue(legacyJson, BusinessDashboardView.class);
        assertThat(legacy.quickActions()).isEmpty();
        assertThat(legacy.chartSeries().get(0).referenceValue()).isNull();
        assertThat(legacy.chartSeries().get(0).referenceLabel()).isEmpty();
        assertThat(legacy.highlights().get(0).actionRoute()).isNull();
    }

    // ------------------------------------------------------------------
    // 2. BusinessDashboardAssembler.assembleStudentV2 vs untouched v1
    // ------------------------------------------------------------------

    @Test
    void assembleStudentV2BuildsFiveCardsTrendChartPrioritizedHighlightsAndQuickActions() {
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot = fullSnapshotWithTrend(true, 2);
        StudentDiagnosticSummary diagnostic = new StudentDiagnosticSummary(
                StudentDiagnosticSummary.ReadinessLevel.CONSOLIDATING,
                StudentDiagnosticSummary.PaceDiagnosis.BALANCED,
                StudentDiagnosticSummary.TimePressure.SPRINT,
                TODAY.plusDays(7), "PREFERENCES", 7,
                List.of("交通标志"),
                6, 18, 25);
        StudentPlanBudget budget = sampleBudget(7, 30, 50, 20, 30);
        StudentPreferences prefs = new StudentPreferences(
                TODAY.plusDays(7), 30, StudentPreferences.STUDY_PACE_SPRINT,
                List.of(StudentPreferences.FOCUS_WRONG_BOOK), StudentPreferences.REPORT_STYLE_CONCISE);

        BusinessDashboardView v2 = assembler.assembleStudentV2(
                snapshot, diagnostic, budget, prefs, 1, "", List.of());

        assertThat(v2.statusBadge().level()).isEqualTo(BusinessDashboardView.LEVEL_ATTENTION);
        assertThat(v2.statusBadge().label()).isEqualTo("冲刺查漏");
        assertThat(v2.statusBadge().headline()).contains("距考 7 天");

        // Exactly 5 cards in spec order
        assertThat(v2.metricCards()).extracting(BusinessDashboardView.MetricCard::key)
                .containsExactly("readiness", "average_score", "pass_rate", "wrong_count", "daily_plan");
        assertThat(cardByKey(v2, "readiness").value()).isEqualTo("查漏补缺");
        assertThat(cardByKey(v2, "average_score").value()).isEqualTo("84");
        assertThat(cardByKey(v2, "average_score").hint()).contains("18 秒").contains("92 分");
        assertThat(cardByKey(v2, "pass_rate").value()).isEqualTo("50");
        assertThat(cardByKey(v2, "pass_rate").hint()).contains("4 次");
        assertThat(cardByKey(v2, "wrong_count").value()).isEqualTo("23");
        assertThat(cardByKey(v2, "wrong_count").hint()).contains("顽固错题 6 题").contains("自标重点 3 题");
        assertThat(cardByKey(v2, "daily_plan").value()).isEqualTo("50");
        assertThat(cardByKey(v2, "daily_plan").hint()).contains("30 分钟").contains("距考 7 天");

        // Charts: line-trend FIRST with 90.0 reference line, then chapter & type horizontal bars
        assertThat(v2.chartSeries()).hasSize(3);
        BusinessDashboardView.ChartSeries trend = v2.chartSeries().get(0);
        assertThat(trend.type()).isEqualTo(BusinessDashboardView.CHART_LINE_TREND);
        assertThat(trend.title()).isEqualTo("近期模拟成绩走势");
        assertThat(trend.referenceValue()).isEqualTo(90.0);
        assertThat(trend.referenceLabel()).isEqualTo("及格线 90 分");
        assertThat(trend.items()).hasSize(4);
        assertThat(trend.items().get(0).label()).isEqualTo("12-10");
        assertThat(trend.items().get(0).tone()).isEqualTo(BusinessDashboardView.TONE_DANGER);
        assertThat(trend.items().get(3).tone()).isEqualTo(BusinessDashboardView.TONE_GOOD);
        assertThat(v2.chartSeries().get(1).title()).isEqualTo("薄弱章节错题分布");
        assertThat(v2.chartSeries().get(2).title()).isEqualTo("错题题型分布");

        // Highlights: high-risk overlap ("交通标志") ranked BEFORE higher-count non-overlap ("高速公路")
        assertThat(v2.highlights()).hasSize(3);
        assertThat(v2.highlights().get(0).title()).isEqualTo("交通标志");
        assertThat(v2.highlights().get(0).reason()).contains("8").contains("你已标记重点");
        assertThat(v2.highlights().get(0).actionRoute()).isNotNull();
        assertThat(v2.highlights().get(0).actionRoute().path()).isEqualTo("/app/wrong-book");
        assertThat(v2.highlights().get(0).actionRoute().query())
                .containsEntry("subject", "1")
                .containsEntry("chapter", "交通标志");
        assertThat(v2.highlights().get(0).actionRoute().label()).isEqualTo("去练该章错题");
        // Tie-breaker among non-overlap: stubborn count desc ("速度控制" has stubborn 4 vs "高速公路" stubborn 2)
        assertThat(v2.highlights().get(1).title()).isEqualTo("速度控制");
        assertThat(v2.highlights().get(2).title()).isEqualTo("高速公路");

        // Quick actions: smart-drill (count clamped to 30, focus chapter 交通标志) + simulation + exam-reg
        assertThat(v2.quickActions()).hasSize(3);
        assertThat(v2.quickActions().get(0).path()).isEqualTo("/app/mock-exam");
        assertThat(v2.quickActions().get(0).label()).isEqualTo("按今日方案 AI 靶向开练");
        assertThat(v2.quickActions().get(0).query())
                .containsEntry("subject", "1")
                .containsEntry("mode", "smart-drill")
                .containsEntry("count", "30")
                .containsEntry("chapter", "交通标志");
        assertThat(v2.quickActions().get(1).path()).isEqualTo("/app/mock-exam");
        assertThat(v2.quickActions().get(1).query())
                .containsEntry("subject", "1")
                .containsEntry("mode", "simulation");
        assertThat(v2.quickActions().get(2).path()).isEqualTo("/app/exam-reg");
        assertThat(v2.plainActions()).isNotEmpty().hasSizeLessThanOrEqualTo(3);

        // V1 assembleStudent remains 100% untouched (4 cards, no line-trend, no quickActions)
        BusinessDashboardView v1 = assembler.assembleStudent(snapshot, 1, "", List.of());
        assertThat(v1.metricCards()).extracting(BusinessDashboardView.MetricCard::key)
                .containsExactly("exam_count", "average_score", "pass_rate", "wrong_count");
        assertThat(v1.quickActions()).isEmpty();
        assertThat(v1.chartSeries()).noneMatch(c -> BusinessDashboardView.CHART_LINE_TREND.equals(c.type()));
    }

    @Test
    void assembleStudentV2OmitsTrendLineWhenFewerThanTwoPointsAndHandlesNoDataAndZeroWrong() {
        MockExamStatsTool.Stats onePointStats = new MockExamStatsTool.Stats(
                4, 1, 91.0, 91, 100.0, List.of(91), "数据不足",
                List.of(), List.of("文明驾驶"), List.of(),
                15, 1200, 91, 91, 1,
                List.of(new MockExamStatsTool.ExamPoint(TODAY.minusDays(1), 91, 50, 750)));
        WrongBookTool.Result zeroWrong = new WrongBookTool.Result(
                4, 0, 0, List.of(), Map.of(), Map.of(), 0, Map.of(), null);
        DeterministicFactSnapshot.StudentFactsSnapshot readySnapshot = new DeterministicFactSnapshot.StudentFactsSnapshot(
                new StudentProfileTool.Result(true, "科目四", "学员甲", 4, true, TODAY.minusDays(30), "阳光驾校", "王教练"),
                onePointStats, zeroWrong, List.of(), List.of(), false, false, AS_OF, 2,
                new StudentQuestionActionTool.Result(4, 0, 0, Map.of(), Map.of()),
                StudentProgressContextTool.Result.empty());
        StudentDiagnosticSummary readyDiag = new StudentDiagnosticSummary(
                StudentDiagnosticSummary.ReadinessLevel.EXAM_READY,
                StudentDiagnosticSummary.PaceDiagnosis.BALANCED,
                StudentDiagnosticSummary.TimePressure.LONG_TERM,
                null, "", null, List.of(), 0, 15, 20);
        StudentPlanBudget noExamBudget = sampleBudget(null, 30, 40, 10, 30);

        BusinessDashboardView readyView = assembler.assembleStudentV2(
                readySnapshot, readyDiag, noExamBudget, null, 4, "", List.of());

        assertThat(readyView.statusBadge().level()).isEqualTo(BusinessDashboardView.LEVEL_GOOD);
        assertThat(readyView.statusBadge().label()).isEqualTo("备考稳态");
        assertThat(readyView.chartSeries()).noneMatch(c -> BusinessDashboardView.CHART_LINE_TREND.equals(c.type()));
        assertThat(cardByKey(readyView, "daily_plan").hint()).contains("错题 10 + 专项 30");
        // No wrong questions & no upcoming exam -> only simulation quick action
        assertThat(readyView.quickActions()).singleElement().satisfies(a -> {
            assertThat(a.path()).isEqualTo("/app/mock-exam");
            assertThat(a.query()).containsEntry("subject", "4").containsEntry("mode", "simulation");
        });
        // Fallback highlight from examStats.weakChapters still gets safe /app/wrong-book route
        assertThat(readyView.highlights()).singleElement().satisfies(h -> {
            assertThat(h.title()).isEqualTo("文明驾驶");
            assertThat(h.actionRoute()).isNotNull();
            assertThat(h.actionRoute().path()).isEqualTo("/app/wrong-book");
            assertThat(h.actionRoute().query()).containsEntry("subject", "4").containsEntry("chapter", "文明驾驶");
        });

        // NO_DATA case
        MockExamStatsTool.Stats emptyStats = new MockExamStatsTool.Stats(
                1, 0, 0.0, null, 0.0, List.of(), "数据不足", List.of(), List.of(), List.of());
        DeterministicFactSnapshot.StudentFactsSnapshot noDataSnap = new DeterministicFactSnapshot.StudentFactsSnapshot(
                new StudentProfileTool.Result(true, "新手", "学员新", 1, false, null, "", ""),
                emptyStats,
                new WrongBookTool.Result(1, 0, 0, List.of(), Map.of(), Map.of()),
                List.of(), List.of(), false, true, AS_OF, 1, null, null);
        StudentDiagnosticSummary noDataDiag = new StudentDiagnosticSummary(
                StudentDiagnosticSummary.ReadinessLevel.NOT_STARTED,
                StudentDiagnosticSummary.PaceDiagnosis.INSUFFICIENT_DATA,
                StudentDiagnosticSummary.TimePressure.STANDARD,
                TODAY.plusDays(15), "PREFERENCES", 15, List.of(), 0, null, null);
        BusinessDashboardView noDataView = assembler.assembleStudentV2(
                noDataSnap, noDataDiag, sampleBudget(15, 20, 30, 0, 30), null, 1, "", List.of());
        assertThat(noDataView.statusBadge().level()).isEqualTo(BusinessDashboardView.LEVEL_NO_DATA);
        assertThat(noDataView.statusBadge().label()).isEqualTo("待开始模拟");
        assertThat(noDataView.statusBadge().headline()).contains("30 题");
        assertThat(noDataView.metricCards()).hasSize(5);
        assertThat(cardByKey(noDataView, "readiness").value()).isEqualTo("待开始模拟");
        assertThat(cardByKey(noDataView, "average_score").value()).isEqualTo("暂无");
        assertThat(cardByKey(noDataView, "pass_rate").value()).isEqualTo("暂无");
    }

    // ------------------------------------------------------------------
    // 3. L2 v2 pipeline wires assembleStudentV2 for NO_DATA, SSE preview & final
    // ------------------------------------------------------------------

    @Test
    void l2V2PipelineUsesAssembleStudentV2ForNoDataPreviewAndFinalDashboard() {
        // A. NO_DATA short-circuit emits v2 5-card dashboard
        DrivingAgentToolRegistry emptyTools = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, "新手", "学员新", 1, false, null, "", "")),
                drivingTool(MockExamStatsTool.NAME, ctx ->
                        new MockExamStatsTool.Stats(1, 0, 0.0, null, 0.0, List.of(), "数据不足",
                                List.of(), List.of(), List.of())),
                drivingTool(WrongBookTool.NAME, ctx ->
                        new WrongBookTool.Result(1, 0, 0, List.of(), Map.of(), Map.of())),
                drivingTool(DrivingKnowledgeTool.NAME, ctx ->
                        new DrivingKnowledgeTool.Result(List.of()))));
        AgentGraphExecutionService noDataSvc = buildV2Service(stubModel("{}"), emptyTools, null);
        AgentGraphExecutionService.Execution noDataExec = noDataSvc.executeSync(
                new SecurityUser(1002L, "stu1002", "", "STUDENT", null, true),
                AgentGraphRequest.forStudent("STUDY_PLAN", "", 30, 1, 3,
                        new StudentPreferences(LocalDate.now().plusDays(15), 30, "BALANCED", List.of(), "CONCISE")));
        assertThat(noDataExec.studentResponse().getDashboard().metricCards())
                .extracting(BusinessDashboardView.MetricCard::key)
                .containsExactly("readiness", "average_score", "pass_rate", "wrong_count", "daily_plan");

        // B. Normal v2 run pushes v2 preview via SSE AND attaches v2 final dashboard
        AgentRunEventHub hub = mock(AgentRunEventHub.class);
        DeterministicFactSnapshot.StudentFactsSnapshot snap = fullSnapshotWithTrend(true, 2);
        DrivingAgentToolRegistry fullTools = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx -> snap.profile()),
                drivingTool(MockExamStatsTool.NAME, ctx -> snap.examStats()),
                drivingTool(WrongBookTool.NAME, ctx -> snap.wrongBook()),
                drivingTool(StudentQuestionActionTool.NAME, ctx -> snap.questionActions()),
                drivingTool(StudentProgressContextTool.NAME, ctx -> snap.progressContext()),
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> new DrivingKnowledgeTool.Result(List.of()))));
        // Failing model forces deterministic fallback quickly, still verifying preview + final dashboard wiring
        ChatModel failingModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                throw new RuntimeException("forced fallback");
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("stub").build();
            }
        };
        AgentGraphExecutionService svc = buildV2Service(failingModel, fullTools, hub);
        AgentGraphExecutionService.Execution exec = svc.executeSync(
                new SecurityUser(1001L, "stu1001", "", "STUDENT", null, true),
                AgentGraphRequest.forStudent("STUDY_PLAN", "考前冲刺", 30, 1, 3,
                        new StudentPreferences(LocalDate.now().plusDays(7), 30, "SPRINT",
                                List.of("WRONG_BOOK"), "CONCISE")));

        ArgumentCaptor<BusinessDashboardView> previewCaptor = ArgumentCaptor.forClass(BusinessDashboardView.class);
        verify(hub).publishDashboardPreview(eq(701L), eq("STUDENT"), eq("student_driving_graph"), previewCaptor.capture());
        assertThat(previewCaptor.getValue().metricCards()).hasSize(5);
        assertThat(previewCaptor.getValue().chartSeries())
                .anyMatch(c -> BusinessDashboardView.CHART_LINE_TREND.equals(c.type()));

        BusinessDashboardView finalDash = exec.studentResponse().getDashboard();
        assertThat(finalDash.metricCards()).hasSize(5);
        assertThat(finalDash.quickActions()).isNotEmpty();
        assertThat(finalDash.highlights().get(0).actionRoute()).isNotNull();
        assertThat(finalDash.highlights().get(0).actionRoute().path()).isEqualTo("/app/wrong-book");
    }

    // ------------------------------------------------------------------
    // 4. WrongBookController chapter filtering (strictly scoped to current student)
    // ------------------------------------------------------------------

    @Test
    void wrongBookControllerFiltersByNormalizedChapterWithOrWithoutSubjectAndReturnsEmptyOnMiss() throws Exception {
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);

        SecurityUser student = new SecurityUser(521L, "student_521", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        BizWrongBook wb1 = wrongRow(1L, 521L, 101L);
        BizWrongBook wb2 = wrongRow(2L, 521L, 102L);
        BizWrongBook wb3 = wrongRow(3L, 521L, 103L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wb1, wb2, wb3));

        BizQuestion q1 = question(101L, 1, "交通标志", "禁令标志题");
        BizQuestion q2 = question(102L, 1, "高速路", "高速变道题");
        BizQuestion q3 = question(103L, 4, "高速行驶", "科目四高速题");
        when(questionMapper.selectList(any())).thenAnswer(invocation -> {
            Wrapper<BizQuestion> wrapper = invocation.getArgument(0);
            String seg = wrapper == null || wrapper.getSqlSegment() == null ? "" : wrapper.getSqlSegment();
            // On final detail fetch (no subject/chapter filter mock distinction needed), return matching rows
            return List.of(q1, q2, q3);
        });

        Page<BizWrongBook> pageResult = new Page<>(1, 10, 1);
        pageResult.setRecords(List.of(wb2));
        when(wrongBookMapper.selectPage(any(), any())).thenReturn(pageResult);

        WrongBookController controller = new WrongBookController(wrongBookMapper, questionMapper);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        // Match normalized alias: query "高速" matches DB chapter "高速路" within subject=1
        mvc.perform(get("/wrong-book")
                        .param("current", "1")
                        .param("size", "10")
                        .param("subject", "1")
                        .param("chapter", "高速"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].question.id").value(102));

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> pageWrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(wrongBookMapper).selectPage(any(), pageWrapperCaptor.capture());
        String wrongBookSql = pageWrapperCaptor.getValue().getSqlSegment();
        assertThat(wrongBookSql).contains("user_id").contains("question_id");
        assertThat(((AbstractWrapper<?, ?, ?>) pageWrapperCaptor.getValue()).getParamNameValuePairs().values())
                .contains(521L, 102L)
                .doesNotContain(101L, 103L);

        // Chapter filter without subject still filters across subjects for current student
        org.mockito.Mockito.clearInvocations(wrongBookMapper);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wb1, wb2, wb3));
        Page<BizWrongBook> noSubPage = new Page<>(1, 10, 1);
        noSubPage.setRecords(List.of(wb1));
        when(wrongBookMapper.selectPage(any(), any())).thenReturn(noSubPage);
        var noSubjectRes = controller.page(1, 10, null, "交通标志");
        assertThat(noSubjectRes.getCode()).isZero();
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> noSubjectCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(wrongBookMapper).selectPage(any(), noSubjectCaptor.capture());
        assertThat(noSubjectCaptor.getValue().getSqlSegment()).contains("user_id").contains("question_id");
        assertThat(((AbstractWrapper<?, ?, ?>) noSubjectCaptor.getValue()).getParamNameValuePairs().values())
                .contains(521L, 101L)
                .doesNotContain(102L, 103L);

        // Non-matching chapter returns empty page WITHOUT calling selectPage
        org.mockito.Mockito.clearInvocations(wrongBookMapper);
        mvc.perform(get("/wrong-book")
                        .param("current", "1")
                        .param("size", "10")
                        .param("subject", "1")
                        .param("chapter", "不存在的章节"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.records").isEmpty());
        verify(wrongBookMapper, org.mockito.Mockito.never()).selectPage(any(), any());

        // Dirty/unnormalizable chapter (e.g. "subject") returns empty page safely
        var dirtyRes = controller.page(1, 10, 1, "subject");
        assertThat(dirtyRes.getData().getTotal()).isZero();
        assertThat(dirtyRes.getData().getRecords()).isEmpty();

        // Invalid subject still rejected
        assertThatThrownBy(() -> controller.page(1, 10, 2, "交通标志"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("subject");
    }

    // ------------------------------------------------------------------
    // Fixtures & helpers
    // ------------------------------------------------------------------

    private DeterministicFactSnapshot.StudentFactsSnapshot fullSnapshotWithTrend(
            boolean withUpcomingExam, int stubCountHighway) {
        Map<String, Integer> chapters = new LinkedHashMap<>();
        chapters.put("高速公路", 10);
        chapters.put("交通标志", 8);
        chapters.put("速度控制", 5);
        Map<String, Integer> stubbornChapters = new LinkedHashMap<>();
        stubbornChapters.put("速度控制", 4);
        stubbornChapters.put("高速公路", stubCountHighway);
        Map<String, Integer> types = new LinkedHashMap<>();
        types.put("单选题", 15);
        types.put("判断题", 8);

        StudentProfileTool.Result profile = new StudentProfileTool.Result(
                true, "在读学员", "学员小明", 1, true, TODAY.minusDays(20), "阳光驾校", "张教练");
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 4, 84.0, 92, 50.0, List.of(76, 82, 86, 92), "上升",
                List.of(11L), List.of("交通标志", "高速公路"), List.of("单选题", "判断题"),
                18, 1500, 92, 76, 1,
                List.of(
                        new MockExamStatsTool.ExamPoint(LocalDate.of(2026, 12, 10), 76, 100, 1500),
                        new MockExamStatsTool.ExamPoint(LocalDate.of(2026, 12, 12), 82, 100, 1500),
                        new MockExamStatsTool.ExamPoint(LocalDate.of(2026, 12, 14), 86, 100, 1500),
                        new MockExamStatsTool.ExamPoint(LocalDate.of(2026, 12, 17), 92, 100, 1500)));
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(
                1, 23, 31, List.of(), chapters, types, 6, stubbornChapters, AS_OF.minusHours(2));
        StudentQuestionActionTool.Result actions = new StudentQuestionActionTool.Result(
                1, 5, 3, Map.of("交通标志", 3), Map.of("高速公路", 2));
        StudentProgressContextTool.Result progress = withUpcomingExam
                ? new StudentProgressContextTool.Result(
                        TODAY.plusDays(10), "APPROVED", "城东考场", 0, List.of(),
                        1, AS_OF.plusDays(2), 2, new BigDecimal("4"))
                : StudentProgressContextTool.Result.empty();
        return new DeterministicFactSnapshot.StudentFactsSnapshot(
                profile, stats, wrongBook, List.of(), List.of(), false, false, AS_OF, 2, actions, progress);
    }

    private static StudentPlanBudget sampleBudget(
            Integer daysToExam, int dailyMinutes, int dailyTotal, int wrongQuota, int targetedQuota) {
        return new StudentPlanBudget(
                dailyMinutes,
                daysToExam != null && daysToExam <= 7
                        ? StudentPreferences.STUDY_PACE_SPRINT : StudentPreferences.STUDY_PACE_BALANCED,
                daysToExam,
                dailyTotal,
                wrongQuota,
                targetedQuota,
                5,
                90,
                95,
                List.of(new StudentPlanBudget.PlanStage("阶段一", 1, 2, "清错题", "达标")));
    }

    private AgentGraphExecutionService buildV2Service(
            ChatModel model, DrivingAgentToolRegistry drivingTools, AgentRunEventHub eventHub) {
        AiAgentProperties properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);
        properties.getGraph().setToolDistillationEnabled(true);
        properties.getGraph().setStudentReportVersion(AiAgentProperties.Graph.STUDENT_REPORT_V2);

        AiAgentRunService runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(701L);

        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(owners.entrySet().stream()
                .map(e -> (RoleAgentTool) new RoleAgentTool() {
                    @Override
                    public String name() {
                        return e.getKey();
                    }

                    @Override
                    public RoleAgentType owner() {
                        return e.getValue();
                    }

                    @Override
                    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                        return new RoleAgentFactBundle(
                                context.analysisType(), List.of(), List.of(), List.of(), List.of(), AS_OF);
                    }
                })
                .toList());

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenReturn(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 2001L, "scope"));

        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        RagContextAssembler ragAssembler = new RagContextAssembler(aiRag, new RagProperties(), mock(RagSearchService.class));

        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml")),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                traced,
                new StudentAgentScopeResolver(),
                scopeResolver,
                new GraphToolCallbackFactory(drivingTools, roleTools, new ObjectMapper()),
                properties.getGraph());

        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                properties,
                new DeterministicFactCollector(properties, resultAssembler),
                new ConditionalKnowledgeSearchNode(),
                new ToolResultProjector(properties),
                new StructuredAuthorRenderer(new ObjectMapper(), verifier),
                assembler,
                resultAssembler,
                ragAssembler,
                (RagSearchService) null,
                verifier,
                new RoleAgentNarrativeTemplates(),
                eventHub);

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("l2Pipeline", l2Pipeline);
        bf.addBean("dashboardAssembler", assembler);
        bf.addBean("roleTools", roleTools);
        if (eventHub != null) {
            bf.addBean("eventHub", eventHub);
        }

        return new AgentGraphExecutionService(
                properties, registry, traced, new RoleAgentProfileRegistry(),
                scopeResolver, new StudentAgentScopeResolver(),
                drivingTools, new RoleAgentFactCollector(roleTools, resultAssembler),
                resultAssembler, ragAssembler, runService, null, null,
                bf.getBeanProvider(com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger.class),
                bf.getBeanProvider(L2GraphExecutionPipeline.class),
                bf.getBeanProvider(BusinessDashboardAssembler.class),
                bf.getBeanProvider(RoleAgentToolRegistry.class),
                bf.getBeanProvider(AgentRunEventHub.class));
    }

    private static ChatModel stubModel(String reply) {
        return new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("stub").build();
            }
        };
    }

    private static DrivingAgentTool drivingTool(String name, Function<DrivingAgentToolContext, Object> fn) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return fn.apply(context);
            }
        };
    }

    private static BizWrongBook wrongRow(Long id, Long userId, Long questionId) {
        BizWrongBook w = new BizWrongBook();
        w.setId(id);
        w.setUserId(userId);
        w.setQuestionId(questionId);
        w.setWrongTimes(2);
        return w;
    }

    private static BizQuestion question(Long id, Integer subject, String chapter, String title) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setChapter(chapter);
        q.setTitle(title);
        return q;
    }

    private static BusinessDashboardView.MetricCard cardByKey(BusinessDashboardView view, String key) {
        return view.metricCards().stream()
                .filter(card -> key.equals(card.key()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing metric card: " + key));
    }
}
