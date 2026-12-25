package com.jiakao.ydt.agent.admin;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 2 (AC-FG-01):
 * 验证管理员 v2 分域监测引擎（派生指标、滞留与常规报名区分、不污染原始 FactBundle）
 * 及三种任务类型（PLATFORM_PULSE / DATA_QUALITY_REVIEW / AI_GOVERNANCE_REVIEW）自适应看板装配。
 */
class AdminGovernanceMonitorEngineAndDashboardTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 19, 43);

    private final AdminGovernanceMonitorEngine engine = new AdminGovernanceMonitorEngine();
    private final BusinessDashboardAssembler assembler = new BusinessDashboardAssembler();

    @Test
    void platformPulseDerivesTotalsAndRatesDistinguishesStaleEnrollmentsWithoutMutatingBundle() {
        List<RoleAgentFactRows.AggregateRow> rows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_non_approved_total", "ALL", 38, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 42, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 21, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 17, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "BOOKED", 6, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "CANCELLED", 40, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "COMPLETED", 152, AS_OF),
                new RoleAgentFactRows.AggregateRow("exam_status", "PASSED", 20, AS_OF),
                new RoleAgentFactRows.AggregateRow("exam_status", "FAILED", 5, AS_OF),
                new RoleAgentFactRows.AggregateRow("user_count", "STUDENT", 60, AS_OF),
                new RoleAgentFactRows.AggregateRow("user_count", "COACH", 12, AS_OF),
                new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 30, AS_OF),
                new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT3", 18, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 31, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 0, AS_OF),
                new RoleAgentFactRows.AggregateRow("rag_index_status", "SUCCESS", 1, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment", "APPROVED", 9, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment", "PENDING", 2, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 11, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_threshold_days", "90", 90, AS_OF));
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), rows, List.of(), List.of(), List.of(), AS_OF);
        int originalSize = bundle.aggregates().size();

        AdminGovernanceReport report = engine.evaluate(RoleAgentAnalysisType.PLATFORM_PULSE, bundle, 90);

        assertThat(bundle.aggregates()).hasSize(originalSize);
        assertThat(report.staleThresholdDays()).isEqualTo(90);
        assertThat(report.metric("appointment_total")).isPresent()
                .get().extracting(AdminGovernanceReport.DerivedMetric::valueText).isEqualTo("198");
        assertThat(report.metric("appointment_cancel_rate")).isPresent()
                .get().extracting(AdminGovernanceReport.DerivedMetric::valueText).isEqualTo("20.2%");
        assertThat(report.metric("exam_total")).isPresent()
                .get().extracting(AdminGovernanceReport.DerivedMetric::valueText).isEqualTo("25");
        assertThat(report.metric("user_total")).isPresent()
                .get().extracting(AdminGovernanceReport.DerivedMetric::valueText).isEqualTo("72");
        assertThat(report.metric("training_total")).isPresent()
                .get().extracting(AdminGovernanceReport.DerivedMetric::valueText).isEqualTo("48");

        assertThat(report.highCount()).isGreaterThanOrEqualTo(1);
        assertThat(report.findings()).anySatisfy(f -> {
            assertThat(f.severity()).isEqualTo(BusinessDashboardView.HIGHLIGHT_HIGH);
            assertThat(f.title()).contains("长期未更新报名");
            assertThat(f.metricText()).contains("9");
        });
        assertThat(report.findings()).anySatisfy(f -> {
            assertThat(f.severity()).isEqualTo(BusinessDashboardView.HIGHLIGHT_MEDIUM);
            assertThat(f.title()).contains("报名状态：待处理");
            assertThat(f.metricText()).contains("21");
        });

        BusinessDashboardView dashboard = assembler.assembleAdminV2(
                RoleAgentAnalysisType.PLATFORM_PULSE, bundle, report, "", List.of());
        assertThat(dashboard.metricCards()).hasSize(4);
        assertThat(dashboard.chartSeries()).isNotEmpty();
        assertThat(dashboard.highlights()).isNotEmpty();
        assertThat(dashboard.statusBadge().level()).isEqualTo(BusinessDashboardView.LEVEL_WARNING);
    }

    @Test
    void dataQualityReviewAdaptsToQualityOnlyDomainWithoutEmptyPlatformMetrics() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("student_without_school", "MISSING", 3, AS_OF),
                        new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 5, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_enrollment", "PENDING", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_threshold_days", "90", 90, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        AdminGovernanceReport report = engine.evaluate(RoleAgentAnalysisType.DATA_QUALITY_REVIEW, bundle, 365);

        assertThat(report.metric("appointment_total")).isEmpty();
        assertThat(report.metric("user_total")).isEmpty();
        assertThat(report.highCount()).isGreaterThanOrEqualTo(3);

        BusinessDashboardView dashboard = assembler.assembleAdminV2(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, bundle, report, "", List.of());
        assertThat(dashboard.metricCards())
                .isNotEmpty()
                .allSatisfy(card -> {
                    assertThat(card.label()).isNotBlank();
                    assertThat(card.value()).doesNotContain("NaN");
                });
        assertThat(dashboard.chartSeries())
                .anySatisfy(s -> assertThat(s.title()).contains("数据质量"));
    }

    @Test
    void aiGovernanceReviewAdaptsToAiOnlyDomainCleanly() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 50, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 2, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_degraded_total", "DEGRADED", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_failure_rate", "4%", 50, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "8%", 50, AS_OF),
                        new RoleAgentFactRows.AggregateRow("rag_index_status", "SUCCESS", 1, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 44, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_request_status", "DEGRADED", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_request_status", "FAILED", 2, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        AdminGovernanceReport report = engine.evaluate(RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, bundle, 30);

        assertThat(report.metric("appointment_total")).isEmpty();
        assertThat(report.findings()).anySatisfy(f -> assertThat(f.domain()).contains("AI"));

        BusinessDashboardView dashboard = assembler.assembleAdminV2(
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, bundle, report, "AI 服务整体可控，需排查 2 条失败记录", List.of());
        assertThat(dashboard.metricCards()).hasSize(4);
        assertThat(dashboard.metricCards().get(0).label()).contains("AI");
        assertThat(dashboard.statusBadge().headline()).contains("AI 服务整体可控");
        assertThat(dashboard.chartSeries()).isNotEmpty();
    }
}
