package com.jiakao.ydt.agent.dashboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-04 FR-04-10 / §13.3 / AC-04-12:
 * Verifies deterministic server-side BusinessDashboardView assembly for all 4 roles,
 * NO_DATA / degraded handling, zero PII on ADMIN, and backward-compatible JSON deserialization
 * of historical rows lacking {@code dashboard}.
 */
class BusinessDashboardAssemblerTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 10, 10, 0, 0);

    private final BusinessDashboardAssembler assembler = new BusinessDashboardAssembler();

    @Test
    void studentDashboardUsesVerbatimServerNumbersAndHorizontalBarChart() {
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 5, 84.5, 86, 40.0,
                List.of(78, 82, 85, 91, 86), "上升",
                List.of(101L, 102L),
                List.of("高速公路", "交通标志"),
                List.of("单选题", "判断题"));

        Map<String, Integer> chapters = new LinkedHashMap<>();
        chapters.put("高速公路", 19);
        chapters.put("交通标志", 11);
        chapters.put("道路交通安全法律", 6);
        Map<String, Integer> types = new LinkedHashMap<>();
        types.put("单选题", 24);
        types.put("判断题", 12);
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(1, 36, 48, List.of(), chapters, types);

        BusinessDashboardView view = assembler.assembleStudent(
                stats, wrongBook, false, 1,
                "科目一平均分84.5分，优先攻克高速公路与交通标志错题",
                List.of(
                        "先复练「高速公路」19道错题，再复盘错因",
                        "重点复练单选题24道错题",
                        "核对交通标志11道错题并记录易混点",
                        "第四条超出3条上限应被截断"));

        assertThat(view.statusBadge().level()).isEqualTo("WARNING");
        assertThat(view.statusBadge().headline()).contains("84.5");

        assertThat(view.metricCards()).hasSize(4);
        assertThat(cardByKey(view, "exam_count").value()).isEqualTo("5");
        assertThat(cardByKey(view, "average_score").value()).isEqualTo("84.5");
        assertThat(cardByKey(view, "pass_rate").value()).isEqualTo("40");
        assertThat(cardByKey(view, "wrong_count").value()).isEqualTo("36");

        assertThat(view.chartSeries()).isNotEmpty();
        BusinessDashboardView.ChartSeries chapterChart = view.chartSeries().get(0);
        assertThat(chapterChart.type()).isEqualTo("horizontal-bar");
        assertThat(chapterChart.title()).isEqualTo("薄弱章节错题分布");
        assertThat(chapterChart.items()).hasSize(3);
        assertThat(chapterChart.items().get(0).label()).isEqualTo("高速公路");
        assertThat(chapterChart.items().get(0).value().intValue()).isEqualTo(19);
        assertThat(chapterChart.items().get(1).label()).isEqualTo("交通标志");
        assertThat(chapterChart.items().get(1).value().intValue()).isEqualTo(11);

        assertThat(view.highlights()).isNotEmpty();
        assertThat(view.highlights().get(0).title()).isEqualTo("高速公路");
        assertThat(view.highlights().get(0).level()).isEqualTo("HIGH");

        assertThat(view.plainActions()).hasSize(3);
    }

    @Test
    void studentNoDataShowsZanWuInsteadOfFabricatedZeroAverages() {
        MockExamStatsTool.Stats emptyStats = new MockExamStatsTool.Stats(
                1, 0, 0.0, null, 0.0, List.of(), "数据不足",
                List.of(), List.of(), List.of());
        WrongBookTool.Result emptyWrongBook = new WrongBookTool.Result(
                1, 0, 0, List.of(), Map.of(), Map.of());

        BusinessDashboardView view = assembler.assembleStudent(
                emptyStats, emptyWrongBook, false, 1, "", List.of());

        assertThat(view.statusBadge().level()).isEqualTo("NO_DATA");
        assertThat(cardByKey(view, "exam_count").value()).isEqualTo("0");
        assertThat(cardByKey(view, "average_score").value()).isEqualTo("暂无");
        assertThat(cardByKey(view, "pass_rate").value()).isEqualTo("暂无");
        assertThat(cardByKey(view, "wrong_count").value()).isEqualTo("0");
        assertThat(view.chartSeries()).isEmpty();
        assertThat(view.plainActions()).isNotEmpty().hasSizeLessThanOrEqualTo(3);
    }

    @Test
    void studentDashboardRoundsRepeatingDecimalsToTwoDecimalPlaces() {
        MockExamStatsTool.Stats repeatingStats = new MockExamStatsTool.Stats(
                1, 7, 86.57142857142857, 96, 42.857142857142854,
                List.of(82, 84, 80, 88, 92, 84, 96), "上升",
                List.of(), List.of(), List.of());
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(
                1, 45, 50, List.of(), Map.of("安全法", 25), Map.of("单选题", 30));

        BusinessDashboardView v1View = assembler.assembleStudent(
                repeatingStats, wrongBook, false, 1, "", List.of());
        assertThat(cardByKey(v1View, "average_score").value()).isEqualTo("86.57");
        assertThat(cardByKey(v1View, "pass_rate").value()).isEqualTo("42.86");
    }

    @Test
    void coachDashboardProducesRiskSegmentBarAndSeveritySortedHighlights() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(
                        new RoleAgentFactRows.CoachStudentRiskRow(
                                1L, "学员王强", 2, AS_OF.minusDays(2), LocalDate.of(2026, 12, 8),
                                "SUBJECT2", 94, "PASSED", true, AS_OF),
                        new RoleAgentFactRows.CoachStudentRiskRow(
                                2L, "学员李敏", 1, AS_OF.minusDays(15), LocalDate.of(2026, 11, 20),
                                "SUBJECT2", 56, "FAILED", true, AS_OF),
                        new RoleAgentFactRows.CoachStudentRiskRow(
                                3L, "学员赵磊", 2, AS_OF.minusDays(5), LocalDate.of(2026, 12, 5),
                                "SUBJECT2", 82, "PENDING", true, AS_OF)),
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                2L, "学员李敏", 1, 4, new BigDecimal("58.5"), 56,
                                new BigDecimal("25.0"), 18, AS_OF, AS_OF)),
                List.of(),
                List.of(),
                AS_OF);

        BusinessDashboardView view = assembler.assembleRole(
                RoleAgentType.COACH_TEACHING, RoleAgentAnalysisType.TEACHING_PLAN,
                bundle, null, "", List.of());

        assertThat(view.statusBadge().level()).isEqualTo("WARNING");
        assertThat(cardByKey(view, "student_total").value()).isEqualTo("3");
        assertThat(cardByKey(view, "high_risk").value()).isEqualTo("1");
        assertThat(cardByKey(view, "medium_risk").value()).isEqualTo("1");

        BusinessDashboardView.ChartSeries riskChart = view.chartSeries().stream()
                .filter(s -> "risk-segment".equals(s.type()))
                .findFirst()
                .orElseThrow();
        assertThat(riskChart.title()).isEqualTo("学员风险分布");
        assertThat(riskChart.items()).hasSize(3);
        assertThat(riskChart.items().get(0).tone()).isEqualTo("danger");
        assertThat(riskChart.items().get(0).value().intValue()).isEqualTo(1);
        assertThat(riskChart.items().get(1).tone()).isEqualTo("warning");
        assertThat(riskChart.items().get(1).value().intValue()).isEqualTo(1);
        assertThat(riskChart.items().get(2).tone()).isEqualTo("good");
        assertThat(riskChart.items().get(2).value().intValue()).isEqualTo(1);

        // Highlights sorted HIGH -> MEDIUM -> LOW
        assertThat(view.highlights()).hasSize(3);
        assertThat(view.highlights().get(0).title()).isEqualTo("学员李敏");
        assertThat(view.highlights().get(0).level()).isEqualTo("HIGH");
        assertThat(view.highlights().get(0).levelLabel()).isEqualTo("重点关注");
        assertThat(view.highlights().get(1).title()).isEqualTo("学员赵磊");
        assertThat(view.highlights().get(1).level()).isEqualTo("MEDIUM");
        assertThat(view.highlights().get(2).title()).isEqualTo("学员王强");
        assertThat(view.highlights().get(2).level()).isEqualTo("LOW");
    }

    @Test
    void schoolDashboardAssemblesLoadReviewsAndEnrollmentChartsFromFacts() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachLoadRow(10L, "教练陈明", 14, 12, 20, AS_OF),
                        new RoleAgentFactRows.CoachLoadRow(11L, "教练刘洋", 5, 3, 8, AS_OF)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 12, AS_OF)),
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachReviewRow(10L, "教练陈明", 8, new BigDecimal("4.6"),
                                new BigDecimal("3.8"), AS_OF)),
                List.of(),
                AS_OF);

        BusinessDashboardView view = assembler.assembleRole(
                RoleAgentType.SCHOOL_OPERATION, RoleAgentAnalysisType.OPERATIONS_PULSE,
                bundle, null, "", List.of());

        assertThat(view.statusBadge().level()).isIn("WARNING", "ATTENTION");
        assertThat(view.metricCards()).hasSizeBetween(3, 4);
        assertThat(view.chartSeries()).isNotEmpty();
        assertThat(view.chartSeries()).allSatisfy(series -> assertThat(series.type()).isEqualTo("horizontal-bar"));
        assertThat(view.highlights()).isNotEmpty();
        assertThat(view.highlights().get(0).title()).contains("教练陈明");
    }

    @Test
    void adminDashboardStrictlyUsesAggregatesWithZeroPiiAndRedactsSensitiveText() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                // Even if caller mistakenly passed person rows, ADMIN MUST ignore them
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        1L, "绝密学员13800138000", 1, null, null, null, 50, "FAILED", false, AS_OF)),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30, AS_OF),
                        new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 9, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_request_status", "FAILED", 4, AS_OF)),
                List.of(),
                List.of(),
                List.of(),
                AS_OF);

        BusinessDashboardView view = assembler.assembleRole(
                RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.PLATFORM_PULSE,
                bundle, null,
                "平台存在异常，联系电话13800138000需脱敏",
                List.of("复核待处理报名并排查13800138000"));

        assertThat(view.statusBadge().headline()).doesNotContain("13800138000");
        assertThat(view.plainActions().get(0)).doesNotContain("13800138000");
        assertThat(view.metricCards()).hasSizeBetween(3, 4);
        assertThat(view.chartSeries()).isNotEmpty();
        assertThat(view.highlights()).noneMatch(h -> h.title().contains("绝密学员"));
    }

    @Test
    void roleNoDataReturnsCleanNoDataDashboard() {
        RoleAgentFactBundle empty = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), AS_OF);

        BusinessDashboardView view = assembler.assembleRole(
                RoleAgentType.COACH_TEACHING, RoleAgentAnalysisType.TEACHING_PLAN,
                empty, null, "", List.of());

        assertThat(view.statusBadge().level()).isEqualTo("NO_DATA");
        assertThat(view.chartSeries()).isEmpty();
        assertThat(view.highlights()).isEmpty();
        assertThat(view.plainActions()).isNotEmpty();
    }

    @Test
    void legacyJsonWithoutDashboardDeserializesCleanlyOnBothResponseDtos() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

        String oldStudentJson = """
                {
                  "runId": 101,
                  "subject": 1,
                  "advice": "先复习交通标志",
                  "delivery": "## 每日题量\\n模拟2次",
                  "degraded": false,
                  "baseline": false,
                  "examCount": 2,
                  "averageScore": 86.0,
                  "latestScore": 88,
                  "passRate": 50.0,
                  "wrongQuestionCount": 3,
                  "totalWrongTimes": 4
                }
                """;
        DrivingAgentResponse studentResp = mapper.readValue(oldStudentJson, DrivingAgentResponse.class);
        assertThat(studentResp.getRunId()).isEqualTo(101L);
        assertThat(studentResp.getDashboard()).isNull();

        String oldRoleJson = """
                {
                  "runId": 202,
                  "agentType": "COACH_TEACHING",
                  "analysisType": "TEACHING_PLAN",
                  "resultState": "ANALYZED",
                  "degraded": false,
                  "scopeLabel": "本人名下学员",
                  "summary": "1项分析事项需要优先关注",
                  "priorities": [],
                  "recommendations": [],
                  "actions": [],
                  "dataCaveats": [],
                  "sources": [],
                  "steps": [],
                  "warnings": [],
                  "delivery": "## 本期教学重点\\n内容。"
                }
                """;
        RoleAgentAnalysisResponse roleResp = mapper.readValue(oldRoleJson, RoleAgentAnalysisResponse.class);
        assertThat(roleResp.runId()).isEqualTo(202L);
        assertThat(roleResp.dashboard()).isNull();

        // Round-trip WITH dashboard present
        BusinessDashboardView dashboard = assembler.assembleStudent(
                new MockExamStatsTool.Stats(1, 2, 86.0, 88, 50.0, List.of(84, 88), "上升",
                        List.of(), List.of("交通标志"), List.of("单选题")),
                new WrongBookTool.Result(1, 3, 4, List.of(), Map.of("交通标志", 3), Map.of("单选题", 3)),
                false, 1, "平均分86分，优先巩固交通标志", List.of("先复练交通标志3道错题"));
        studentResp.attachDashboard(dashboard);
        String roundTripStudentJson = mapper.writeValueAsString(studentResp);
        DrivingAgentResponse restoredStudent = mapper.readValue(roundTripStudentJson, DrivingAgentResponse.class);
        assertThat(restoredStudent.getDashboard()).isNotNull();
        assertThat(restoredStudent.getDashboard().statusBadge().headline()).contains("86");

        RoleAgentAnalysisResponse roleWithDash = roleResp.withDashboard(dashboard);
        String roundTripRoleJson = mapper.writeValueAsString(roleWithDash);
        RoleAgentAnalysisResponse restoredRole = mapper.readValue(roundTripRoleJson, RoleAgentAnalysisResponse.class);
        assertThat(restoredRole.dashboard()).isNotNull();
        assertThat(restoredRole.dashboard().metricCards()).hasSize(4);
    }

    private static BusinessDashboardView.MetricCard cardByKey(BusinessDashboardView view, String key) {
        return view.metricCards().stream()
                .filter(card -> key.equals(card.key()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing metric card: " + key));
    }
}
