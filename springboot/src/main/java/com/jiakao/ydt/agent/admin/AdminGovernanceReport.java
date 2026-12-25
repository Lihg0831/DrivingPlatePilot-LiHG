package com.jiakao.ydt.agent.admin;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 管理员端 v2 平台治理监测引擎的确定性输出模型（AC-FG-01）。
 *
 * <p>严格基于当前分析类型（{@code PLATFORM_PULSE}/{@code DATA_QUALITY_REVIEW}/{@code AI_GOVERNANCE_REVIEW}）
 * 已采集的只读聚合行在内存派生合计项、比率与分层风险，绝不回写或污染原始 {@code RoleAgentFactBundle}。</p>
 */
public record AdminGovernanceReport(
        RoleAgentAnalysisType analysisType,
        int periodDays,
        LocalDateTime dataAsOf,
        int rawAggregateCount,
        Integer staleThresholdDays,
        List<DerivedMetric> derivedMetrics,
        List<AdminFinding> findings,
        int highCount,
        int mediumCount,
        int lowCount) {

    public AdminGovernanceReport {
        analysisType = analysisType == null ? RoleAgentAnalysisType.PLATFORM_PULSE : analysisType;
        derivedMetrics = List.copyOf(derivedMetrics == null ? List.of() : derivedMetrics);
        findings = List.copyOf(findings == null ? List.of() : findings);
    }

    public Optional<DerivedMetric> metric(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        for (DerivedMetric m : derivedMetrics) {
            if (code.equalsIgnoreCase(m.code())) {
                return Optional.of(m);
            }
        }
        return Optional.empty();
    }

    public String analysisLabel() {
        return switch (analysisType) {
            case DATA_QUALITY_REVIEW -> "数据质量检查";
            case AI_GOVERNANCE_REVIEW -> "AI 治理检查";
            default -> "平台运营总览";
        };
    }

    public boolean hasHighRisk() {
        return highCount > 0;
    }

    public boolean hasMediumRisk() {
        return mediumCount > 0;
    }

    /**
     * 仅针对当前任务实际存在的数据分桶在 Java 层确定性派生的平台指标。
     */
    public record DerivedMetric(
            String code,
            String domain,
            String label,
            String valueText,
            String unit,
            long sampleCount,
            String severity) {

        public DerivedMetric {
            code = code == null ? "" : code.trim();
            domain = domain == null ? "平台聚合" : domain.trim();
            label = label == null ? "" : label.trim();
            valueText = valueText == null ? "0" : valueText.trim();
            unit = unit == null ? "" : unit.trim();
            severity = severity == null ? BusinessDashboardView.HIGHLIGHT_LOW : severity.trim();
        }

        public String formattedValueWithUnit() {
            if (unit.isEmpty() || valueText.endsWith(unit) || valueText.endsWith("%")) {
                return valueText;
            }
            return valueText + " " + unit;
        }
    }

    /**
     * 面向管理员看板高亮与 FactCatalog 的确定性风险/治理项（零个人 PII）。
     */
    public record AdminFinding(
            String code,
            String domain,
            String title,
            String metricText,
            String severity,
            String reason,
            String recommendedAction) {

        public AdminFinding {
            code = code == null ? "" : code.trim();
            domain = domain == null ? "平台聚合" : domain.trim();
            title = title == null ? "" : title.trim();
            metricText = metricText == null ? "" : metricText.trim();
            severity = severity == null ? BusinessDashboardView.HIGHLIGHT_LOW : severity.trim();
            reason = reason == null ? "" : reason.trim();
            recommendedAction = recommendedAction == null ? "" : recommendedAction.trim();
        }
    }
}
