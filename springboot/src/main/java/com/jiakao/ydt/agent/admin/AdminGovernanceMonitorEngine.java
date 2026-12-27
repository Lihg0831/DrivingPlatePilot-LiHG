package com.jiakao.ydt.agent.admin;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理员端 v2 分域监测与指标派生引擎（AC-FG-01）。
 *
 * <p>严格遵守既有三种管理员分析类型的 SQL 数据边界：</p>
 * <ul>
 *   <li>仅当对应分桶存在于 {@code bundle.aggregates()} 时才派生合计项与比率（如 {@code appointment_total}、
 *       {@code appointment_cancel_rate}、{@code exam_total}、{@code user_total}、{@code training_total}）；</li>
 *   <li>明确区分近期窗口 {@code enrollment_status} 与超阈值 {@code stale_enrollment}；</li>
 *   <li>所有比率使用 {@link BigDecimal} {@link RoundingMode#HALF_UP} 保留至多两位小数并去尾零；</li>
 *   <li>严格零 PII，绝不引入或修改原始 {@link RoleAgentFactBundle}。</li>
 * </ul>
 */
@Component
public class AdminGovernanceMonitorEngine {

    private static final Map<String, Integer> SEVERITY_RANK = Map.of(
            BusinessDashboardView.HIGHLIGHT_HIGH, 0,
            BusinessDashboardView.HIGHLIGHT_MEDIUM, 1,
            BusinessDashboardView.HIGHLIGHT_LOW, 2);

    public AdminGovernanceReport evaluate(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle bundle,
            int periodDays) {
        RoleAgentAnalysisType effectiveType = analysisType == null
                ? RoleAgentAnalysisType.PLATFORM_PULSE : analysisType;
        List<RoleAgentFactRows.AggregateRow> allRows = (bundle == null || bundle.aggregates() == null)
                ? List.of()
                : bundle.aggregates().stream().filter(r -> r != null).toList();

        Integer staleThreshold = null;
        Map<String, List<RoleAgentFactRows.AggregateRow>> byCategory = new LinkedHashMap<>();
        int nonThresholdRows = 0;

        for (RoleAgentFactRows.AggregateRow row : allRows) {
            String cat = normLower(row.category());
            if ("stale_threshold_days".equals(cat)) {
                staleThreshold = (int) Math.max(1L, Math.min(3650L, row.count()));
                continue;
            }
            nonThresholdRows++;
            byCategory.computeIfAbsent(cat, k -> new ArrayList<>()).add(row);
        }

        List<AdminGovernanceReport.DerivedMetric> derived = new ArrayList<>();
        deriveBucketTotalsAndRates(byCategory, derived);

        List<RankedFinding> rankedFindings = new ArrayList<>();
        int[] seq = {0};
        Set<String> seenKeys = new LinkedHashSet<>();

        for (RoleAgentFactRows.AggregateRow row : allRows) {
            String cat = normLower(row.category());
            if ("stale_threshold_days".equals(cat)) {
                continue;
            }
            if (AggregateLabelCatalog.isRateValue(row.value())) {
                continue;
            }
            if (row.count() <= 0) {
                continue;
            }
            String valUpper = normUpper(row.value());
            String severity = classifySeverity(cat, valUpper, row.count());
            String domain = domainOf(cat);
            String title = distinctTitle(cat, row);
            String unit = AggregateLabelCatalog.unitForCategory(cat);
            String metricText = row.count() + " " + unit;
            String dedupKey = cat + ":" + valUpper;
            if (!seenKeys.add(dedupKey)) {
                continue;
            }
            String reason = buildReason(cat, valUpper, title, row.count(), staleThreshold);
            String action = buildRecommendedAction(cat, severity, title, staleThreshold);
            rankedFindings.add(new RankedFinding(
                    seq[0]++,
                    severity,
                    new AdminGovernanceReport.AdminFinding(
                            cat + "_" + valUpper.toLowerCase(Locale.ROOT),
                            domain,
                            title,
                            metricText,
                            severity,
                            reason,
                            action)));
        }

        // Surface high appointment cancellation rate if significant (>= 15% and >= 5 cancellations)
        for (AdminGovernanceReport.DerivedMetric m : derived) {
            if ("appointment_cancel_rate".equals(m.code())
                    && BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(m.severity())) {
                rankedFindings.add(new RankedFinding(
                        seq[0]++,
                        m.severity(),
                        new AdminGovernanceReport.AdminFinding(
                                "appointment_cancel_rate",
                                "预约与实操",
                                "预约取消占比偏高",
                                m.valueText() + "（总预约 " + m.sampleCount() + " 条）",
                                m.severity(),
                                "周期内取消预约占比达到 " + m.valueText() + "，需关注排课与爽约情况",
                                "按驾校核查预约取消分布，优化练车时段排班并跟进爽约原因")));
            }
        }

        List<AdminGovernanceReport.AdminFinding> sortedFindings = rankedFindings.stream()
                .sorted(Comparator
                        .comparingInt((RankedFinding r) -> SEVERITY_RANK.getOrDefault(r.severity(), 2))
                        .thenComparingInt(RankedFinding::seq))
                .map(RankedFinding::finding)
                .toList();

        int highCount = 0;
        int mediumCount = 0;
        int lowCount = 0;
        for (AdminGovernanceReport.AdminFinding f : sortedFindings) {
            if (BusinessDashboardView.HIGHLIGHT_HIGH.equals(f.severity())) {
                highCount++;
            } else if (BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(f.severity())) {
                mediumCount++;
            } else {
                lowCount++;
            }
        }

        return new AdminGovernanceReport(
                effectiveType,
                periodDays,
                bundle == null ? null : bundle.dataAsOf(),
                nonThresholdRows,
                staleThreshold,
                derived,
                sortedFindings,
                highCount,
                mediumCount,
                lowCount);
    }

    private void deriveBucketTotalsAndRates(
            Map<String, List<RoleAgentFactRows.AggregateRow>> byCategory,
            List<AdminGovernanceReport.DerivedMetric> derived) {
        // 1. Appointments
        List<RoleAgentFactRows.AggregateRow> appRows = byCategory.get("appointment_status");
        if (appRows != null && !appRows.isEmpty()) {
            long total = sumCounts(appRows);
            long cancelled = countByValue(appRows, "CANCELLED");
            derived.add(new AdminGovernanceReport.DerivedMetric(
                    "appointment_total", "预约与实操", "预约总数",
                    String.valueOf(total), "条", total, BusinessDashboardView.HIGHLIGHT_LOW));
            if (total > 0 && cancelled > 0) {
                BigDecimal cancelPct = percentage(cancelled, total);
                String sev = (cancelPct.compareTo(BigDecimal.valueOf(15)) >= 0 && cancelled >= 5)
                        ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW;
                derived.add(new AdminGovernanceReport.DerivedMetric(
                        "appointment_cancel_rate", "预约与实操", "预约取消率",
                        formatPercent(cancelPct), "%", total, sev));
            }
        }

        // 2. Real exams
        List<RoleAgentFactRows.AggregateRow> examRows = byCategory.get("exam_status");
        if (examRows != null && !examRows.isEmpty()) {
            long total = sumCounts(examRows);
            derived.add(new AdminGovernanceReport.DerivedMetric(
                    "exam_total", "考场报考", "报考总数",
                    String.valueOf(total), "条", total, BusinessDashboardView.HIGHLIGHT_LOW));
            long failed = countByValue(examRows, "FAILED") + countByValue(examRows, "REJECTED");
            if (total > 0 && failed > 0) {
                BigDecimal failPct = percentage(failed, total);
                derived.add(new AdminGovernanceReport.DerivedMetric(
                        "exam_unpassed_rate", "考场报考", "考试未通过占比",
                        formatPercent(failPct), "%", total,
                        failPct.compareTo(BigDecimal.valueOf(30)) >= 0
                                ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW));
            }
        }

        // 3. Users
        List<RoleAgentFactRows.AggregateRow> userRows = byCategory.get("user_count");
        if (userRows != null && !userRows.isEmpty()) {
            long total = sumCounts(userRows);
            derived.add(new AdminGovernanceReport.DerivedMetric(
                    "user_total", "平台规模", "平台用户总数",
                    String.valueOf(total), "人", total, BusinessDashboardView.HIGHLIGHT_LOW));
        }

        // 4. Training records
        List<RoleAgentFactRows.AggregateRow> trainingRows = byCategory.get("training_subject");
        if (trainingRows != null && !trainingRows.isEmpty()) {
            long total = sumCounts(trainingRows);
            derived.add(new AdminGovernanceReport.DerivedMetric(
                    "training_total", "预约与实操", "实操培训总数",
                    String.valueOf(total), "条", total, BusinessDashboardView.HIGHLIGHT_LOW));
        }

        // 5. Enrollments (derive pending ratio / total if missing from SQL)
        List<RoleAgentFactRows.AggregateRow> enrollRows = byCategory.get("enrollment_status");
        if (enrollRows != null && !enrollRows.isEmpty()) {
            long total = firstCountOr(byCategory.get("enrollment_total"), sumCounts(enrollRows));
            long pending = countByValue(enrollRows, "PENDING");
            if (!byCategory.containsKey("enrollment_total")) {
                derived.add(new AdminGovernanceReport.DerivedMetric(
                        "enrollment_total", "报名流转", "报名总数",
                        String.valueOf(total), "条", total, BusinessDashboardView.HIGHLIGHT_LOW));
            }
            if (total > 0 && pending > 0 && !byCategory.containsKey("enrollment_pending_rate")) {
                BigDecimal pendingPct = percentage(pending, total);
                derived.add(new AdminGovernanceReport.DerivedMetric(
                        "enrollment_pending_rate", "报名流转", "报名待处理占比",
                        formatPercent(pendingPct), "%", total,
                        pendingPct.compareTo(BigDecimal.valueOf(20)) >= 0
                                ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW));
            }
        }

        // 6. Stale enrollments total (derive if only per-status rows exist)
        List<RoleAgentFactRows.AggregateRow> staleRows = byCategory.get("stale_enrollment");
        if (staleRows != null && !staleRows.isEmpty() && !byCategory.containsKey("stale_enrollment_total")) {
            long total = sumCounts(staleRows);
            derived.add(new AdminGovernanceReport.DerivedMetric(
                    "stale_enrollment_total", "数据质量", "长期未更新报名总数",
                    String.valueOf(total), "条", total,
                    total > 0 ? BusinessDashboardView.HIGHLIGHT_HIGH : BusinessDashboardView.HIGHLIGHT_LOW));
        }
    }

    public static String domainOf(String category) {
        String cat = normLower(category);
        if (cat.startsWith("ai_") || "rag_index_status".equals(cat)) {
            return "AI 治理";
        }
        if (cat.contains("without_") || cat.startsWith("stale_")) {
            return "数据质量";
        }
        if (cat.contains("enrollment")) {
            return "报名流转";
        }
        if (cat.contains("appointment") || cat.contains("training")) {
            return "预约与实操";
        }
        if (cat.contains("exam")) {
            return "考场报考";
        }
        if (cat.contains("school") || cat.contains("coach") || cat.contains("student_onboarding")
                || "user_count".equals(cat) || "question_count".equals(cat)) {
            return "平台规模";
        }
        return "平台聚合";
    }

    public static String distinctTitle(String cat, RoleAgentFactRows.AggregateRow row) {
        if ("stale_enrollment".equals(cat)) {
            String valLabel = AggregateLabelCatalog.displayValue(row.category(), row.value());
            return valLabel.isBlank() ? "长期未更新报名" : "长期未更新报名（" + valLabel + "）";
        }
        return AggregateLabelCatalog.displayAggregateNameForDashboard(row);
    }

    public static String classifySeverity(String cat, String valUpper, long count) {
        if (count <= 0) {
            return BusinessDashboardView.HIGHLIGHT_LOW;
        }
        if ("student_without_school".equals(cat) || "student_without_coach".equals(cat)
                || "stale_enrollment".equals(cat) || "stale_enrollment_total".equals(cat)
                || "ai_failure_total".equals(cat)
                || "FAILED".equals(valUpper) || "ERROR".equals(valUpper)
                || "MISSING".equals(valUpper) || "TIMEOUT".equals(valUpper)) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if ("PENDING".equals(valUpper) || "DEGRADED".equals(valUpper) || "REJECTED".equals(valUpper)
                || ("ai_degraded".equals(cat) && !"NORMAL".equals(valUpper) && !"0".equals(valUpper) && !"NONE".equals(valUpper))
                || "ai_degraded_total".equals(cat)
                || "enrollment_non_approved_total".equals(cat)) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        return BusinessDashboardView.HIGHLIGHT_LOW;
    }

    private static String buildReason(
            String cat, String valUpper, String title, long count, Integer staleThreshold) {
        String unit = AggregateLabelCatalog.unitForCategory(cat);
        if ("stale_enrollment".equals(cat) || "stale_enrollment_total".equals(cat)) {
            String days = staleThreshold != null ? staleThreshold + " 天" : "滞留阈值";
            return title + "共 " + count + " 条，已超过 " + days + " 未更新";
        }
        if ("student_without_school".equals(cat) || "student_without_coach".equals(cat)) {
            return title + "共 " + count + " " + unit + "，存在组织或师徒归属缺失";
        }
        if ("ai_failure_total".equals(cat) || ("ai_request_status".equals(cat) && "FAILED".equals(valUpper))) {
            return "周期内 AI 失败调用 " + count + " " + unit + "，需核查模型连通性与异常日志";
        }
        if ("ai_degraded_total".equals(cat) || ("ai_degraded".equals(cat) && "DEGRADED".equals(valUpper))) {
            return "周期内 AI 降级运行 " + count + " " + unit + "，建议结合运行诊断排查原因";
        }
        if ("ai_degraded".equals(cat) && "NORMAL".equals(valUpper)) {
            return "周期内 AI 正常运行 " + count + " " + unit + "，未发生降级";
        }
        if ("enrollment_status".equals(cat) && "PENDING".equals(valUpper)) {
            return "当前待处理报名 " + count + " 条，建议跟进各驾校审批进度";
        }
        return "当前统计数量 " + count + " " + unit;
    }

    private static String buildRecommendedAction(
            String cat, String severity, String title, Integer staleThreshold) {
        if ("stale_enrollment".equals(cat) || "stale_enrollment_total".equals(cat)) {
            String days = staleThreshold != null ? staleThreshold + " 天" : "设定周期";
            return "优先人工复核超过 " + days + " 未更新的报名记录并推动驾校闭环处理";
        }
        if ("student_without_school".equals(cat) || "student_without_coach".equals(cat)) {
            return "核查未归属学员台账并协调所属驾校补齐绑定关系";
        }
        if (cat.startsWith("ai_") || "rag_index_status".equals(cat)) {
            return BusinessDashboardView.HIGHLIGHT_LOW.equals(severity)
                    ? "定期巡检 AI 服务耗时与知识库索引状态"
                    : "在运行诊断可视化面板复核异常/降级任务并检查模型配置";
        }
        if (BusinessDashboardView.HIGHLIGHT_LOW.equals(severity)) {
            return "按常规周期复核「" + title + "」聚合指标";
        }
        return "人工复核「" + title + "」对应业务积压规模与流转进度";
    }

    private static long sumCounts(List<RoleAgentFactRows.AggregateRow> rows) {
        long sum = 0L;
        for (RoleAgentFactRows.AggregateRow row : rows) {
            if (row != null && !AggregateLabelCatalog.isRateValue(row.value())) {
                sum += Math.max(0L, row.count());
            }
        }
        return sum;
    }

    private static long countByValue(List<RoleAgentFactRows.AggregateRow> rows, String expectedUpper) {
        long sum = 0L;
        for (RoleAgentFactRows.AggregateRow row : rows) {
            if (row != null && expectedUpper.equals(normUpper(row.value()))) {
                sum += Math.max(0L, row.count());
            }
        }
        return sum;
    }

    private static long firstCountOr(List<RoleAgentFactRows.AggregateRow> rows, long fallback) {
        if (rows != null) {
            for (RoleAgentFactRows.AggregateRow row : rows) {
                if (row != null) {
                    return Math.max(0L, row.count());
                }
            }
        }
        return fallback;
    }

    private static BigDecimal percentage(long part, long total) {
        if (part <= 0 || total <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(part)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }

    private static String formatPercent(BigDecimal pct) {
        BigDecimal normalized = pct.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO : pct.stripTrailingZeros();
        return normalized.toPlainString() + "%";
    }

    private static String normLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String normUpper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private record RankedFinding(int seq, String severity, AdminGovernanceReport.AdminFinding finding) {
    }
}
