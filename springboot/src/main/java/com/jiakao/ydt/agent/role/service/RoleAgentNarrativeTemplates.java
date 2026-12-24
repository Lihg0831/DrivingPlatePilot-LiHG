package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic, read-only oral summaries built from the bounded fact bundle.
 *
 * <p><b>只用于明确降级文本，绝不承担正常路径结论</b>（设计 §13 / §13.1）：图链路里唯一允许的
 * 入口是 {@link #deliveryFactConstraintFallback(String)}，而且只能出现在带
 * {@link com.jiakao.ydt.agent.graph.model.AgentGraphResult#DEGRADE_LABEL} 标注的
 * {@code DEGRADED} 出口上。正常路径的交付物与叙事字段一律来自 final author 与兼容格式化，
 * 这里绝不"顶替"它们——那会凭空造出一个服务端从未验证过的结论。</p>
 */
@Component
public final class RoleAgentNarrativeTemplates {

    public static final String EMPTY_SUMMARY = "暂无可用统计";
    private static final int MAX_SUMMARY_CODE_POINTS = 180;

    /** 降级兜底句里"原因片段"的码点上限；句式本身不参与截断（Minor 2）。 */
    private static final int MAX_REASON_CODE_POINTS = 80;

    public String summary(RoleAgentAnalysisType type, RoleAgentFactBundle facts) {
        if (type == null || facts == null || facts.isEmpty()) {
            return EMPTY_SUMMARY;
        }
        return bound(switch (type.roleAgentType()) {
            case COACH_TEACHING -> coachSummary(facts);
            case SCHOOL_OPERATION -> schoolSummary(facts);
            case ADMIN_GOVERNANCE -> adminSummary(facts);
        });
    }

    /**
     * 事实约束降级出口的<strong>最小兜底文本</strong>（设计 §10.1.6② / §13.1）。
     *
     * <p><b>这是本类唯一允许出现在图链路里的入口，而且只能出现在明确标注的
     * {@code DEGRADED} 出口上</b>：它只写"交付物未通过事实约束 + 原因 + 以下为降级输出"，
     * 不产出任何业务结论、不引用任何事实值、不接受 {@link RoleAgentAnalysisType}，
     * 因此不可能被误用成正常路径的结论模板。降级正文由<em>已经生成的交付物</em> +
     * 这段兜底文本共同构成，作者原文一字不改。</p>
     *
     * <p><b>只压缩原因，绝不压缩句式</b>（Minor 2）：§12.2 要求的
     * "交付物未通过事实约束……以下为降级输出" 是必须逐字出现的合同措辞，
     * 因此上限只作用在原因片段上，句子两端永远完整。</p>
     *
     * @param reason 已脱敏的事实约束原因（例如"第 2 行的数字 99 不在服务端事实中"）；
     *               这里会再脱敏一次并压平、并单独限长，绝不让它变成第二份交付物正文
     */
    public String deliveryFactConstraintFallback(String reason) {
        String safeReason = RoleAgentSensitiveDataPolicy.redactModelText(reason == null ? "" : reason)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (safeReason.isBlank()) {
            return "交付物未通过事实约束，以下为降级输出。";
        }
        return "交付物未通过事实约束（" + bound(safeReason, MAX_REASON_CODE_POINTS)
                + "），以下为降级输出。";
    }

    private String coachSummary(RoleAgentFactBundle facts) {
        List<RoleAgentFactRows.TheoryPracticeRow> theory = facts.theoryPractice();
        if (theory.isEmpty()) {
            return EMPTY_SUMMARY;
        }

        StringBuilder summary = new StringBuilder("教练教学摘要：");
        appendCoverage(summary, "科目一", distinctStudents(theory, 1));
        summary.append("，");
        appendCoverage(summary, "科目四", distinctStudents(theory, 4));

        long weakRows = theory.stream().filter(this::hasWeakSignal).count();
        long wrongRows = theory.stream().filter(row -> row.wrongQuestionCount() > 0).count();
        if (weakRows > 0 || wrongRows > 0) {
            summary.append("；有");
            if (weakRows > 0) {
                summary.append(weakRows).append("条弱分数信号");
            }
            if (wrongRows > 0) {
                if (weakRows > 0) {
                    summary.append("，");
                }
                summary.append(wrongRows).append("条错题信号");
            }
            summary.append("，建议优先复习对应科目错题并继续观察后续理论成绩");
        } else {
            summary.append("；暂未见弱分数或错题信号，保持两科练习");
        }
        summary.append("。统计仅覆盖模拟考试和错题本记录");
        return summary.toString();
    }

    private String schoolSummary(RoleAgentFactBundle facts) {
        StringBuilder summary = new StringBuilder("驾校运营摘要：");
        boolean hasMetric = false;

        if (!facts.coachReviews().isEmpty()) {
            hasMetric = true;
            long coachCount = distinctReviewers(facts.coachReviews());
            long reviewCount = facts.coachReviews().stream()
                    .mapToLong(RoleAgentFactRows.CoachReviewRow::reviewCount)
                    .sum();
            summary.append("教练评价覆盖").append(coachCount).append("名教练");
            if (reviewCount > 0) {
                summary.append("，共").append(reviewCount).append("条");
            }
            BigDecimal recentAverage = facts.coachReviews().stream()
                    .map(RoleAgentFactRows.CoachReviewRow::recentAverageCoachStars)
                    .filter(value -> value != null)
                    .findFirst()
                    .orElse(null);
            if (recentAverage != null) {
                summary.append("，近期平均").append(decimal(recentAverage)).append("分");
            }
        } else {
            summary.append("教练评价暂无可用统计");
        }

        summary.append("；");
        if (!facts.theoryPractice().isEmpty()) {
            hasMetric = true;
            summary.append("报名学员理论覆盖：");
            appendCoverage(summary, "科目一", distinctStudents(facts.theoryPractice(), 1));
            summary.append("、");
            appendCoverage(summary, "科目四", distinctStudents(facts.theoryPractice(), 4));
        } else {
            summary.append("报名学员理论覆盖暂无可用统计");
        }

        summary.append("；");
        if (!facts.aggregates().isEmpty()) {
            hasMetric = true;
            summary.append("报名状态：");
            appendStatuses(summary, facts.aggregates());
        } else {
            summary.append("报名状态暂无可用统计");
        }
        return hasMetric ? summary.toString() : EMPTY_SUMMARY;
    }

    private String adminSummary(RoleAgentFactBundle facts) {
        if (facts.aggregates().isEmpty()) {
            return EMPTY_SUMMARY;
        }
        StringBuilder summary = new StringBuilder("平台治理摘要：");
        Set<String> seen = new HashSet<>();
        boolean first = true;
        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            if (row == null || "stale_threshold_days".equalsIgnoreCase(row.category())) {
                continue;
            }
            String label = AggregateLabelCatalog.displayAggregateNameForDashboard(row);
            String metricValue = AggregateLabelCatalog.isRateValue(row.value())
                    ? row.value().trim()
                    : row.count() + "条";
            String clause = label + metricValue;
            if (!seen.add(clause)) {
                continue;
            }
            if (!first) {
                summary.append("；");
            }
            summary.append(clause);
            first = false;
        }
        return first ? EMPTY_SUMMARY : summary.append("（平台聚合统计，不含个人明细）").toString();
    }

    private void appendCoverage(StringBuilder summary, String subject, long count) {
        if (count > 0) {
            summary.append(subject).append("有").append(count).append("名学员");
        } else {
            summary.append(subject).append(EMPTY_SUMMARY);
        }
    }

    private void appendStatuses(StringBuilder summary, List<RoleAgentFactRows.AggregateRow> aggregates) {
        boolean first = true;
        int rendered = 0;
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (row == null || rendered >= 3) {
                continue;
            }
            if (!first) {
                summary.append("、");
            }
            summary.append(statusLabel(row.value())).append(row.count()).append("项");
            first = false;
            rendered++;
        }
        if (first) {
            summary.append(EMPTY_SUMMARY);
        }
    }

    private long distinctStudents(List<RoleAgentFactRows.TheoryPracticeRow> rows, int subject) {
        Set<String> names = new HashSet<>();
        for (RoleAgentFactRows.TheoryPracticeRow row : rows) {
            if (row != null && row.subject() == subject) {
                names.add(stableIdentity(row.studentId(), row.displayName()));
            }
        }
        return names.size();
    }

    private long distinctReviewers(List<RoleAgentFactRows.CoachReviewRow> rows) {
        Set<String> names = new HashSet<>();
        for (RoleAgentFactRows.CoachReviewRow row : rows) {
            if (row != null) {
                names.add(stableIdentity(row.coachId(), row.displayName()));
            }
        }
        return names.size();
    }

    private String stableIdentity(Long stableId, String displayName) {
        return stableId == null
                ? (displayName == null ? "[已隐藏]" : displayName)
                : "internal:" + stableId;
    }

    private boolean hasWeakSignal(RoleAgentFactRows.TheoryPracticeRow row) {
        return row != null
                && (row.latestScore() != null && row.latestScore() < 60
                || row.passRate() != null && row.passRate().compareTo(BigDecimal.valueOf(60)) < 0
                || row.wrongQuestionCount() > 0);
    }

    private String adminCategory(String category) {
        if (category == null) {
            return "平台聚合事项";
        }
        return switch (category.toLowerCase(Locale.ROOT)) {
            case "school_onboarding", "school_count" -> "驾校入驻";
            case "coach_onboarding" -> "教练入驻";
            case "student_onboarding" -> "学员入驻";
            case "student_enrollment", "enrollment_status" -> "学员报名";
            default -> "平台聚合事项";
        };
    }

    private String statusLabel(String value) {
        if (value == null || value.isBlank()) {
            return "异常状态";
        }
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "ACTIVE", "READY", "OPEN", "ENABLED", "INDEXED", "NORMAL", "1" -> "正常";
            case "PENDING", "RUNNING" -> "待处理";
            case "INACTIVE", "DISABLED", "CLOSED", "0" -> "未启用";
            case "COMPLETED", "PASSED", "SUCCEEDED", "SUCCESS" -> "已完成";
            case "FAILED", "ERROR", "TIMEOUT", "DEGRADED", "MISSING", "PARTIAL" -> "异常";
            default -> "异常状态";
        };
    }

    private String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private String bound(String value) {
        String normalized = value == null ? EMPTY_SUMMARY
                : value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        return bound(normalized, MAX_SUMMARY_CODE_POINTS);
    }

    private static String bound(String value, int maxCodePoints) {
        String normalized = value == null ? "" : value;
        int codePoints = normalized.codePointCount(0, normalized.length());
        if (codePoints <= maxCodePoints) {
            return normalized;
        }
        return normalized.substring(0, normalized.offsetByCodePoints(0, maxCodePoints));
    }
}
