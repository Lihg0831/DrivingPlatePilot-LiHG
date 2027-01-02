package com.jiakao.ydt.agent.dashboard.strategy;

import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Admin governance dashboard builder (v1 and v2). Strictly aggregate-only, zero PII.
 */
public final class AdminDashboardBuilder {

    private static final Set<String> DATA_QUALITY_CATEGORIES = Set.of(
            "student_without_school", "student_without_coach",
            "stale_enrollment", "stale_enrollment_total", "rag_index_status");

    private static final Set<String> AI_GOV_CATEGORIES = Set.of(
            "ai_request_status", "ai_degraded",
            "ai_request_total", "ai_failure_total", "ai_degraded_total");

    public BusinessDashboardView assembleV1(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        List<RoleAgentFactRows.AggregateRow> aggregates = facts.aggregates().stream()
                .filter(Objects::nonNull)
                .filter(r -> !"stale_threshold_days".equalsIgnoreCase(r.category()))
                .toList();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        for (RoleAgentFactRows.AggregateRow row : selectAdminHeadlineMetrics(aggregates)) {
            cards.add(DashboardAssemblerSupport.metricCardFromAggregate(row, "admin_kpi_" + cards.size()));
            if (cards.size() >= 4) {
                break;
            }
        }

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> qualityAggs = aggregates.stream()
                .filter(r -> DATA_QUALITY_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> aiAggs = aggregates.stream()
                .filter(r -> AI_GOV_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> otherAggs = aggregates.stream()
                .filter(r -> !DATA_QUALITY_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !AI_GOV_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();

        if (!otherAggs.isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("平台核心指标分布", otherAggs));
        }
        if (!qualityAggs.isEmpty() && charts.size() < 2) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
        }
        if (!aiAggs.isEmpty() && charts.size() < 2) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
        }

        List<DashboardAssemblerSupport.RankedHighlight> ranked = new ArrayList<>();
        int seq = 0;
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (row.count() <= 0) {
                continue;
            }
            String level = DashboardAssemblerSupport.classifyAggregateSeverity(row);
            String title = DashboardAssemblerSupport.aggregateDisplayName(row);
            String unit = AggregateLabelCatalog.unitForCategory(row.category());
            ranked.add(new DashboardAssemblerSupport.RankedHighlight(
                    seq++, level, new BusinessDashboardView.HighlightItem(
                    title,
                    level,
                    DashboardAssemblerSupport.highlightLabel(level, "高风险", "需复核", "常规观察"),
                    "当前统计数量 " + row.count() + " " + unit,
                    BusinessDashboardView.HIGHLIGHT_LOW.equals(level)
                            ? "按常规周期复核「" + title + "」聚合指标"
                            : "人工复核「" + title + "」对应异常规模与处理进度")));
        }
        List<BusinessDashboardView.HighlightItem> highlights =
                DashboardAssemblerSupport.sortAndLimitHighlights(ranked);

        boolean hasHigh = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_HIGH.equals(h.level()));
        boolean hasMedium = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(h.level()));

        BusinessDashboardView.StatusBadge badge;
        if (hasHigh) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING, "存在平台高优先治理项",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, "平台聚合指标发现异常项，建议优先人工复核"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "平台有待复核事项",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "平台整体运行可控，存在待处理或异常聚合项需定期复核"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "平台运行整体平稳",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, "平台核心聚合指标运行平稳，保持周期巡检即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add(highlights.get(0).action());
        }
        fallbackActions.add("定期巡检平台报名、数据质量与 AI 运行状态聚合指标");

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    public BusinessDashboardView assembleV2(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            AdminGovernanceReport report,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        RoleAgentAnalysisType effectiveType = analysisType == null
                ? RoleAgentAnalysisType.PLATFORM_PULSE : analysisType;
        List<RoleAgentFactRows.AggregateRow> aggregates = (facts == null || facts.aggregates() == null)
                ? List.of()
                : facts.aggregates().stream()
                .filter(Objects::nonNull)
                .filter(r -> !"stale_threshold_days".equalsIgnoreCase(r.category()))
                .toList();

        List<BusinessDashboardView.MetricCard> cards = selectAdminV2HeadlineCards(effectiveType, aggregates, report);
        List<BusinessDashboardView.ChartSeries> charts = buildAdminV2Charts(effectiveType, aggregates);

        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        if (report != null) {
            for (AdminGovernanceReport.AdminFinding f : report.findings()) {
                if (highlights.size() >= DashboardAssemblerSupport.MAX_HIGHLIGHTS) {
                    break;
                }
                String levelLabel = DashboardAssemblerSupport.highlightLabel(f.severity(), "高风险", "需复核", "常规观察");
                highlights.add(new BusinessDashboardView.HighlightItem(
                        f.title(),
                        f.severity(),
                        levelLabel,
                        f.reason(),
                        f.recommendedAction()));
            }
        }

        boolean hasHigh = report != null && report.hasHighRisk();
        boolean hasMedium = report != null && report.hasMediumRisk();
        BusinessDashboardView.StatusBadge badge;
        if (aggregates.isEmpty() && highlights.isEmpty()) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA, "暂无分析数据",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, "当前统计周期内暂无可分析的平台聚合数据"));
        } else if (hasHigh) {
            String badgeLabel = switch (effectiveType) {
                case DATA_QUALITY_REVIEW -> "存在数据质量高危项";
                case AI_GOVERNANCE_REVIEW -> "存在 AI 服务异常项";
                default -> "存在平台高优先治理项";
            };
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    badgeLabel,
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "检出 " + report.highCount() + " 项高优先治理事项，建议优先人工复核"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "平台有待复核事项",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "整体运行可控，存在 " + report.mediumCount() + " 项待复核事项需定期跟进"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "平台运行整体平稳",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "各项核心聚合指标运行平稳，保持周期巡检即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add(highlights.get(0).action());
        }
        if (highlights.size() > 1 && !highlights.get(1).action().equals(fallbackActions.get(0))) {
            fallbackActions.add(highlights.get(1).action());
        }
        if (fallbackActions.size() < 2) {
            fallbackActions.add("定期巡检" + (report == null ? "平台聚合指标" : report.analysisLabel() + "核心指标"));
        }

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    private List<BusinessDashboardView.MetricCard> selectAdminV2HeadlineCards(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.AggregateRow> aggregates,
            AdminGovernanceReport report) {
        List<String> preferred = switch (analysisType) {
            case DATA_QUALITY_REVIEW -> List.of(
                    "student_without_school", "student_without_coach",
                    "stale_enrollment_total", "stale_enrollment");
            case AI_GOVERNANCE_REVIEW -> List.of(
                    "ai_request_total", "ai_failure_total",
                    "ai_degraded_total", "ai_degraded_rate",
                    "rag_index_status", "question_count");
            default -> List.of(
                    "enrollment_total", "school_count",
                    "ai_request_total", "ai_failure_total",
                    "stale_enrollment_total", "student_without_school", "student_without_coach");
        };
        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        Set<RoleAgentFactRows.AggregateRow> used = new LinkedHashSet<>();

        for (String category : preferred) {
            for (RoleAgentFactRows.AggregateRow row : aggregates) {
                if (used.contains(row)) {
                    continue;
                }
                if (category.equalsIgnoreCase(row.category())) {
                    cards.add(DashboardAssemblerSupport.metricCardFromAggregate(row, "admin_v2_kpi_" + cards.size()));
                    used.add(row);
                    break;
                }
            }
            if (cards.size() >= 4) {
                return cards;
            }
        }
        if (report != null && cards.size() < 4 && analysisType == RoleAgentAnalysisType.DATA_QUALITY_REVIEW
                && report.staleThresholdDays() != null) {
            cards.add(new BusinessDashboardView.MetricCard(
                    "admin_v2_kpi_threshold", "滞留判定阈值",
                    String.valueOf(report.staleThresholdDays()), "天",
                    BusinessDashboardView.TONE_INFO, "长期未更新报名判定标准"));
        }
        if (report != null && cards.size() < 4) {
            for (AdminGovernanceReport.DerivedMetric dm : report.derivedMetrics()) {
                if (cards.size() >= 4) {
                    break;
                }
                boolean alreadyShown = cards.stream().anyMatch(c -> c.label().equals(dm.label()));
                if (alreadyShown) {
                    continue;
                }
                String displayVal = dm.valueText().endsWith("%")
                        ? dm.valueText().substring(0, dm.valueText().length() - 1)
                        : dm.valueText();
                String tone = BusinessDashboardView.HIGHLIGHT_HIGH.equals(dm.severity())
                        ? BusinessDashboardView.TONE_DANGER
                        : (BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(dm.severity())
                        ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                cards.add(new BusinessDashboardView.MetricCard(
                        "admin_v2_derived_" + dm.code(), dm.label(), displayVal, dm.unit(),
                        tone, "服务端实时派生统计"));
            }
        }
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (cards.size() >= 4) {
                break;
            }
            if (used.add(row)) {
                cards.add(DashboardAssemblerSupport.metricCardFromAggregate(row, "admin_v2_kpi_" + cards.size()));
            }
        }
        return cards;
    }

    private List<BusinessDashboardView.ChartSeries> buildAdminV2Charts(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.AggregateRow> aggregates) {
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> qualityAggs = aggregates.stream()
                .filter(r -> DATA_QUALITY_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> aiAggs = aggregates.stream()
                .filter(r -> AI_GOV_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> coreAggs = aggregates.stream()
                .filter(r -> !DATA_QUALITY_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !AI_GOV_CATEGORIES.contains(DashboardAssemblerSupport.normalizeLower(r.category()))
                        && !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();

        if (analysisType == RoleAgentAnalysisType.DATA_QUALITY_REVIEW) {
            if (!qualityAggs.isEmpty()) {
                charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
            }
            if (!coreAggs.isEmpty() && charts.size() < 2) {
                charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("关联业务分布", coreAggs));
            }
            return charts;
        }
        if (analysisType == RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW) {
            if (!aiAggs.isEmpty()) {
                charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
            }
            if (!qualityAggs.isEmpty() && charts.size() < 2) {
                charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("知识库与质量状态", qualityAggs));
            }
            return charts;
        }
        if (!coreAggs.isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("平台核心指标分布", coreAggs));
        }
        if (!qualityAggs.isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
        }
        if (!aiAggs.isEmpty() && charts.size() < 3) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
        }
        return charts;
    }

    private List<RoleAgentFactRows.AggregateRow> selectAdminHeadlineMetrics(List<RoleAgentFactRows.AggregateRow> rows) {
        List<String> preferredCategories = List.of(
                "enrollment_total", "school_count", "school_onboarding",
                "coach_count", "coach_onboarding", "ai_request_total",
                "ai_failure_total", "ai_degraded_total",
                "stale_enrollment_total", "student_without_school", "student_without_coach");
        List<RoleAgentFactRows.AggregateRow> selected = new ArrayList<>();
        Set<RoleAgentFactRows.AggregateRow> used = new LinkedHashSet<>();

        Set<String> coveredDomains = new LinkedHashSet<>();
        for (String preferred : preferredCategories) {
            if ("school_onboarding".equals(preferred) && coveredDomains.contains("school_count")) {
                continue;
            }
            if ("coach_onboarding".equals(preferred) && coveredDomains.contains("coach_count")) {
                continue;
            }
            for (RoleAgentFactRows.AggregateRow row : rows) {
                if (used.contains(row)) {
                    continue;
                }
                if (preferred.equalsIgnoreCase(row.category())) {
                    selected.add(row);
                    used.add(row);
                    coveredDomains.add(preferred);
                    break;
                }
            }
            if (selected.size() >= 4) {
                return selected;
            }
        }
        for (RoleAgentFactRows.AggregateRow row : rows) {
            if (used.add(row)) {
                selected.add(row);
                if (selected.size() >= 4) {
                    break;
                }
            }
        }
        return selected;
    }
}
