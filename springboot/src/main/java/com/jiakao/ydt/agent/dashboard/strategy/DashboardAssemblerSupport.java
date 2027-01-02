package com.jiakao.ydt.agent.dashboard.strategy;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Shared deterministic formatting, chart aggregation, and severity helpers for dashboard builders.
 */
public final class DashboardAssemblerSupport {

    public static final int MAX_CHART_ITEMS = 6;
    public static final int MAX_HIGHLIGHTS = 8;

    private static final Map<String, Integer> LEVEL_RANK = Map.of(
            BusinessDashboardView.HIGHLIGHT_HIGH, 0,
            BusinessDashboardView.HIGHLIGHT_MEDIUM, 1,
            BusinessDashboardView.HIGHLIGHT_LOW, 2);

    public record RankedHighlight(int sequence, String level, BusinessDashboardView.HighlightItem item) {
    }

    private DashboardAssemblerSupport() {
    }

    public static BusinessDashboardView.MetricCard metricCardFromAggregate(RoleAgentFactRows.AggregateRow row, String key) {
        String catLabel = categoryLabel(row.category());
        String valLabel = valueLabel(row.category(), row.value());
        boolean isRate = isRateValue(row.value());
        String displayValue = isRate ? row.value().replace("%", "") : String.valueOf(row.count());
        String unit = isRate ? "%" : AggregateLabelCatalog.unitForCategory(row.category());
        String normCat = normalizeLower(row.category());
        boolean totalLike = normCat.endsWith("_total") || normCat.endsWith("_count");
        String label = isRate || AggregateLabelCatalog.isAllBucketValue(row.value())
                || valLabel.isBlank() || totalLike || catLabel.contains(valLabel)
                ? catLabel
                : catLabel + "·" + valLabel;
        String severity = classifyAggregateSeverity(row);
        String tone = switch (severity) {
            case BusinessDashboardView.HIGHLIGHT_HIGH -> BusinessDashboardView.TONE_DANGER;
            case BusinessDashboardView.HIGHLIGHT_MEDIUM -> BusinessDashboardView.TONE_WARNING;
            default -> BusinessDashboardView.TONE_INFO;
        };
        return new BusinessDashboardView.MetricCard(key, label, displayValue, unit, tone, "服务端实时聚合统计");
    }

    public static BusinessDashboardView.ChartSeries horizontalBarFromCountMap(
            String title, Map<String, Integer> counts, String unit) {
        List<Map.Entry<String, Integer>> sorted = sortedCountEntries(counts);
        long total = sorted.stream().mapToLong(e -> e.getValue().longValue()).sum();
        List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<String, Integer> entry : sorted) {
            int v = entry.getValue();
            String tone = v >= 10 ? BusinessDashboardView.TONE_DANGER
                    : (v >= 5 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
            items.add(new BusinessDashboardView.ChartItem(
                    entry.getKey(), v, unit, ratio(v, total), tone));
            if (++idx >= MAX_CHART_ITEMS) {
                break;
            }
        }
        return new BusinessDashboardView.ChartSeries(BusinessDashboardView.CHART_HORIZONTAL_BAR, title, items);
    }

    public static List<Map.Entry<String, Integer>> sortedCountEntries(Map<String, Integer> counts) {
        if (counts == null || counts.isEmpty()) {
            return List.of();
        }
        return counts.entrySet().stream()
                .filter(e -> e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList();
    }

    public static BusinessDashboardView.ChartSeries horizontalBarFromAggregates(
            String title, List<RoleAgentFactRows.AggregateRow> rows) {
        long total = rows.stream().mapToLong(r -> Math.max(0L, r.count())).sum();
        long denom = Math.max(1L, total);
        List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
        for (RoleAgentFactRows.AggregateRow row : rows) {
            String label = aggregateDisplayName(row);
            String severity = classifyAggregateSeverity(row);
            String tone = switch (severity) {
                case BusinessDashboardView.HIGHLIGHT_HIGH -> BusinessDashboardView.TONE_DANGER;
                case BusinessDashboardView.HIGHLIGHT_MEDIUM -> BusinessDashboardView.TONE_WARNING;
                default -> isPositiveValue(row.value()) ? BusinessDashboardView.TONE_GOOD : BusinessDashboardView.TONE_INFO;
            };
            String unit = AggregateLabelCatalog.unitForCategory(row.category());
            items.add(new BusinessDashboardView.ChartItem(
                    label, row.count(), unit, ratio(row.count(), denom), tone));
        }
        return new BusinessDashboardView.ChartSeries(BusinessDashboardView.CHART_HORIZONTAL_BAR, title, items);
    }

    public static String classifyAggregateSeverity(RoleAgentFactRows.AggregateRow row) {
        String cat = normalizeLower(row.category());
        String val = row.value() == null ? "" : row.value().trim().toUpperCase(Locale.ROOT);
        if (row.count() <= 0) {
            return BusinessDashboardView.HIGHLIGHT_LOW;
        }
        if ("student_without_school".equals(cat) || "student_without_coach".equals(cat)
                || "stale_enrollment".equals(cat) || "stale_enrollment_total".equals(cat)
                || "ai_failure_total".equals(cat)
                || "FAILED".equals(val) || "ERROR".equals(val) || "MISSING".equals(val) || "TIMEOUT".equals(val)) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if ("PENDING".equals(val) || "DEGRADED".equals(val) || "REJECTED".equals(val)
                || ("ai_degraded".equals(cat) && !"NORMAL".equals(val) && !"0".equals(val) && !"NONE".equals(val))
                || "ai_degraded_total".equals(cat)) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        return BusinessDashboardView.HIGHLIGHT_LOW;
    }

    public static boolean isPositiveValue(String value) {
        if (value == null) {
            return false;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        return "ACTIVE".equals(upper) || "APPROVED".equals(upper) || "PASSED".equals(upper)
                || "SUCCEEDED".equals(upper) || "SUCCESS".equals(upper) || "NORMAL".equals(upper)
                || "COMPLETED".equals(upper) || "READY".equals(upper) || "INDEXED".equals(upper)
                || "ENABLED".equals(upper) || "1".equals(upper);
    }

    public static String aggregateDisplayName(RoleAgentFactRows.AggregateRow row) {
        return AggregateLabelCatalog.displayAggregateNameForDashboard(row);
    }

    public static String categoryLabel(String category) {
        return AggregateLabelCatalog.displayCategory(category);
    }

    public static String valueLabel(String category, String value) {
        return AggregateLabelCatalog.displayValue(category, value);
    }

    public static boolean isRateValue(String value) {
        return value != null && value.trim().endsWith("%");
    }

    public static String highlightLabel(String level, String high, String medium, String low) {
        return switch (level) {
            case BusinessDashboardView.HIGHLIGHT_HIGH -> high;
            case BusinessDashboardView.HIGHLIGHT_MEDIUM -> medium;
            default -> low;
        };
    }

    public static List<BusinessDashboardView.HighlightItem> sortAndLimitHighlights(List<RankedHighlight> ranked) {
        return ranked.stream()
                .sorted(Comparator.comparingInt((RankedHighlight h) -> LEVEL_RANK.getOrDefault(h.level(), 2))
                        .thenComparingInt(RankedHighlight::sequence))
                .limit(MAX_HIGHLIGHTS)
                .map(RankedHighlight::item)
                .toList();
    }

    public static String pickHeadline(String verifiedHeadline, String deterministicFallback) {
        if (verifiedHeadline != null && !verifiedHeadline.isBlank()) {
            return RoleAgentSensitiveDataPolicy.redactModelText(verifiedHeadline).trim();
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(deterministicFallback).trim();
    }

    public static List<String> resolveStudentPlainActions(List<String> verified, List<String> fallback) {
        List<String> chosen = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (verified != null) {
            for (String item : verified) {
                if (item != null && !item.isBlank()) {
                    String clean = RoleAgentSensitiveDataPolicy.redactModelText(item).trim();
                    if (seen.add(clean)) {
                        chosen.add(clean);
                    }
                    if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                        return List.copyOf(chosen);
                    }
                }
            }
        }
        if (fallback != null) {
            for (String item : fallback) {
                if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                    break;
                }
                if (item != null && !item.isBlank()) {
                    String clean = RoleAgentSensitiveDataPolicy.redactModelText(item).trim();
                    if (seen.add(clean)) {
                        chosen.add(clean);
                    }
                }
            }
        }
        return List.copyOf(chosen);
    }

    public static List<String> resolvePlainActions(List<String> verified, List<String> fallback) {
        List<String> chosen = new ArrayList<>();
        if (verified != null) {
            for (String item : verified) {
                if (item != null && !item.isBlank()) {
                    chosen.add(RoleAgentSensitiveDataPolicy.redactModelText(item).trim());
                    if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                        return List.copyOf(chosen);
                    }
                }
            }
        }
        if (!chosen.isEmpty()) {
            return List.copyOf(chosen);
        }
        return fallback == null ? List.of() : fallback.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> RoleAgentSensitiveDataPolicy.redactModelText(s).trim())
                .limit(BusinessDashboardView.MAX_PLAIN_ACTIONS)
                .toList();
    }

    public static String safeName(String name) {
        if (name == null || name.isBlank()) {
            return "未命名对象";
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(name).trim();
    }

    public static String normalizeLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    public static String formatDoubleVerbatim(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        BigDecimal bd = BigDecimal.valueOf(value)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        if (bd.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return bd.toPlainString();
    }

    public static double ratio(long part, long total) {
        if (part <= 0 || total <= 0) {
            return 0.0;
        }
        return BigDecimal.valueOf((double) part / (double) total)
                .setScale(4, RoundingMode.HALF_UP)
                .doubleValue();
    }
}
