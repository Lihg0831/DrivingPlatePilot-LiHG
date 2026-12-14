package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentBusinessToolTest {

    private RoleAgentFactMapper mapper;
    private RoleAgentFactReader reader;
    private final AgentScope coach = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围");
    private final AgentScope school = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 11L, null, "驾校范围");
    private final AgentScope admin = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合范围");

    @BeforeEach
    void setUp() {
        mapper = mock(RoleAgentFactMapper.class);
        reader = new RoleAgentFactReader(mapper,
                Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void coachTheoryStatsReturnsSubjectOneAndFourPracticeFacts() {
        RoleAgentFactRows.TheoryPracticeRow one = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 1, 6, new BigDecimal("82.5"), 88, new BigDecimal("66.6"), 3, null, null);
        RoleAgentFactRows.TheoryPracticeRow four = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 4, 4, new BigDecimal("91"), 94, new BigDecimal("100"), 0, null, null);
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(List.of(one, four));

        var result = reader.read("COACH_THEORY_STATS", coach, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).containsExactly(one, four);
        verify(mapper).selectCoachTheoryPractice(11L, 31L, LocalDateTime.of(2026, 7, 21, 8, 0));
    }

    @Test
    void coachReadinessReturnsExamReadinessStudentRisksWithoutReadingTheoryPractice() {
        var row = new RoleAgentFactRows.CoachStudentRiskRow(
                "A-学员-教练A", 2, null, null, "SUBJECT2", 82, "PENDING", true, null);
        when(mapper.selectCoachExamReadiness(any(), any(), any())).thenReturn(List.of(row));

        var result = reader.read("COACH_READINESS", coach,
                RoleAgentAnalysisType.EXAM_READINESS, 30, false);

        assertThat(result.studentRisks()).containsExactly(row);
        assertThat(result.theoryPractice()).isEmpty();
        verify(mapper).selectCoachExamReadiness(11L, 31L,
                LocalDateTime.of(2026, 7, 21, 8, 0));
        verify(mapper, never()).selectCoachTheoryPractice(any(), any(), any());
    }

    @Test
    void schoolCoachReviewsReturnsReviewFactsAndSchoolEnrollmentReturnsAggregates() {
        var review = new RoleAgentFactRows.CoachReviewRow("教练甲", 5,
                new BigDecimal("4.2"), new BigDecimal("4.5"), null);
        var aggregate = new RoleAgentFactRows.AggregateRow("enrollment_status", "ACTIVE", 12, null);
        when(mapper.selectSchoolCoachReviews(any(), any())).thenReturn(List.of(review));
        when(mapper.selectSchoolEnrollmentStatus(any(), any())).thenReturn(List.of(aggregate));

        var reviews = reader.read("SCHOOL_COACH_REVIEWS", school, RoleAgentAnalysisType.OPERATIONS_PULSE, 30, false);
        var enrollments = reader.read("SCHOOL_ENROLLMENT_FUNNEL", school,
                RoleAgentAnalysisType.OPERATIONS_PULSE, 30, false);

        assertThat(reviews.coachReviews()).containsExactly(review);
        assertThat(enrollments.aggregates()).containsExactly(aggregate);
    }

    @Test
    void adminToolsOnlyReturnAggregateFactsAndRejectOrganizationIds() {
        var aggregate = new RoleAgentFactRows.AggregateRow("school_onboarding", "ACTIVE", 8, null);
        when(mapper.selectAdminOnboarding(any())).thenReturn(List.of(aggregate));

        var result = reader.read("ADMIN_ONBOARDING", admin, RoleAgentAnalysisType.PLATFORM_PULSE, 30, false);

        assertThat(result.aggregates()).containsExactly(aggregate);
        assertThat(result.studentRisks()).isEmpty();
        assertThatThrownBy(() -> reader.read("ADMIN_ONBOARDING",
                new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, 11L, null, "伪造范围"),
                RoleAgentAnalysisType.PLATFORM_PULSE, 30, false))
                .hasMessageContaining("聚合");
    }

    @Test
    void adminOnboardingPassesTheRequestedWindowStartToItsMapper() {
        when(mapper.selectAdminOnboarding(any())).thenReturn(List.of());

        reader.read("ADMIN_ONBOARDING", admin, RoleAgentAnalysisType.PLATFORM_PULSE, 30, false);

        verify(mapper).selectAdminOnboarding(LocalDateTime.of(2026, 7, 21, 8, 0));
    }

    @Test
    void adminAiGovernanceDoesNotTurnMissingPrerequisiteTablesIntoEmptyFacts() {
        RuntimeException missingTable = new RuntimeException(
                "Table 'jiakao_yidiantong.sys_ai_rag_index_state' doesn't exist");
        when(mapper.selectAdminAiGovernance(any(), any())).thenThrow(missingTable);

        assertThatThrownBy(() -> reader.read("ADMIN_AI_GOVERNANCE", admin,
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 30, false))
                .isSameAs(missingTable);
    }

    /**
     * <strong>2026-09-20（线上 runs 353/357 实测降级）</strong>：模型在运行<em>中途</em>调用的
     * {@code ADMIN_AI_GOVERNANCE} 必须使用服务端在运行开始时捕获的那一个截止点去读
     * {@code biz_ai_agent_run}。它是自我引用且 append-only 的表：只用 {@code CURRENT_TIMESTAMP}
     * 做上界时，并发批次里的兄弟运行会在本次运行中途结束（run 352 于 00:33:58 结束，而 run 353
     * 的冻结事实是 344、工具输出是 345），报告随即以「数字 345 不在服务端事实中」降级。
     */
    @Test
    void adminAiGovernanceToolForwardsTheRunCutoffIntoItsAiRunQuery() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        when(mapper.selectAdminAiGovernance(any(), any())).thenReturn(List.of());
        RoleAgentToolContext context = new RoleAgentToolContext(
                admin, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 30, false, cutoff);

        new RoleAgentToolRegistry(reader).require("ADMIN_AI_GOVERNANCE").execute(context);

        verify(mapper).selectAdminAiGovernance(LocalDateTime.of(2026, 7, 21, 8, 0), cutoff);
    }

    /**
     * 同一合同的事实集侧：{@code ADMIN_FACTS}（平台总览）在运行开始前被预读成"冻结事实"，
     * 它读的也是同一条 AI 运行统计 SQL，因此必须拿到<em>同一个</em>截止点——否则漂移只是从
     * 工具输出搬到了冻结事实里。
     */
    @Test
    void adminFactsToolForwardsTheRunCutoffIntoItsPlatformPulseQuery() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        when(mapper.selectPlatformPulse(any(), any())).thenReturn(List.of());
        RoleAgentToolContext context = new RoleAgentToolContext(
                admin, RoleAgentAnalysisType.PLATFORM_PULSE, 30, false, cutoff);

        new RoleAgentToolRegistry(reader).require("ADMIN_FACTS").execute(context);

        verify(mapper).selectPlatformPulse(LocalDateTime.of(2026, 7, 21, 8, 0), cutoff);
    }

    @Test
    void fixedToolRejectsMismatchedRoleAnalysisAndUnknownTools() {
        assertThatThrownBy(() -> reader.read("COACH_THEORY_STATS", school,
                RoleAgentAnalysisType.OPERATIONS_PULSE, 30, true))
                .hasMessageContaining("范围");
        assertThatThrownBy(() -> reader.read("UNKNOWN_TOOL", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, true))
                .hasMessageContaining("Tool");
    }

    @ParameterizedTest
    @MethodSource("fixedToolDispatches")
    void everyFixedToolDispatchesThroughItsServerOwnedReaderPath(
            String toolName, RoleAgentType owner, RoleAgentAnalysisType analysisType) {
        AgentScope scope = switch (owner) {
            case COACH_TEACHING -> coach;
            case SCHOOL_OPERATION -> school;
            case ADMIN_GOVERNANCE -> admin;
        };

        reader.read(toolName, scope, analysisType, 30, true);

        verifyExpectedDispatch(toolName);
    }

    @Test
    void fixedToolRetryIsAcceptedButLegacyRetryIsRejected() {
        reader.read("COACH_THEORY_WEAKNESS", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, true);

        verify(mapper).selectCoachTheoryWeakness(11L, 31L,
                LocalDateTime.of(2026, 7, 21, 8, 0));
        assertThatThrownBy(() -> reader.read("COACH_FACTS", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, true))
                .hasMessageContaining("retry");
    }

    @ParameterizedTest
    @MethodSource("missingScopes")
    void fixedToolsRejectMissingOrganizationScope(String toolName, AgentScope scope,
                                                   RoleAgentAnalysisType analysisType) {
        assertThatThrownBy(() -> reader.read(toolName, scope, analysisType, 30, false))
                .hasMessageContaining("范围");
    }

    @Test
    void theoryReaderTruncatesOverLimitRowsAndExplainsTheDroppedTail() {
        List<RoleAgentFactRows.TheoryPracticeRow> rows = java.util.stream.IntStream.rangeClosed(1, 101)
                .mapToObj(index -> new RoleAgentFactRows.TheoryPracticeRow(
                        "学员" + index, index % 2 == 0 ? 4 : 1, 1,
                        new BigDecimal("80"), 80, new BigDecimal("50"), 1, null, null))
                .toList();
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(rows);

        var result = reader.read("COACH_THEORY_STATS", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).hasSize(RoleAgentFactBundle.MAX_PERSON_ROWS);
        assertThat(result.caveats()).anyMatch(caveat -> caveat.contains("截取")
                && caveat.contains(String.valueOf(RoleAgentFactBundle.MAX_PERSON_ROWS)));
    }

    @Test
    void theoryWeaknessReaderKeepsOnlyRowsBelowTheCentralizedThresholdOrWithWrongQuestions() {
        int threshold = RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD;
        var weak = new RoleAgentFactRows.TheoryPracticeRow(
                "薄弱学员", 1, 2, new BigDecimal(String.valueOf(threshold - 1)), threshold - 1,
                new BigDecimal("50"), 0, null, null);
        var wrongQuestions = new RoleAgentFactRows.TheoryPracticeRow(
                "错题学员", 4, 2, new BigDecimal("95"), 95,
                new BigDecimal("95"), 2, null, null);
        var strong = new RoleAgentFactRows.TheoryPracticeRow(
                "稳定学员", 1, 2, new BigDecimal("95"), 95,
                new BigDecimal("100"), 0, null, null);
        when(mapper.selectCoachTheoryWeakness(any(), any(), any()))
                .thenReturn(List.of(weak, wrongQuestions, strong));

        var result = reader.read("COACH_THEORY_WEAKNESS", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).extracting(RoleAgentFactRows.TheoryPracticeRow::displayName)
                .containsExactly("薄弱学员", "错题学员");
    }

    @ParameterizedTest
    @MethodSource("theoryRows")
    void theoryReaderAlwaysStatesItsLimitedDataCoverage(List<RoleAgentFactRows.TheoryPracticeRow> rows) {
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(rows);

        var result = reader.read("COACH_THEORY_STATS", coach,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).hasSize(rows.size());
        // 用户 2026-09-20：数据告警里不得出现真实表名（biz_mock_exam / biz_wrong_book），
        // 覆盖说明改成中文数据源名的中性事实陈述（去掉「仅覆盖…」「没有独立的…」的缺口框架）。
        assertThat(result.caveats()).anyMatch(caveat -> caveat.contains("模拟考试记录")
                && caveat.contains("错题本记录")
                && caveat.contains("不等于全部刷题次数"));
        assertThat(result.caveats())
                .as("用户可见告警不得出现 biz_ / sys_ 真实表名")
                .allSatisfy(caveat -> assertThat(caveat).doesNotContain("biz_").doesNotContain("sys_"));
        if (rows.isEmpty()) {
            assertThat(result.theoryPractice()).isEmpty();
            assertThat(result.caveats()).anyMatch(caveat -> caveat.contains("未填充虚构的分数或次数"));
        }
    }

    @Test
    void everyConcreteAdapterDelegatesItsFixedNameAndServerOwnedContextToReader() {
        RoleAgentFactReader adapterReader = mock(RoleAgentFactReader.class);
        RoleAgentFactBundle expected = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), LocalDateTime.now());
        when(adapterReader.read(any(), any(), any(), any(Integer.class), any(Boolean.class),
                any(LocalDateTime.class)))
                .thenReturn(expected);

        RoleAgentToolRegistry adapterRegistry = new RoleAgentToolRegistry(adapterReader);

        assertAdapter(adapterReader, adapterRegistry.require("COACH_THEORY_STATS"), "COACH_THEORY_STATS",
                RoleAgentType.COACH_TEACHING, coach, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, expected);
        assertAdapter(adapterReader, adapterRegistry.require("COACH_THEORY_WEAKNESS"), "COACH_THEORY_WEAKNESS",
                RoleAgentType.COACH_TEACHING, coach, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, expected);
        assertAdapter(adapterReader, adapterRegistry.require("COACH_READINESS"), "COACH_READINESS",
                RoleAgentType.COACH_TEACHING, coach, RoleAgentAnalysisType.EXAM_READINESS, expected);
        assertAdapter(adapterReader, adapterRegistry.require("SCHOOL_COACH_REVIEWS"), "SCHOOL_COACH_REVIEWS",
                RoleAgentType.SCHOOL_OPERATION, school, RoleAgentAnalysisType.OPERATIONS_PULSE, expected);
        assertAdapter(adapterReader, adapterRegistry.require("SCHOOL_STUDENT_THEORY"), "SCHOOL_STUDENT_THEORY",
                RoleAgentType.SCHOOL_OPERATION, school, RoleAgentAnalysisType.OPERATIONS_PULSE, expected);
        assertAdapter(adapterReader, adapterRegistry.require("SCHOOL_ENROLLMENT_FUNNEL"), "SCHOOL_ENROLLMENT_FUNNEL",
                RoleAgentType.SCHOOL_OPERATION, school, RoleAgentAnalysisType.OPERATIONS_PULSE, expected);
        assertAdapter(adapterReader, adapterRegistry.require("SCHOOL_COACH_LOAD"), "SCHOOL_COACH_LOAD",
                RoleAgentType.SCHOOL_OPERATION, school, RoleAgentAnalysisType.COACH_LOAD_REVIEW, expected);
        assertAdapter(adapterReader, adapterRegistry.require("ADMIN_ONBOARDING"), "ADMIN_ONBOARDING",
                RoleAgentType.ADMIN_GOVERNANCE, admin, RoleAgentAnalysisType.PLATFORM_PULSE, expected);
        assertAdapter(adapterReader, adapterRegistry.require("ADMIN_ENROLLMENT"), "ADMIN_ENROLLMENT",
                RoleAgentType.ADMIN_GOVERNANCE, admin, RoleAgentAnalysisType.PLATFORM_PULSE, expected);
        assertAdapter(adapterReader, adapterRegistry.require("ADMIN_DATA_QUALITY"), "ADMIN_DATA_QUALITY",
                RoleAgentType.ADMIN_GOVERNANCE, admin, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, expected);
        assertAdapter(adapterReader, adapterRegistry.require("ADMIN_AI_GOVERNANCE"), "ADMIN_AI_GOVERNANCE",
                RoleAgentType.ADMIN_GOVERNANCE, admin, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, expected);
    }

    private void assertAdapter(RoleAgentFactReader adapterReader, RoleAgentTool adapter,
                               String name, RoleAgentType owner,
                               AgentScope scope, RoleAgentAnalysisType analysisType,
                               RoleAgentFactBundle expected) {
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentToolContext context = new RoleAgentToolContext(scope, analysisType, 30, true, cutoff);

        assertThat(adapter.name()).isEqualTo(name);
        assertThat(adapter.owner()).isEqualTo(owner);
        assertThat(adapter.execute(context)).isSameAs(expected);
        verify(adapterReader).read(name, scope, analysisType, 30, true, cutoff);
    }

    private void verifyExpectedDispatch(String toolName) {
        switch (toolName) {
            case "COACH_THEORY_STATS" -> verify(mapper).selectCoachTheoryPractice(any(), any(), any());
            case "COACH_THEORY_WEAKNESS" -> verify(mapper).selectCoachTheoryWeakness(any(), any(), any());
            case "COACH_READINESS" -> verify(mapper).selectCoachExamReadiness(any(), any(), any());
            case "SCHOOL_COACH_REVIEWS" -> verify(mapper).selectSchoolCoachReviews(any(), any());
            case "SCHOOL_STUDENT_THEORY" -> verify(mapper).selectSchoolTheoryPractice(any(), any());
            case "SCHOOL_ENROLLMENT_FUNNEL" -> verify(mapper).selectSchoolEnrollmentStatus(any(), any());
            case "SCHOOL_COACH_LOAD" -> verify(mapper).selectSchoolCoachLoad(any(), any());
            case "ADMIN_ONBOARDING" -> verify(mapper).selectAdminOnboarding(any());
            case "ADMIN_ENROLLMENT" -> verify(mapper).selectAdminEnrollment(any());
            case "ADMIN_DATA_QUALITY" -> verify(mapper).selectAdminDataQuality(any());
            case "ADMIN_AI_GOVERNANCE" -> verify(mapper).selectAdminAiGovernance(any(), any());
            default -> throw new IllegalArgumentException("unexpected tool " + toolName);
        }
    }

    private static Stream<Arguments> fixedToolDispatches() {
        return Stream.of(
                Arguments.of("COACH_THEORY_STATS", RoleAgentType.COACH_TEACHING,
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW),
                Arguments.of("COACH_THEORY_WEAKNESS", RoleAgentType.COACH_TEACHING,
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW),
                Arguments.of("COACH_READINESS", RoleAgentType.COACH_TEACHING,
                        RoleAgentAnalysisType.EXAM_READINESS),
                Arguments.of("SCHOOL_COACH_REVIEWS", RoleAgentType.SCHOOL_OPERATION,
                        RoleAgentAnalysisType.OPERATIONS_PULSE),
                Arguments.of("SCHOOL_STUDENT_THEORY", RoleAgentType.SCHOOL_OPERATION,
                        RoleAgentAnalysisType.OPERATIONS_PULSE),
                Arguments.of("SCHOOL_ENROLLMENT_FUNNEL", RoleAgentType.SCHOOL_OPERATION,
                        RoleAgentAnalysisType.OPERATIONS_PULSE),
                Arguments.of("SCHOOL_COACH_LOAD", RoleAgentType.SCHOOL_OPERATION,
                        RoleAgentAnalysisType.COACH_LOAD_REVIEW),
                Arguments.of("ADMIN_ONBOARDING", RoleAgentType.ADMIN_GOVERNANCE,
                        RoleAgentAnalysisType.PLATFORM_PULSE),
                Arguments.of("ADMIN_ENROLLMENT", RoleAgentType.ADMIN_GOVERNANCE,
                        RoleAgentAnalysisType.PLATFORM_PULSE),
                Arguments.of("ADMIN_DATA_QUALITY", RoleAgentType.ADMIN_GOVERNANCE,
                        RoleAgentAnalysisType.DATA_QUALITY_REVIEW),
                Arguments.of("ADMIN_AI_GOVERNANCE", RoleAgentType.ADMIN_GOVERNANCE,
                        RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW));
    }

    private static Stream<Arguments> missingScopes() {
        return Stream.of(
                Arguments.of("COACH_THEORY_STATS",
                        new AgentScope(RoleAgentType.COACH_TEACHING, 11L, null, "缺教练"),
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW),
                Arguments.of("SCHOOL_STUDENT_THEORY",
                        new AgentScope(RoleAgentType.SCHOOL_OPERATION, null, null, "缺驾校"),
                        RoleAgentAnalysisType.OPERATIONS_PULSE),
                Arguments.of("ADMIN_ONBOARDING",
                        new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, 11L, null, "带组织ID"),
                        RoleAgentAnalysisType.PLATFORM_PULSE));
    }

    private static Stream<List<RoleAgentFactRows.TheoryPracticeRow>> theoryRows() {
        return Stream.of(
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 2, new BigDecimal("82.5"), 85,
                        new BigDecimal("50"), 1, null, null)));
    }
}
