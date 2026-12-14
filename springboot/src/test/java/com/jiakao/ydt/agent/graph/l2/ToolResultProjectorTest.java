package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolResultProjectorTest {

    private AiAgentProperties properties;
    private ToolResultProjector projector;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.getGraph().setToolDistillationEnabled(true);
        projector = new ToolResultProjector(properties);
    }

    @Test
    void distillsStudentFactsStrippingNullsHtmlInternalTablesAndTruncatingLongSnippets() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 10, 10, 0);
        StudentProfileTool.Result profile = new StudentProfileTool.Result(
                true,
                "<div><b>在读学员</b>&nbsp;来自 sys_user 表，student_id 内部标识</div>",
                "学员小明");
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 6, 84.67, null, 59.25,
                List.of(78, 82, 84, 88, 90, 86), "上升",
                List.of(99001L, 99002L),
                List.of("高速公路", "交通信号"),
                List.of("单选题", "判断题"));
        WrongBookTool.Item item = new WrongBookTool.Item(
                88001L,
                "<p>驾驶机动车在<b>高速公路</b>行驶时，question_id=88001 应如何操作？</p>",
                "高速公路", 1, 4, now);
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(
                1, 24, 25, List.of(item),
                Map.of("高速公路", 19, "交通信号", 5),
                Map.of("单选题", 14, "判断题", 10));

        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        profile, stats, wrongBook, List.of(),
                        List.of("理论数据仅覆盖 biz_mock_exam 和 biz_wrong_book；模拟考试次数不等于全部刷题次数。"),
                        false, false, now, 2);

        String longSnippet = "<section>" + "高速公路安全车距与限速规则详解。".repeat(30) + "</section>";
        ConditionalKnowledgeSearchNode.Result ragResult = new ConditionalKnowledgeSearchNode.Result(
                true, "READY", "高速公路",
                List.of(new AiSource("doc-1", 88001L, 1, "高速公路", 0.91f)),
                List.of(longSnippet), "", false);

        ToolResultProjector.DistilledFacts distilled = projector.projectStudentFacts(snapshot, ragResult);

        assertThat(distilled.distilled()).isTrue();
        assertThat(distilled.truncated()).isTrue();
        assertThat(distilled.roleCode()).isEqualTo("STUDENT");
        assertThat(distilled.fields().values()).doesNotContainNull();
        assertThat(distilled.knowledgeSnippets()).hasSize(1);
        assertThat(distilled.knowledgeSnippets().get(0).truncated()).isTrue();
        assertThat(distilled.knowledgeSnippets().get(0).text()).doesNotContain("<section>", "</section>");

        String prompt = distilled.promptText();
        // HTML, null, internal table/column names, and internal DB question IDs must be stripped
        assertThat(prompt)
                .doesNotContain("<div>", "<b>", "<p>", "<section>", "&nbsp;")
                .doesNotContain("biz_mock_exam", "biz_wrong_book", "sys_user", "student_id", "question_id")
                .doesNotContain("99001", "99002", "88001")
                .doesNotContain("null");

        // Verbatim numbers must NEVER be rounded or recalculated
        assertThat(prompt)
                .contains("84.67")
                .contains("59.25")
                .contains("24")
                .contains("25")
                .contains("19")
                .contains("高速公路");
    }

    @Test
    void distillsRoleFactsPreservingVerbatimNumbersEntityNamesAndStatuses() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 10, 10, 0);
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        5001L, "学员张三", 1, now, null, "SUBJECT2", 76, "FAILED", true, now)),
                List.of(new RoleAgentFactRows.CoachLoadRow(
                        6001L, "教练李四", 18, 4, 22, now)),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "enrollment_approval_rate", "43.75%", 35, now)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        5001L, "学员张三", 1, 7, new BigDecimal("84.67"), 76,
                        new BigDecimal("59.25"), 19, now, now)),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        6001L, "教练李四", 12, new BigDecimal("4.85"), new BigDecimal("4.75"), now)),
                List.of("数据来源于 biz_mock_exam 与 sys_user 统计"),
                now);

        ToolResultProjector.DistilledFacts distilled = projector.projectRoleFacts("COACH", bundle, null);

        assertThat(distilled.distilled()).isTrue();
        assertThat(distilled.roleCode()).isEqualTo("COACH");
        assertThat(distilled.fields().values()).doesNotContainNull();

        String prompt = distilled.promptText();
        // Exact numbers, names, statuses preserved verbatim
        assertThat(prompt)
                .contains("学员张三")
                .contains("教练李四")
                .contains("FAILED")
                .contains("84.67")
                .contains("59.25")
                .contains("43.75%")
                .contains("35")
                .contains("4.85")
                .contains("4.75")
                .contains("76");

        // Internal DB IDs and table names stripped
        assertThat(prompt)
                .doesNotContain("5001", "6001")
                .doesNotContain("biz_mock_exam", "sys_user")
                .doesNotContain("null");
    }

    @Test
    void sanitizesGenericMapStrippingDebugInternalAndNullFields() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("studentName", "学员王五");
        raw.put("averageScore", new BigDecimal("84.67"));
        raw.put("passRate", new BigDecimal("59.25"));
        raw.put("nullField", null);
        raw.put("debugInfo", "heap=128MB");
        raw.put("traceId", "trace-xyz");
        raw.put("rawSql", "SELECT * FROM biz_mock_exam");
        raw.put("student_id", 12345L);
        raw.put("biz_mock_exam", "table_meta");
        raw.put("htmlNote", "<p>重点复习 <em>交通标志</em></p>");
        raw.put("longText", "重复说明文字。".repeat(80));

        ToolResultProjector.DistilledMapResult projected = projector.projectMap(raw, true);

        assertThat(projected.fields())
                .containsKeys("studentName", "averageScore", "passRate", "htmlNote", "longText")
                .doesNotContainKeys("nullField", "debugInfo", "traceId", "rawSql", "student_id", "biz_mock_exam");
        assertThat(projected.fields().get("averageScore")).isEqualTo("84.67");
        assertThat(projected.fields().get("passRate")).isEqualTo("59.25");
        assertThat(String.valueOf(projected.fields().get("htmlNote")))
                .contains("交通标志")
                .doesNotContain("<p>", "<em>");
        assertThat(projected.truncated()).isTrue();
    }

    @Test
    void respectsToolDistillationEnabledFalseWhileStillRedactingSecretsAndSql() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 10, 10, 0);
        String longSafeText = "驾考安全文明驾驶复习要点。".repeat(25);
        StudentProfileTool.Result profile = new StudentProfileTool.Result(
                true,
                longSafeText + " 手机 13800138000 SELECT * FROM sys_user WHERE id=1",
                "学员测试");
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 2, 84.67, 88, 59.25, List.of(81, 88), "上升",
                List.of(), List.of("高速公路"), List.of("单选题"));
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        profile, stats, null, List.of(), List.of(), false, false, now, 1);

        ToolResultProjector.DistilledFacts unDistilled =
                projector.projectStudentFacts(snapshot, null, false);

        assertThat(unDistilled.distilled()).isFalse();
        assertThat(unDistilled.truncated()).isFalse();
        assertThat(unDistilled.promptText())
                .contains("84.67")
                .contains("59.25")
                .doesNotContain("13800138000")
                .doesNotContain("SELECT * FROM sys_user")
                .contains("[已隐藏]");
    }

    @Test
    void stripsRedundantDatabaseTrailingZerosWithoutRoundingNonZeroPrecision() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 10, 10, 0);
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                1L, "刘宇航", 1, 2, new BigDecimal("30.0000"), 30,
                                new BigDecimal("0.000000"), 7, now, now),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                2L, "伍颖", 1, 5, new BigDecimal("85.6000"), 91,
                                new BigDecimal("40.000000"), 46, now, now),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                3L, "余佳", 4, 3, new BigDecimal("84.0000"), 84,
                                new BigDecimal("33.333333"), 34, now, now)),
                List.of(),
                List.of(),
                now);

        ToolResultProjector.DistilledFacts distilled = projector.projectRoleFacts("COACH", bundle, null);
        String prompt = distilled.promptText();

        assertThat(prompt)
                .contains("averageScore=30")
                .contains("passRate=0")
                .contains("averageScore=85.6")
                .contains("passRate=40")
                .contains("averageScore=84")
                .contains("passRate=33.333333")
                .doesNotContain("0.000000")
                .doesNotContain("40.000000")
                .doesNotContain("30.0000")
                .doesNotContain("85.6000");
    }
}
