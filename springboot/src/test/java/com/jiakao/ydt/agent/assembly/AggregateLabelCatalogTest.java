package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 FR-06-07 / M4:
 * 聚合类别/状态标签单一权威字典（{@link AggregateLabelCatalog}）的行为与完备性测试。
 */
class AggregateLabelCatalogTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 13, 10, 0);

    @Test
    void whitelistedCategoriesAndValuesAreCompleteAndConsistent() {
        assertThat(AggregateLabelCatalog.aggregateValueLabels()).doesNotContainKey("REJECTED");
        assertThat(AggregateLabelCatalog.examStatusCategoryKeys())
                .contains("exam_status", "latestexamstatus");

        for (String category : AggregateLabelCatalog.safeAggregateCategories()) {
            String label = AggregateLabelCatalog.displayCategory(category);
            assertThat(label).isNotBlank();
            assertThat(label).matches(".*[\\p{IsHan}].*");
        }

        for (var entry : AggregateLabelCatalog.aggregateValueLabels().entrySet()) {
            assertThat(entry.getValue()).isNotBlank();
            assertThat(entry.getValue()).matches(".*[\\p{IsHan}].*");
        }
    }

    @Test
    void rejectedValueLabelDependsOnCategory() {
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("exam_status", "REJECTED", 2L, AS_OF)))
                .isEqualTo("考试状态：未通过");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 5L, AS_OF)))
                .isEqualTo("报名状态：已拒绝");
        assertThat(AggregateLabelCatalog.displayStatusValue("REJECTED"))
                .isEqualTo("未通过");
    }

    @Test
    void unknownCategoryAndPiiValueAreSafelyRedactedToWhitelistFallback() {
        assertThat(AggregateLabelCatalog.safeCategory("custom_unknown")).isEqualTo("聚合事项");
        assertThat(AggregateLabelCatalog.safeValue("13800138000")).isEqualTo("异常状态");
        assertThat(AggregateLabelCatalog.safeValue("43.75%")).isEqualTo("43.75%");
    }

    @Test
    void schoolAppointmentAndCoachAssignmentAggregatesHaveChineseLabels() {
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("appointment_status", "BOOKED", 8L, AS_OF)))
                .isEqualTo("预约状态：已预约");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("appointment_status", "CHECKED_IN", 3L, AS_OF)))
                .isEqualTo("预约状态：已签到");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("coach_with_students", "assigned", 5L, AS_OF)))
                .isEqualTo("已带教教练：已分配");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("coach_without_students", "unassigned", 2L, AS_OF)))
                .isEqualTo("待分配学员教练：未分配");
    }
}
