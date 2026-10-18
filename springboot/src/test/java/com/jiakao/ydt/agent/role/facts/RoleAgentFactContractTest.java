package com.jiakao.ydt.agent.role.facts;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleAgentFactContractTest {

    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @Test
    void factRowsSerializeOnlySafeDisplayAndAggregateFields() throws Exception {
        RoleAgentFactRows.CoachStudentRiskRow risk = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, LocalDateTime.of(2026, 8, 17, 10, 0),
                LocalDate.of(2026, 8, 16), "SUBJECT2", 82, "SUBMITTED", true, LocalDateTime.of(2026, 8, 17, 12, 0));
        RoleAgentFactRows.CoachLoadRow load = new RoleAgentFactRows.CoachLoadRow(
                "教练甲", 12, 4, 9, LocalDateTime.of(2026, 8, 17, 12, 0));
        RoleAgentFactRows.AggregateRow aggregate = new RoleAgentFactRows.AggregateRow(
                "报名状态", "PENDING", 7, LocalDateTime.of(2026, 8, 17, 12, 0));
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(risk), List.of(load), List.of(aggregate), List.of("数据截至今日"), LocalDateTime.of(2026, 8, 17, 12, 0));

        String serialized = json.writeValueAsString(bundle);

        assertThat(serialized).contains("displayName", "latestTrainingSubject", "SUBJECT2",
                        "studentRisks", "coachLoads", "aggregates")
                .doesNotContainIgnoringCase("phone", "email", "idcard", "password", "token", "credential",
                        "studentid", "coachid", "schoolid", "userid");
        assertThat(bundle.isEmpty()).isFalse();
    }

    @Test
    void bundleDefensivelyCopiesListsAndCapsFactRows() {
        RoleAgentFactBundle empty = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                null, null, null, null, LocalDateTime.of(2026, 8, 17, 12, 0));

        assertThat(empty.studentRisks()).isEmpty();
        assertThat(empty.coachLoads()).isEmpty();
        assertThat(empty.aggregates()).isEmpty();
        assertThat(empty.caveats()).isEmpty();
        assertThat(empty.isEmpty()).isTrue();
        assertThatThrownBy(() -> empty.aggregates().add(new RoleAgentFactRows.AggregateRow(
                "x", "y", 1, LocalDateTime.now()))).isInstanceOf(UnsupportedOperationException.class);

        List<RoleAgentFactRows.AggregateRow> tooMany = java.util.stream.IntStream.range(0, 51)
                .mapToObj(index -> new RoleAgentFactRows.AggregateRow("状态", String.valueOf(index), index, LocalDateTime.now()))
                .toList();
        RoleAgentFactBundle bounded = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), tooMany, List.of(), LocalDateTime.now());
        assertThat(bounded.aggregates()).hasSize(50);
        assertThat(bounded.caveats()).anyMatch(caveat -> caveat.contains("聚合") && caveat.contains("截取"));
    }

    @Test
    void ordinaryNamesRemainDistinctAtEveryPersonProjection() {
        assertThat(new RoleAgentFactRows.CoachStudentRiskRow(
                "A-学员-教练A", 1, null, null, null, null, null, false, null).displayName())
                .isEqualTo("A-学员-教练A")
                .isNotEqualTo(new RoleAgentFactRows.CoachStudentRiskRow(
                        "A-学员-教练B", 1, null, null, null, null, null, false, null).displayName());
        assertThat(new RoleAgentFactRows.CoachLoadRow("教练A", 1, 1, 1, null).displayName())
                .isEqualTo("教练A");
        assertThat(new RoleAgentFactRows.TheoryPracticeRow(
                "学员A", 1, 1, null, null, null, 0, null, null).displayName())
                .isEqualTo("学员A");
        assertThat(new RoleAgentFactRows.CoachReviewRow("教练B", 1, null, null, null).displayName())
                .isEqualTo("教练B");
    }

    @Test
    void displayNameRedactsEmailButPreservesDistinctOrdinaryNames() {
        RoleAgentFactRows.TheoryPracticeRow emailName = new RoleAgentFactRows.TheoryPracticeRow(
                "student@example.com", 1, 1, null, null, null, 0, null, null);
        RoleAgentFactRows.TheoryPracticeRow ordinaryNameA = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 1, 1, null, null, null, 0, null, null);
        RoleAgentFactRows.TheoryPracticeRow ordinaryNameB = new RoleAgentFactRows.TheoryPracticeRow(
                "学员乙", 1, 1, null, null, null, 0, null, null);

        assertThat(emailName.displayName())
                .contains("[已隐藏]")
                .doesNotContain("student@example.com");
        assertThat(ordinaryNameA.displayName()).isEqualTo("学员甲");
        assertThat(ordinaryNameB.displayName()).isEqualTo("学员乙");
        assertThat(ordinaryNameA.displayName()).isNotEqualTo(ordinaryNameB.displayName());
    }

    @Test
    void bundleTruncatesAllPersonFactListsAtOneHundredRowsAndExplainsTheDroppedTail() {
        List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks = java.util.stream.IntStream.range(0, 25)
                .mapToObj(index -> new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员" + index, 2, LocalDateTime.now(), LocalDate.now(), "SUBJECT3", 82,
                        "SUBMITTED", true, LocalDateTime.now()))
                .toList();
        List<RoleAgentFactRows.CoachLoadRow> coachLoads = java.util.stream.IntStream.range(0, 25)
                .mapToObj(index -> new RoleAgentFactRows.CoachLoadRow(
                        "教练" + index, 12, 4, 9, LocalDateTime.now()))
                .toList();
        List<RoleAgentFactRows.TheoryPracticeRow> theoryPractice = java.util.stream.IntStream.range(0, 26)
                .mapToObj(index -> new RoleAgentFactRows.TheoryPracticeRow(
                        "理论学员" + index, index % 2 == 0 ? 1 : 4, 2,
                        java.math.BigDecimal.valueOf(85), 85, java.math.BigDecimal.valueOf(50),
                        1, LocalDateTime.now(), LocalDateTime.now()))
                .toList();
        List<RoleAgentFactRows.CoachReviewRow> coachReviews = java.util.stream.IntStream.range(0, 25)
                .mapToObj(index -> new RoleAgentFactRows.CoachReviewRow(
                        "评价教练" + index, 2, java.math.BigDecimal.valueOf(4),
                        java.math.BigDecimal.valueOf(4), LocalDateTime.now()))
                .toList();

        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                studentRisks, coachLoads, List.of(), theoryPractice, coachReviews,
                List.of("原始 caveat"), LocalDateTime.now());

        assertThat(bundle.studentRisks()).hasSize(25);
        assertThat(bundle.coachLoads()).hasSize(25);
        assertThat(bundle.theoryPractice()).hasSize(26);
        assertThat(bundle.coachReviews()).hasSize(24);
        assertThat(bundle.studentRisks().size() + bundle.coachLoads().size()
                + bundle.theoryPractice().size() + bundle.coachReviews().size())
                .isEqualTo(RoleAgentFactBundle.MAX_PERSON_ROWS);
        assertThat(bundle.caveats()).anyMatch(caveat -> caveat.contains("截取")
                && caveat.contains(String.valueOf(RoleAgentFactBundle.MAX_PERSON_ROWS)));
    }

    @Test
    void factTextIsBoundedAtConstructionAndCaveatBoundary() {
        String longText = "x".repeat(1000);
        RoleAgentFactRows.CoachStudentRiskRow risk = new RoleAgentFactRows.CoachStudentRiskRow(
                longText, 2, null, null, longText, 82, longText, false, LocalDateTime.now());
        RoleAgentFactRows.AggregateRow aggregate = new RoleAgentFactRows.AggregateRow(
                longText, longText, 1, LocalDateTime.now());
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(risk), List.of(), List.of(aggregate), List.of(longText), LocalDateTime.now());

        assertThat(risk.displayName()).hasSizeLessThanOrEqualTo(128);
        assertThat(risk.latestExamStatus()).hasSizeLessThanOrEqualTo(64);
        assertThat(risk.latestTrainingSubject()).isNull();
        assertThat(aggregate.category()).hasSizeLessThanOrEqualTo(64);
        assertThat(aggregate.value()).hasSizeLessThanOrEqualTo(128);
        assertThat(bundle.caveats().get(0)).hasSizeLessThanOrEqualTo(256);
    }

    @ParameterizedTest
    @MethodSource("sensitiveFactValues")
    void factTextRedactsEverySensitivePatternAtEveryModelBoundary(String sensitiveValue) {
        String text = "前缀 " + sensitiveValue + " 后缀";
        RoleAgentFactRows.CoachStudentRiskRow risk = new RoleAgentFactRows.CoachStudentRiskRow(
                text, 2, null, null, "SUBJECT2", 82, text, false, LocalDateTime.now());
        RoleAgentFactRows.CoachLoadRow load = new RoleAgentFactRows.CoachLoadRow(
                text, 12, 4, 9, LocalDateTime.now());
        RoleAgentFactRows.AggregateRow aggregate = new RoleAgentFactRows.AggregateRow(
                text, text, 1, LocalDateTime.now());
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(risk), List.of(load), List.of(aggregate), List.of(text), LocalDateTime.now());

        assertThat(risk.displayName()).contains("[已隐藏]").doesNotContain(sensitiveValue);
        assertThat(risk.latestExamStatus()).contains("[已隐藏]").doesNotContain(sensitiveValue);
        assertThat(load.displayName()).contains("[已隐藏]").doesNotContain(sensitiveValue);
        assertThat(aggregate.category()).contains("[已隐藏]").doesNotContain(sensitiveValue);
        assertThat(aggregate.value()).contains("[已隐藏]").doesNotContain(sensitiveValue);
        assertThat(bundle.caveats().get(0)).contains("[已隐藏]").doesNotContain(sensitiveValue);
    }

    @Test
    void factTextPreservesOrdinaryValuesAndUnicodeCodePointBoundsAfterSanitization() {
        String longText = "\uD840\uDC00".repeat(300);
        RoleAgentFactRows.CoachStudentRiskRow risk = new RoleAgentFactRows.CoachStudentRiskRow(
                longText, 2, null, null, "SUBJECT2", 82, "SUBMITTED", true, LocalDateTime.now());
        RoleAgentFactRows.CoachLoadRow load = new RoleAgentFactRows.CoachLoadRow(
                "教练张", 12, 4, 9, LocalDateTime.now());
        RoleAgentFactRows.AggregateRow aggregate = new RoleAgentFactRows.AggregateRow(
                longText, "PENDING", 1, LocalDateTime.now());
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(risk), List.of(load), List.of(aggregate), List.of(longText), LocalDateTime.now());

        assertThat(risk.displayName()).doesNotEndWith("**");
        assertThat(risk.displayName().codePointCount(0, risk.displayName().length())).isEqualTo(128);
        assertThat(risk.latestExamStatus()).isEqualTo("SUBMITTED");
        assertThat(load.displayName()).isEqualTo("教练张");
        assertThat(aggregate.category().codePointCount(0, aggregate.category().length())).isEqualTo(64);
        assertThat(aggregate.value()).isEqualTo("PENDING");
        assertThat(bundle.caveats().get(0).codePointCount(0, bundle.caveats().get(0).length())).isEqualTo(256);
    }

    private static Stream<String> sensitiveFactValues() {
        return Stream.of(
                "13800138000",
                "11010519491231002X",
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature",
                "password=hunter2",
                "apiKey=agent-secret",
                "sk-proj-agent-secret",
                "jdbc:mysql://db.internal:3306/ydt",
                "Authorization: Bearer abc.def-123_~"
        );
    }
}
