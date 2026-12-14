package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 FR-06-02 / AC-06-02:
 * 单一事实门禁与覆盖统计（{@link FactGate}）的行为测试。
 */
class FactGateTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 13, 10, 0);

    @Test
    void adminHasNoUsableFactsDependsStrictlyOnAggregates() {
        AgentScope adminScope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合");
        RoleAgentFactBundle onlyPersonRow = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 1, null, null, "SUBJECT1", 50, "FAILED", false, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        assertThat(FactGate.hasNoUsableFacts(adminScope, onlyPersonRow)).isTrue();

        RoleAgentFactBundle withAgg = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 5L, AS_OF)),
                List.of(), AS_OF);
        assertThat(FactGate.hasNoUsableFacts(adminScope, withAgg)).isFalse();
    }

    @Test
    void coachAndSchoolHaveNoUsableFactsOnlyWhenBundleIsEmpty() {
        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 10L, "名下学员");
        RoleAgentFactBundle empty = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(), List.of(), List.of(), List.of(), AS_OF);
        assertThat(FactGate.hasNoUsableFacts(coachScope, empty)).isTrue();

        RoleAgentFactBundle withTheory = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        1L, "学员甲", 1, 2, new BigDecimal("80"), 80, new BigDecimal("100"), 0, AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);
        assertThat(FactGate.hasNoUsableFacts(coachScope, withTheory)).isFalse();
        assertThat(FactGate.hasNoUsableFacts(coachScope, null)).isTrue();
    }

    @Test
    void studentSnapshotHasNoUsableFactsChecksHistoryAndWrongBook() {
        MockExamStatsTool.Stats noHistory = new MockExamStatsTool.Stats(
                1, 0, 0.0, null, 0.0, List.of(), "数据不足", List.of(), List.of(), List.of());
        WrongBookTool.Result emptyWrongBook = new WrongBookTool.Result(1, 0, 0, List.of(), Map.of(), Map.of());

        DeterministicFactSnapshot.StudentFactsSnapshot emptySnapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        null, noHistory, emptyWrongBook, List.of(), List.of(), false, true, AS_OF, 1);
        assertThat(FactGate.hasNoUsableFacts(emptySnapshot)).isTrue();
        assertThat(FactGate.hasNoUsableFacts((DeterministicFactSnapshot.StudentFactsSnapshot) null)).isTrue();

        WrongBookTool.Result nonEmptyWrongBook = new WrongBookTool.Result(
                1, 3, 5, List.of(), Map.of("交通标志", 3), Map.of("单选题", 3));
        assertThat(FactGate.hasNoUsableFacts(noHistory, nonEmptyWrongBook)).isFalse();
    }

    @Test
    void coverageCountsRowsAndSubjectsConsistentlyFromBundleAndPublicFacts() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 1, null, null, null, 80, "PASSED", true, AS_OF)),
                List.of(new RoleAgentFactRows.CoachLoadRow(2L, "教练乙", 4, 1, 2, AS_OF)),
                List.of(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 1L, AS_OF)),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                1L, "学员甲", 1, 2, new BigDecimal("80"), 80, new BigDecimal("100"), 0, AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                1L, "学员甲", 4, 1, new BigDecimal("90"), 90, new BigDecimal("100"), 0, AS_OF, AS_OF)),
                List.of(),
                List.of(),
                AS_OF);

        RoleAgentCoverage cov = FactGate.coverage(bundle);
        assertThat(cov.studentRiskRows()).isEqualTo(1);
        assertThat(cov.coachLoadRows()).isEqualTo(1);
        assertThat(cov.aggregateRows()).isEqualTo(1);
        assertThat(cov.theoryPracticeRows()).isEqualTo(2);
        assertThat(cov.subjectOneRows()).isEqualTo(1);
        assertThat(cov.subjectFourRows()).isEqualTo(1);
        assertThat(cov.dataAsOf()).isEqualTo(AS_OF);

        RoleAgentCoverage fromEmptyPublic = FactGate.coverage(RoleAgentPublicFacts.empty(), AS_OF);
        assertThat(fromEmptyPublic.studentRiskRows()).isZero();
        assertThat(FactGate.coverage(null)).isEqualTo(RoleAgentCoverage.empty());
    }
}
