package com.jiakao.ydt.agent.dashboard;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * SPEC-04 FR-04-10 / §13.3 / AC-04-12：面向非管理员与管理员经营概览的结构化业务看板视图模型。
 *
 * <p>核心约束：</p>
 * <ul>
 *   <li>{@code metricCards} 与 {@code chartSeries} 的全部数值均 100% 由服务端确定性事实直接装配，
 *       严禁交由大语言模型心算或改写；</li>
 *   <li>所有展示文案统一经过 {@link RoleAgentSensitiveDataPolicy#redactModelText(String)} 脱敏；</li>
 *   <li>{@code plainActions} 上限 3 条，避免与正文重复堆叠；</li>
 *   <li>{@code quickActions} 与 {@code HighlightItem.actionRoute} 仅允许白名单只读路由与白名单查询参数。</li>
 * </ul>
 */
public record BusinessDashboardView(
        StatusBadge statusBadge,
        List<MetricCard> metricCards,
        List<ChartSeries> chartSeries,
        List<HighlightItem> highlights,
        List<String> plainActions,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ActionRoute> quickActions) {

    public static final int MAX_PLAIN_ACTIONS = 3;
    public static final int MAX_QUICK_ACTIONS = 3;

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
    public static final String CHART_LINE_TREND = "line-trend";

    public static final String HIGHLIGHT_HIGH = "HIGH";
    public static final String HIGHLIGHT_MEDIUM = "MEDIUM";
    public static final String HIGHLIGHT_LOW = "LOW";

    private static final Set<String> VALID_BADGE_LEVELS = Set.of(
            LEVEL_GOOD, LEVEL_ATTENTION, LEVEL_WARNING, LEVEL_NO_DATA);
    private static final Set<String> VALID_TONES = Set.of(
            TONE_GOOD, TONE_INFO, TONE_WARNING, TONE_DANGER, TONE_NEUTRAL);
    private static final Set<String> VALID_CHART_TYPES = Set.of(
            CHART_HORIZONTAL_BAR, CHART_RISK_SEGMENT, CHART_LINE_TREND);
    private static final Set<String> VALID_HIGHLIGHT_LEVELS = Set.of(
            HIGHLIGHT_HIGH, HIGHLIGHT_MEDIUM, HIGHLIGHT_LOW);
    private static final Set<String> ALLOWED_ACTION_PATHS = Set.of(
            "/app/wrong-book", "/app/mock-exam", "/app/mock-records", "/app/exam-reg", "/app/appointments",
            "/app/my-students", "/app/trainings", "/app/users", "/app/enrollments", "/app/dashboard");
    private static final Set<String> ALLOWED_ACTION_QUERY_KEYS = Set.of(
            "subject", "chapter", "mode", "status", "keyword", "count");
    private static final Set<String> VALID_REMIND_TARGET_TYPES = Set.of("STUDENT", "COACH");

    public BusinessDashboardView {
        statusBadge = statusBadge == null
                ? new StatusBadge(LEVEL_NO_DATA, "暂无数据", "当前暂无可分析的业务数据")
                : statusBadge;
        metricCards = metricCards == null ? List.of() : List.copyOf(metricCards);
        chartSeries = chartSeries == null ? List.of() : List.copyOf(chartSeries);
        highlights = highlights == null ? List.of() : List.copyOf(highlights);
        plainActions = normalizePlainActions(plainActions);
        quickActions = normalizeQuickActions(quickActions);
    }

    /** 兼容构造器（v1 历史与既有调用方）：不含快捷直达路由列表。 */
    public BusinessDashboardView(
            StatusBadge statusBadge,
            List<MetricCard> metricCards,
            List<ChartSeries> chartSeries,
            List<HighlightItem> highlights,
            List<String> plainActions) {
        this(statusBadge, metricCards, chartSeries, highlights, plainActions, List.of());
    }

    public record ActionRoute(String path, Map<String, String> query, String label) {
        public ActionRoute {
            String trimmedPath = path == null ? "" : path.trim();
            if (!ALLOWED_ACTION_PATHS.contains(trimmedPath)) {
                throw new IllegalArgumentException("Disallowed ActionRoute path: " + sanitize(trimmedPath, 64));
            }
            path = trimmedPath;
            query = sanitizeQuery(query);
            label = sanitize(label, 32);
        }

        public static ActionRoute safeOrNull(String path, Map<String, String> query, String label) {
            if (path == null) {
                return null;
            }
            String trimmedPath = path.trim();
            if (!ALLOWED_ACTION_PATHS.contains(trimmedPath)) {
                return null;
            }
            return new ActionRoute(trimmedPath, query, label);
        }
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

    public record ChartSeries(
            String type,
            String title,
            List<ChartItem> items,
            @JsonInclude(JsonInclude.Include.NON_NULL) Double referenceValue,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) String referenceLabel) {
        public ChartSeries {
            String normalizedType = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
            type = VALID_CHART_TYPES.contains(normalizedType) ? normalizedType : CHART_HORIZONTAL_BAR;
            title = sanitize(title, 64);
            items = items == null ? List.of() : List.copyOf(items);
            referenceValue = (referenceValue != null && Double.isFinite(referenceValue)) ? referenceValue : null;
            referenceLabel = sanitize(referenceLabel, 48);
        }

        /** 兼容构造器（v1 历史与既有调用方）：不含参考线数值与标签。 */
        public ChartSeries(String type, String title, List<ChartItem> items) {
            this(type, title, items, null, "");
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

    public record RemindTarget(
            String targetType,
            Long targetId,
            String targetName,
            String ruleCode,
            String defaultTitle,
            String defaultContent) {
        public RemindTarget {
            String normalizedType = targetType == null ? "" : targetType.trim().toUpperCase(Locale.ROOT);
            if (!VALID_REMIND_TARGET_TYPES.contains(normalizedType)) {
                throw new IllegalArgumentException("Disallowed RemindTarget targetType: " + sanitize(normalizedType, 16));
            }
            if (targetId == null || targetId <= 0) {
                throw new IllegalArgumentException("RemindTarget targetId must be positive");
            }
            targetType = normalizedType;
            targetName = sanitize(targetName, 64);
            ruleCode = sanitize(ruleCode, 64);
            defaultTitle = sanitize(defaultTitle, 128);
            defaultContent = sanitize(defaultContent, 512);
        }

        public static RemindTarget safeOrNull(
                String targetType,
                Long targetId,
                String targetName,
                String ruleCode,
                String defaultTitle,
                String defaultContent) {
            if (targetType == null || targetId == null || targetId <= 0) {
                return null;
            }
            String normalizedType = targetType.trim().toUpperCase(Locale.ROOT);
            if (!VALID_REMIND_TARGET_TYPES.contains(normalizedType)) {
                return null;
            }
            return new RemindTarget(normalizedType, targetId, targetName, ruleCode, defaultTitle, defaultContent);
        }
    }

    public record HighlightItem(
            String title,
            String level,
            String levelLabel,
            String reason,
            String action,
            @JsonInclude(JsonInclude.Include.NON_NULL) ActionRoute actionRoute,
            @JsonInclude(JsonInclude.Include.NON_NULL) RemindTarget remindTarget) {
        public HighlightItem {
            title = sanitize(title, 64);
            String normalizedLevel = level == null ? "" : level.trim().toUpperCase(Locale.ROOT);
            level = VALID_HIGHLIGHT_LEVELS.contains(normalizedLevel) ? normalizedLevel : HIGHLIGHT_LOW;
            levelLabel = sanitize(levelLabel, 24);
            reason = sanitize(reason, 120);
            action = sanitize(action, 120);
        }

        /** 兼容构造器（v1 历史与既有调用方）：不含直达只读路由与提醒目标。 */
        public HighlightItem(String title, String level, String levelLabel, String reason, String action) {
            this(title, level, levelLabel, reason, action, null, null);
        }

        /** 兼容构造器（学员端 v2）：含直达只读路由、不含提醒目标。 */
        public HighlightItem(
                String title, String level, String levelLabel, String reason, String action, ActionRoute actionRoute) {
            this(title, level, levelLabel, reason, action, actionRoute, null);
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

    private static List<ActionRoute> normalizeQuickActions(List<ActionRoute> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<RouteKey, ActionRoute> dedup = new LinkedHashMap<>();
        for (ActionRoute item : raw) {
            if (item == null) {
                continue;
            }
            RouteKey key = new RouteKey(item.path(), item.query());
            dedup.putIfAbsent(key, item);
            if (dedup.size() >= MAX_QUICK_ACTIONS) {
                break;
            }
        }
        return dedup.isEmpty() ? List.of() : List.copyOf(dedup.values());
    }

    private static Map<String, String> sanitizeQuery(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> filtered = new TreeMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            if (!ALLOWED_ACTION_QUERY_KEYS.contains(key)) {
                continue;
            }
            String cleanVal = sanitize(entry.getValue(), 64);
            if (!cleanVal.isEmpty()) {
                filtered.put(key, cleanVal);
            }
        }
        return filtered.isEmpty() ? Map.of() : Collections.unmodifiableMap(filtered);
    }

    private record RouteKey(String path, Map<String, String> query) {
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
