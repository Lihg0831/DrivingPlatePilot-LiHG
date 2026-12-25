package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticEngine;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.student.StudentPlanBudgetCalculator;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3 (AC-FG-01 / AC-FG-02):
 * 验证统一 FactCatalog（上限 24 条且永不截断 HIGH 项、纯中文无 Map.toString 倾倒）、
 * 四角色 FactCatalogBuilders 及 FactGroundedPromptFactory 稳定缓存前缀。
 */
class FactCatalogAndPromptFactoryTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = TODAY.atTime(19, 43);

    private final AdminGovernanceMonitorEngine adminEngine = new AdminGovernanceMonitorEngine();
    private final FactGroundedPromptFactory promptFactory = new FactGroundedPromptFactory();

    @Test
    void catalogBoundsTo24EntriesWhileNeverDroppingHighSeverityItems() {
        List<FactEntry> raw = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            raw.add(new FactEntry("", "常规指标", null, "常规项" + i, i + " 条", BusinessDashboardView.HIGHLIGHT_LOW, ""));
        }
        for (int i = 1; i <= 5; i++) {
            raw.add(new FactEntry("", "高危预警", null, "高危项" + i, (i * 10) + " 条", BusinessDashboardView.HIGHLIGHT_HIGH, "高优先"));
        }

        FactCatalog catalog = FactCatalog.of("ADMIN", "平台运营总览", 90, AS_OF, raw, Set.of(), Set.of("90"));

        assertThat(catalog.entries()).hasSize(FactCatalog.MAX_ENTRIES);
        assertThat(catalog.entries().stream().limit(5).map(FactEntry::label))
                .containsExactly("高危项1", "高危项2", "高危项3", "高危项4", "高危项5");
        assertThat(catalog.entries().get(0).factId()).isEqualTo("F1");
        assertThat(catalog.byId()).containsKeys("F1", "F5", "F24");
        assertThat(catalog.promptBlock())
                .contains("[F1]", "高危项1", "10 条")
                .doesNotContain("displayLabel=", "biz_", "sys_");
    }

    @Test
    void allFourRoleCatalogBuildersEmitCleanChineseFactsAndStablePrompts() {
        // 1. ADMIN
        RoleAgentFactBundle adminBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 21, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "BOOKED", 6, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "CANCELLED", 40, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "COMPLETED", 152, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_enrollment", "APPROVED", 9, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_threshold_days", "90", 90, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);
        AdminGovernanceReport adminReport = adminEngine.evaluate(RoleAgentAnalysisType.PLATFORM_PULSE, adminBundle, 90);
        FactCatalog adminCatalog = FactCatalogBuilders.forAdmin(
                RoleAgentAnalysisType.PLATFORM_PULSE, adminBundle, adminReport, "重点关注滞留报名");

        assertThat(adminCatalog.promptBlock())
                .contains("[F1]", "长期未更新报名", "198", "20.2%")
                .doesNotContain("displayLabel=", "enrollment_status", "biz_");
        assertThat(adminCatalog.allowedNumbers()).contains("8", "80", "21", "198", "20.2", "9", "90");

        StablePrefixPromptBuilder.StablePrefixPrompt adminPrompt1 = promptFactory.buildPrompt(
                adminCatalog, "重点关注滞留报名", "平台聚合数据（不含个人明细）", List.of(), "");
        StablePrefixPromptBuilder.StablePrefixPrompt adminPrompt2 = promptFactory.buildPrompt(
                adminCatalog, "关注预约取消率", "平台聚合数据（不含个人明细）", List.of(), "");
        assertThat(adminPrompt1.prefixHash()).isEqualTo(adminPrompt2.prefixHash());
        assertThat(adminPrompt1.staticSystemPrefix())
                .contains("\"factIds\"", "\"insights\"", "\"focusAnswer\"")
                .doesNotContain("## 治理结论", "不要输出 JSON");

        // 2. STUDENT
        DeterministicFactSnapshot.StudentFactsSnapshot studentSnap = new DeterministicFactSnapshot.StudentFactsSnapshot(
                new StudentProfileTool.Result(true, "档案可用", "学员小明", 1, true, TODAY.minusDays(20), "星辰驾校", "张教练"),
                new MockExamStatsTool.Stats(1, 5, 84.0, 86, 40.0, List.of(78, 86), "上升",
                        List.of(11L), List.of("高速公路"), List.of("单选题")),
                new WrongBookTool.Result(1, 10, 14, List.of(), Map.of("高速公路", 10), Map.of("单选题", 10)),
                List.of(), List.of(), false, false, AS_OF, 2,
                new StudentQuestionActionTool.Result(1, 2, 1, Map.of("高速公路", 2), Map.of("高速公路", 1)),
                new StudentProgressContextTool.Result(TODAY.plusDays(10), "APPROVED", "城东考场", 0, List.of(),
                        1, AS_OF.plusDays(2), 2, new BigDecimal("4")));
        StudentPreferences prefs = new StudentPreferences(TODAY.plusDays(10), 45, "STEADY", List.of("WEAK_CHAPTERS"), "DETAILED");
        StudentDiagnosticSummary diag = new StudentDiagnosticEngine().diagnose(1, studentSnap, prefs, TODAY);
        StudentPlanBudget budget = new StudentPlanBudgetCalculator().calculate(1, studentSnap, diag, prefs);
        FactCatalog stuCatalog = FactCatalogBuilders.forStudent(
                1, studentSnap, diag, budget, prefs, "10天冲刺科目一", ConditionalKnowledgeSearchNode.Result.skipped("test"));
        assertThat(stuCatalog.promptBlock()).contains("[F1]", "高速公路", "84");
        assertThat(stuCatalog.allowedNumbers()).contains("84", "45", "10");

        // 3. COACH
        CoachStudentDetailFacts.StudentPortrait stuA = new CoachStudentDetailFacts.StudentPortrait(
                101L, 1001L, "学员林明", 2, TODAY.minusDays(45),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, AS_OF.minusDays(20)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null, 1, 2.5, 1, 0, 5, 10.5, 82.5, TODAY.minusDays(5), 1, AS_OF.plusDays(1), 5);
        CoachStudentDetailFacts.Snapshot coachSnap = new CoachStudentDetailFacts.Snapshot(1L, 10L, 100L, 30, AS_OF, List.of(stuA));
        CoachStudentMonitorEngine.MonitorReport coachReport = new CoachStudentMonitorEngine()
                .evaluate(coachSnap, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, TODAY);
        FactCatalog coachCatalog = FactCatalogBuilders.forCoach(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachSnap, coachReport, "", ConditionalKnowledgeSearchNode.Result.skipped("test"));
        assertThat(coachCatalog.promptBlock()).contains("学员林明");
        assertThat(coachCatalog.knownEntityNames()).contains("学员林明");

        // 4. SCHOOL
        SchoolCoachQualityFacts.CoachPortrait coach1 = new SchoolCoachQualityFacts.CoachPortrait(
                10L, 100L, "教练王强", "科目二",
                4, 3.2, 3.0, 2, List.of("排队等候时间较长"),
                5, 4, 1, 0, 4, 8.0, 2,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 1)),
                6, 2, 33.3, 10, 82.0, 60.0);
        SchoolCoachQualityFacts.Snapshot schoolSnap = new SchoolCoachQualityFacts.Snapshot(
                1L, 365, AS_OF, List.of(coach1), 1, Map.of("APPROVED", 12, "PENDING", 1));
        SchoolCoachMonitorEngine.MonitorReport schoolReport = new SchoolCoachMonitorEngine()
                .evaluate(schoolSnap, RoleAgentAnalysisType.OPERATIONS_PULSE);
        FactCatalog schoolCatalog = FactCatalogBuilders.forSchool(
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolSnap, schoolReport, "");
        assertThat(schoolCatalog.promptBlock()).contains("教练王强", "3.0");
        assertThat(schoolCatalog.knownEntityNames()).contains("教练王强");
    }
}
