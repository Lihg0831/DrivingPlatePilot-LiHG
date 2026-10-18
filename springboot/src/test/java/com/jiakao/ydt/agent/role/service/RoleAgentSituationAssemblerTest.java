package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentSituationAssemblerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 21, 10, 0);
    private final RoleAgentSituationAssembler assembler = new RoleAgentSituationAssembler();

    @Test
    void returnsNoDataForAnEmptyCoachFactBundle() {
        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(), List.of(), List.of(), List.of(), NOW),
                List.of());

        assertThat(result.status()).isEqualTo("NO_DATA");
        assertThat(result.nextActions()).isNotEmpty();
        assertThat(result.headline()).contains("暂无");
    }

    @Test
    void marksCoachRiskWhenAHighPriorityStudentExists() {
        RoleAgentFactRows.CoachStudentRiskRow student = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", true, NOW);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(student), List.of(), List.of(), List.of(), NOW);
        RoleAgentPriority priority = new RoleAgentPriority(
                "学员甲", "HIGH", List.of("模拟考试成绩低于60"), NOW, "人工优先核查");

        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                facts,
                List.of(priority));

        assertThat(result.status()).isEqualTo("RISK");
        assertThat(result.headline()).contains("教学");
        assertThat(result.signals()).anyMatch(signal -> signal.contains("高优先级"));
        assertThat(result.nextActions()).allSatisfy(action -> assertThat(action)
                .doesNotContain("提交", "审批", "预约", "通知", "发送", "分配"));
    }

    @Test
    void marksSchoolAttentionForMediumPriorityFactsButHealthyForOnlyLowAggregates() {
        AgentScope scope = new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据");
        RoleAgentFactRows.CoachLoadRow load = new RoleAgentFactRows.CoachLoadRow(
                "教练甲", 35, 3, 10, NOW);
        RoleAgentFactBundle mediumFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                List.of(), List.of(load), List.of(), List.of(), NOW);
        RoleAgentPriority medium = new RoleAgentPriority(
                "教练甲", "MEDIUM", List.of("名下学员数 35"), NOW, "人工跟进");

        RoleAgentSituation attention = assembler.assemble(
                scope, RoleAgentAnalysisType.COACH_LOAD_REVIEW, mediumFacts, List.of(medium));
        assertThat(attention.status()).isEqualTo("ATTENTION");
        assertThat(attention.headline()).contains("运营");

        RoleAgentFactBundle lowFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 3, NOW)),
                List.of(), NOW);
        RoleAgentPriority low = new RoleAgentPriority(
                "enrollment_status：PENDING", "LOW", List.of("数量 3"), NOW, "常规观察");

        RoleAgentSituation healthy = assembler.assemble(
                scope, RoleAgentAnalysisType.OPERATIONS_PULSE, lowFacts, List.of(low));
        assertThat(healthy.status()).isEqualTo("HEALTHY");
    }

    @Test
    void appliesAdminDataQualityAndAiGovernanceThresholdsWithoutPersonalNames() {
        AgentScope scope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactBundle qualityFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "student_without_coach", "MISSING", 1, NOW)),
                List.of(), NOW);
        RoleAgentSituation qualityAttention = assembler.assemble(
                scope, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, qualityFacts, List.of());
        assertThat(qualityAttention.status()).isEqualTo("ATTENTION");

        RoleAgentFactBundle severeQualityFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "stale_enrollment", "PENDING", 20, NOW)),
                List.of(), NOW);
        RoleAgentSituation qualityRisk = assembler.assemble(
                scope, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, severeQualityFacts, List.of());
        assertThat(qualityRisk.status()).isEqualTo("RISK");

        RoleAgentFactBundle governanceFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "ai_degraded", "DEGRADED", 1, NOW)),
                List.of(), NOW);
        RoleAgentSituation governance = assembler.assemble(
                scope, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, governanceFacts, List.of());

        assertThat(governance.status()).isEqualTo("ATTENTION");
        String serialized = governance.toString();
        assertThat(serialized).doesNotContain("学员", "教练", "驾校", "11", "301");
        assertThat(governance.signals()).allSatisfy(signal -> assertThat(signal)
                .containsAnyOf("ai_degraded", "DEGRADED", "1"));

        RoleAgentFactBundle unsafeFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "ai_degraded", "schoolId=31", 1, NOW)),
                List.of(), NOW);
        RoleAgentSituation safe = assembler.assemble(
                scope, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, unsafeFacts, List.of());
        assertThat(safe.toString()).doesNotContain("schoolId", "31");
    }

    @Test
    void replacesAnUnknownAdminAggregateValueWithASafeGenericToken() {
        AgentScope scope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "ai_degraded", "学员甲", 1, NOW)),
                List.of(), NOW);

        RoleAgentSituation result = assembler.assemble(
                scope, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, facts, List.of());

        assertThat(result.toString()).doesNotContain("学员甲");
        assertThat(result.signals()).anyMatch(signal -> signal.contains("异常状态"));
    }

    @Test
    void normalizesAndBoundsThePublicSituationContract() {
        RoleAgentSituation result = new RoleAgentSituation(
                "unknown", "  标题\n" + "长".repeat(220), "详情\t内容",
                List.of("13800138000", "a", "b", "c", "d", "e", "f"),
                List.of("action", "second", "third", "fourth", "fifth"));

        assertThat(result.status()).isEqualTo("NO_DATA");
        assertThat(result.headline().codePointCount(0, result.headline().length())).isLessThanOrEqualTo(180);
        assertThat(result.detail()).doesNotContain("\t", "\n");
        assertThat(result.signals()).hasSize(6);
        assertThat(result.nextActions()).hasSize(4);
        assertThat(result.toString()).doesNotContain("13800138000");
    }

    @Test
    void consumesTheoryCoverageAndWeaknessSignalsWithExplicitSeverityThresholds() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                "学员甲", 1, 5, new BigDecimal("55.0"), 55,
                                new BigDecimal("50.0"), 5, NOW, NOW),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                "学员甲", 4, 5, new BigDecimal("76.0"), 76,
                                new BigDecimal("66.7"), 1, NOW, NOW)),
                List.of(), List.of("理论数据范围受限"), NOW);

        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                facts,
                List.of());

        assertThat(result.status()).isEqualTo("RISK");
        assertThat(result.signals()).anyMatch(signal -> signal.contains("科目1"))
                .anyMatch(signal -> signal.contains("科目4"))
                .anyMatch(signal -> signal.contains("低于60") || signal.contains("通过率"))
                .anyMatch(signal -> signal.contains("错题"));
    }

    @Test
    void marksHighRiskForLowPassRateEvenWhenLatestScoreIsHigh() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 8, new BigDecimal("92.0"), 92,
                        new BigDecimal("55.0"), 0, NOW, NOW)),
                List.of(), List.of(), NOW);

        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                facts,
                List.of());

        assertThat(result.status()).isEqualTo("RISK");
        assertThat(result.signals()).anyMatch(signal -> signal.contains("通过率低于60%"));
        assertThat(result.signals()).noneMatch(signal -> signal.contains("最新成绩低于60"));
        assertThat(result.signals()).noneMatch(signal -> signal.contains("存在错题"));
    }

    @Test
    void treatsBoundaryScoresAndRecentCoachReviewsAccordingToThePublishedThresholds() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 2, new BigDecimal("60.0"), 60,
                        new BigDecimal("60.0"), 0, NOW, NOW)),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 3, new BigDecimal("3.8"), new BigDecimal("3.9"), NOW)),
                List.of(), NOW);

        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                facts,
                List.of());

        assertThat(result.status()).isEqualTo("ATTENTION");
        assertThat(result.signals()).anyMatch(signal -> signal.contains("科目1"))
                .anyMatch(signal -> signal.contains("60-79") || signal.contains("60"))
                .anyMatch(signal -> signal.contains("最近教练评分覆盖"))
                .anyMatch(signal -> signal.contains("低于4.0"));
        assertThat(result.signals()).noneMatch(signal -> signal.contains("科目4"));
    }

    @Test
    void doesNotInventTheoryOrReviewCoverageWhenTheNewListsAreEmpty() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow("教练甲", 2, 1, 1, NOW)),
                List.of(), List.of(), List.of(), List.of(), NOW);

        RoleAgentSituation result = assembler.assemble(
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                facts,
                List.of());

        assertThat(result.signals()).noneMatch(signal -> signal.contains("科目1")
                || signal.contains("科目4")
                || signal.contains("评分覆盖")
                || signal.contains("0"));
    }
}
