package com.jiakao.ydt.agent.dashboard;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SPEC-04 FR-04-10 / §13.3 / AC-04-12：面向非管理员与管理员经营概览的结构化业务看板视图模型。
 *
 * <p>核心约束：</p>
 * <ul>
 *   <li>{@code metricCards} 与 {@code chartSeries} 的全部数值均 100% 由服务端确定性事实直接装配，
 *       严禁交由大语言模型心算或改写；</li>
 *   <li>所有展示文案统一经过 {@link RoleAgentSensitiveDataPolicy#redactModelText(String)} 脱敏；</li>
 *   <li>{@code plainActions} 上限 3 条，避免与正文重复堆叠。</li>
 * </ul>
 */
public record BusinessDashboardView(
        StatusBadge statusBadge,
        List<MetricCard> metricCards,
        List<ChartSeries> chartSeries,
        List<HighlightItem> highlights,
        List<String> plainActions) {

    public static final int MAX_PLAIN_ACTIONS = 3;

    public static final String LEVEL_GOOD = "GOOD";
    public static final String LEVEL_ATTENTION = "ATTENTION";
    public static final String LEVEL_WARNING = "WARNING";
    public static final String LEVEL_NO_DATA = "NO_DATA";

    public static final String TONE_GOOD = "good";
    public static final String TONE_INFO = "info";
    public static final String TONE_WARNING = "warning";
    public static final String TONE_DANGER = "danger";
    public static final String TONE_NEUTRAL = "neutral";

    public static final String CHART_HORIZONTAL_BAR = "horizontal-bar";
    public static final String CHART_RISK_SEGMENT = "risk-segment";

    public static final String HIGHLIGHT_HIGH = "HIGH";
    public static final String HIGHLIGHT_MEDIUM = "MEDIUM";
    public static final String HIGHLIGHT_LOW = "LOW";

    private static final Set<String> VALID_BADGE_LEVELS = Set.of(
            LEVEL_GOOD, LEVEL_ATTENTION, LEVEL_WARNING, LEVEL_NO_DATA);
    private static final Set<String> VALID_TONES = Set.of(
            TONE_GOOD, TONE_INFO, TONE_WARNING, TONE_DANGER, TONE_NEUTRAL);
    private static final Set<String> VALID_CHART_TYPES = Set.of(
            CHART_HORIZONTAL_BAR, CHART_RISK_SEGMENT);
    private static final Set<String> VALID_HIGHLIGHT_LEVELS = Set.of(
            HIGHLIGHT_HIGH, HIGHLIGHT_MEDIUM, HIGHLIGHT_LOW);

    public BusinessDashboardView {
        statusBadge = statusBadge == null
                ? new StatusBadge(LEVEL_NO_DATA, "暂无数据", "当前暂无可分析的业务数据")
                : statusBadge;
        metricCards = metricCards == null ? List.of() : List.copyOf(metricCards);
        chartSeries = chartSeries == null ? List.of() : List.copyOf(chartSeries);
        highlights = highlights == null ? List.of() : List.copyOf(highlights);
        plainActions = normalizePlainActions(plainActions);
    }

    public record StatusBadge(String level, String label, String headline) {
        public StatusBadge {
            String normalizedLevel = level == null ? "" : level.trim().toUpperCase(Locale.ROOT);
            level = VALID_BADGE_LEVELS.contains(normalizedLevel) ? normalizedLevel : LEVEL_ATTENTION;
            label = sanitize(label, 32);
            headline = sanitize(headline, 80);
        }
    }

    public record MetricCard(String key, String label, String value, String unit, String tone, String hint) {
        public MetricCard {
            key = sanitize(key, 64);
            label = sanitize(label, 48);
            value = sanitize(value, 48);
            unit = sanitize(unit, 16);
            String normalizedTone = tone == null ? "" : tone.trim().toLowerCase(Locale.ROOT);
            tone = VALID_TONES.contains(normalizedTone) ? normalizedTone : TONE_NEUTRAL;
            hint = sanitize(hint, 80);
        }
    }

    public record ChartSeries(String type, String title, List<ChartItem> items) {
        public ChartSeries {
            String normalizedType = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
            type = VALID_CHART_TYPES.contains(normalizedType) ? normalizedType : CHART_HORIZONTAL_BAR;
            title = sanitize(title, 64);
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record ChartItem(String label, Number value, String unit, Double ratio, String tone) {
        public ChartItem {
            label = sanitize(label, 64);
            value = value == null ? 0 : value;
            unit = sanitize(unit, 16);
            ratio = ratio == null ? 0.0 : Math.max(0.0, Math.min(1.0, ratio));
            String normalizedTone = tone == null ? "" : tone.trim().toLowerCase(Locale.ROOT);
            tone = VALID_TONES.contains(normalizedTone) ? normalizedTone : TONE_INFO;
        }
    }

    public record HighlightItem(String title, String level, String levelLabel, String reason, String action) {
        public HighlightItem {
            title = sanitize(title, 64);
            String normalizedLevel = level == null ? "" : level.trim().toUpperCase(Locale.ROOT);
            level = VALID_HIGHLIGHT_LEVELS.contains(normalizedLevel) ? normalizedLevel : HIGHLIGHT_LOW;
            levelLabel = sanitize(levelLabel, 24);
            reason = sanitize(reason, 120);
            action = sanitize(action, 120);
        }
    }

    private static List<String> normalizePlainActions(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> dedup = new LinkedHashSet<>();
        for (String item : raw) {
            String clean = sanitize(item, 120);
            if (!clean.isEmpty()) {
                dedup.add(clean);
                if (dedup.size() >= MAX_PLAIN_ACTIONS) {
                    break;
                }
            }
        }
        return List.copyOf(new ArrayList<>(dedup));
    }

    static String sanitize(String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.codePointCount(0, redacted.length()) <= maxCodePoints) {
            return redacted;
        }
        return redacted.substring(0, redacted.offsetByCodePoints(0, maxCodePoints));
    }
}
