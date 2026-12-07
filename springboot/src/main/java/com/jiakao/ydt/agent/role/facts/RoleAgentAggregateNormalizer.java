package com.jiakao.ydt.agent.role.facts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SPEC-02A FR-2A-02 / §6:
 * Deduplicates aggregate rows by stable key (category + "\u0000" + normalizedValue),
 * orders deterministically by priority rank -> category -> value,
 * and truncates by whole category when exceeding capacity while preserving high-priority
 * data-quality alerts (never silently dropping ADMIN_DATA_QUALITY).
 */
public final class RoleAgentAggregateNormalizer {

    private RoleAgentAggregateNormalizer() {
    }

    public record Result(
            List<RoleAgentFactRows.AggregateRow> rows,
            boolean truncated,
            List<String> omittedCategories,
            int omittedCount
    ) {
        public String truncationCaveat() {
            if (!truncated) {
                return null;
            }
            if (omittedCategories.isEmpty()) {
                return "聚合事实超过安全上限，已截取，仅保留前" + rows.size() + "条（省略" + omittedCount + "条）。";
            }
            return "聚合事实超过安全上限，已截取，仅保留前" + rows.size() + "条，省略类别："
                    + String.join("、", omittedCategories) + "（共" + omittedCount + "条）。";
        }
    }

    public static Result normalize(List<RoleAgentFactRows.AggregateRow> rawRows, int maxRows) {
        if (rawRows == null || rawRows.isEmpty()) {
            return new Result(List.of(), false, List.of(), 0);
        }

        // 1. Deduplicate by stable key (category + "\u0000" + normalizedValue) BEFORE capacity check
        Map<String, RoleAgentFactRows.AggregateRow> deduped = new LinkedHashMap<>();
        for (RoleAgentFactRows.AggregateRow row : rawRows) {
            if (row == null) {
                continue;
            }
            String key = dedupeKey(row.category(), row.value());
            deduped.putIfAbsent(key, row);
        }

        List<RoleAgentFactRows.AggregateRow> unique = new ArrayList<>(deduped.values());
        if (unique.size() <= maxRows) {
            return new Result(List.copyOf(unique), false, List.of(), 0);
        }

        // 2. When capacity is exceeded, sort deterministically by priority -> category -> value
        unique.sort(Comparator
                .comparingInt((RoleAgentFactRows.AggregateRow r) -> priorityRank(r.category()))
                .thenComparingInt(r -> canonicalCategoryOrder(r.category()))
                .thenComparing(r -> safeKey(r.category()))
                .thenComparing(r -> normalizeValue(r.value()))
                .thenComparing(Comparator.comparingLong(RoleAgentFactRows.AggregateRow::count).reversed()));

        // 3. Whole-category priority truncation
        Map<String, List<RoleAgentFactRows.AggregateRow>> byCategory = new LinkedHashMap<>();
        for (RoleAgentFactRows.AggregateRow row : unique) {
            byCategory.computeIfAbsent(safeKey(row.category()), k -> new ArrayList<>()).add(row);
        }

        List<RoleAgentFactRows.AggregateRow> kept = new ArrayList<>(maxRows);
        List<String> omittedCategories = new ArrayList<>();
        int omittedCount = 0;

        for (Map.Entry<String, List<RoleAgentFactRows.AggregateRow>> entry : byCategory.entrySet()) {
            List<RoleAgentFactRows.AggregateRow> block = entry.getValue();
            if (kept.size() + block.size() <= maxRows) {
                kept.addAll(block);
            } else if (kept.isEmpty() && block.size() > maxRows) {
                // Single category alone exceeds capacity: keep top maxRows and report remainder
                kept.addAll(block.subList(0, maxRows));
                omittedCategories.add(entry.getKey());
                omittedCount += block.size() - maxRows;
            } else {
                omittedCategories.add(entry.getKey());
                omittedCount += block.size();
            }
        }

        return new Result(List.copyOf(kept), true, List.copyOf(omittedCategories), omittedCount);
    }

    public static String dedupeKey(String category, String value) {
        return safeKey(category) + "\u0000" + normalizeValue(value);
    }

    public static int priorityRank(String category) {
        String c = safeKey(category).toLowerCase(Locale.ROOT);
        // Priority 1: Data quality, security, permission & AI failure/degraded alerts
        if (c.contains("stale_enrollment")
                || c.contains("stale_threshold")
                || c.contains("without_school")
                || c.contains("without_coach")
                || c.contains("unassigned")
                || c.contains("missing")
                || c.contains("orphan")
                || c.contains("data_quality")
                || c.contains("security")
                || c.contains("ai_degraded")
                || c.contains("failed")
                || c.contains("degraded")) {
            return 1;
        }
        // Priority 2: Key headline totals, counts, rates, averages
        if (c.endsWith("_total")
                || c.endsWith("_count")
                || c.endsWith("_rate")
                || c.endsWith("_average_score")
                || c.startsWith("school_theory_")
                || c.equals("ai_request_status")
                || c.equals("rag_index_status")) {
            return 2;
        }
        // Priority 3: Risk & anomaly details
        if (c.contains("risk")
                || c.contains("alert")
                || c.contains("overdue")
                || c.contains("reject")
                || c.contains("cancel")) {
            return 3;
        }
        // Priority 4: Standard business distributions
        if (c.contains("status")
                || c.contains("onboarding")
                || c.contains("enrollment")
                || c.contains("appointment")
                || c.contains("exam")
                || c.contains("training")
                || c.contains("school")
                || c.contains("coach")
                || c.contains("student")) {
            return 4;
        }
        // Priority 5: Extended/auxiliary descriptors
        return 5;
    }

    private static int canonicalCategoryOrder(String category) {
        return switch (safeKey(category).toLowerCase(Locale.ROOT)) {
            case "school_theory_practice_student_count" -> 1;
            case "school_theory_practice_attempt_total" -> 2;
            case "school_theory_average_score" -> 3;
            case "school_theory_pass_rate" -> 4;
            default -> 100;
        };
    }

    private static String safeKey(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeValue(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ");
    }
}
