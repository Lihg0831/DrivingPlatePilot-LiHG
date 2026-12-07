package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02A FR-2A-02 / AC-2A-02:
 * Verifies aggregate deduplication, priority-based whole-category truncation, deterministic order,
 * ADMIN_DATA_QUALITY preservation, and ORDER BY before LIMIT in RoleAgentFactMapper SQL.
 */
class RoleAgentAggregateDedupeAndTruncationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 7, 10, 0, 0);

    @Test
    void duplicateAggregateRowsDoNotConsumeFiftyRowCapacity() {
        List<RoleAgentFactRows.AggregateRow> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            rows.add(new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 12L, NOW));
            rows.add(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8L, NOW));
        }
        rows.add(new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 5L, NOW));

        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(), List.of(), rows, List.of(), NOW);

        assertThat(bundle.aggregates()).hasSize(3);
        assertThat(bundle.caveats()).isEmpty();
    }

    @Test
    void priorityTruncationNeverDropsDataQualityRowsAndReportsOmittedCategoriesDeterministically() {
        List<RoleAgentFactRows.AggregateRow> batchA = new ArrayList<>();
        // 45 low-priority distribution rows across 3 categories (15 each)
        for (int i = 1; i <= 15; i++) {
            batchA.add(new RoleAgentFactRows.AggregateRow("misc_note_alpha", "item_" + i, (long) i, NOW));
            batchA.add(new RoleAgentFactRows.AggregateRow("misc_note_beta", "item_" + i, (long) i, NOW));
            batchA.add(new RoleAgentFactRows.AggregateRow("misc_note_gamma", "item_" + i, (long) i, NOW));
        }
        // 10 medium-priority distribution rows
        for (int i = 1; i <= 10; i++) {
            batchA.add(new RoleAgentFactRows.AggregateRow("enrollment_status", "STATUS_" + i, (long) i, NOW));
        }
        // 4 high-priority ADMIN_DATA_QUALITY rows added LAST (previously silently truncated!)
        List<RoleAgentFactRows.AggregateRow> batchB = List.of(
                new RoleAgentFactRows.AggregateRow("student_without_school", "MISSING", 3L, NOW),
                new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 7L, NOW),
                new RoleAgentFactRows.AggregateRow("stale_enrollment", "PENDING", 4L, NOW),
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 4L, NOW)
        );

        RoleAgentResultAssembler assembler = new RoleAgentResultAssembler();
        RoleAgentFactBundle mergedForward = assembler.merge(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchA.subList(0, 30), List.of(), NOW),
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchA.subList(30, 55), List.of(), NOW),
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchB, List.of(), NOW)
        ));

        // Reverse order must produce identical deterministic output
        List<RoleAgentFactBundle> reversedBundles = new ArrayList<>(List.of(
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchB, List.of(), NOW),
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchA.subList(30, 55), List.of(), NOW),
                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), batchA.subList(0, 30), List.of(), NOW)
        ));
        Collections.reverse(reversedBundles);
        RoleAgentFactBundle mergedAgain = assembler.merge(RoleAgentAnalysisType.OPERATIONS_PULSE, reversedBundles);

        assertThat(mergedForward.aggregates()).hasSizeLessThanOrEqualTo(RoleAgentFactBundle.MAX_AGGREGATE_ROWS);
        assertThat(mergedForward.aggregates()).isEqualTo(mergedAgain.aggregates());

        // All 4 ADMIN_DATA_QUALITY rows MUST survive truncation
        List<String> keptCategories = mergedForward.aggregates().stream()
                .map(RoleAgentFactRows.AggregateRow::category).distinct().toList();
        assertThat(keptCategories).contains(
                "student_without_school", "student_without_coach", "stale_enrollment", "stale_enrollment_total");

        // Caveat must name omitted categories and count
        assertThat(mergedForward.caveats())
                .anySatisfy(c -> assertThat(c).contains("misc_note_gamma").contains("省略类别"));
    }

    @Test
    void allUnionLimitAggregateQueriesHaveDeterministicOrderBy() {
        for (Method m : RoleAgentFactMapper.class.getDeclaredMethods()) {
            Select select = m.getAnnotation(Select.class);
            if (select == null) {
                continue;
            }
            String sql = String.join("\n", select.value()).toUpperCase();
            if (sql.contains("UNION") && sql.contains("LIMIT")) {
                int lastOrderBy = sql.lastIndexOf("ORDER BY");
                int lastLimit = sql.lastIndexOf("LIMIT");
                assertThat(lastOrderBy)
                        .as("Mapper method %s uses UNION ... LIMIT without a trailing ORDER BY", m.getName())
                        .isGreaterThan(0)
                        .isLessThan(lastLimit);
            }
        }
    }
}
