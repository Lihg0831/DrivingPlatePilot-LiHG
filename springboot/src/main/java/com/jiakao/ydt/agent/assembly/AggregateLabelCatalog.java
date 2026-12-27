package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 后端聚合类别、状态值与中文展示标签的单一权威字典（SPEC-06 FR-06-07 / M4）。
 *
 * <p>同时服务于 {@code RoleAgentResultAssembler}、{@code BusinessDashboardAssembler}
 * 与 {@code RoleAgentSituationAssembler}，消除多份同类静态标签表的漂移风险。</p>
 */
public final class AggregateLabelCatalog {

    private static final int MAX_TEXT = 512;

    private static final Set<String> SAFE_AGGREGATE_CATEGORIES = Set.of(
            "school_onboarding", "coach_onboarding", "student_onboarding", "student_enrollment",
            "school_count", "coach_count", "coach_with_students", "coach_without_students",
            "user_count", "enrollment_status", "appointment_status", "exam_status",
            "training_subject", "question_count", "student_without_school",
            "student_without_coach", "stale_enrollment", "stale_enrollment_total", "stale_threshold_days",
            "rag_index_status", "ai_degraded",
            "ai_request_status", "报名状态",
            "enrollment_total", "ai_request_total", "ai_failure_total", "ai_degraded_total",
            "ai_failure_rate", "ai_degraded_rate",
            "enrollment_approval_rate", "enrollment_non_approved_rate",
            "enrollment_non_approved_total", "enrollment_pending_rate", "enrollment_rejected_rate");

    private static final Set<String> SAFE_AGGREGATE_VALUES = Set.of(
            "active", "inactive", "pending", "approved", "rejected", "cancelled",
            "booked", "checked_in", "assigned", "unassigned",
            "completed", "submitted", "passed", "failed", "missing", "all", "normal",
            "degraded", "success", "succeeded", "ready", "indexed", "running", "timeout",
            "error", "partial", "student", "coach", "school", "admin", "enabled", "disabled",
            "open", "closed", "失败", "1", "0");

    private static final Pattern RATE_LITERAL = Pattern.compile("\\d{1,3}(?:\\.\\d{1,2})?%");
    private static final Pattern SAFE_NUMERIC_LITERAL = Pattern.compile("\\d{1,4}(?:\\.\\d{1,2})?");

    private static final Map<String, String> AGGREGATE_CATEGORY_LABELS = Map.ofEntries(
            Map.entry("school_onboarding", "驾校入驻"),
            Map.entry("coach_onboarding", "教练入驻"),
            Map.entry("student_onboarding", "学员入驻"),
            Map.entry("student_enrollment", "学员报名"),
            Map.entry("school_count", "驾校数量"),
            Map.entry("coach_count", "教练数量"),
            Map.entry("coach_with_students", "已带教教练"),
            Map.entry("coach_without_students", "待分配学员教练"),
            Map.entry("user_count", "用户数量"),
            Map.entry("enrollment_status", "报名状态"),
            Map.entry("appointment_status", "预约状态"),
            Map.entry("exam_status", "考试状态"),
            Map.entry("training_subject", "培训科目"),
            Map.entry("question_count", "题目数量"),
            Map.entry("student_without_school", "未绑定驾校学员"),
            Map.entry("student_without_coach", "未绑定教练学员"),
            Map.entry("stale_enrollment", "长期未更新报名"),
            Map.entry("stale_enrollment_total", "长期未更新报名总数"),
            Map.entry("stale_threshold_days", "滞留判定阈值天数"),
            Map.entry("rag_index_status", "知识库索引状态"),
            Map.entry("ai_degraded", "AI 降级"),
            Map.entry("ai_request_status", "AI 请求状态"),
            Map.entry("enrollment_total", "报名总数"),
            Map.entry("ai_request_total", "AI 调用总量"),
            Map.entry("ai_failure_total", "AI 失败总量"),
            Map.entry("ai_degraded_total", "AI 降级总量"),
            Map.entry("ai_failure_rate", "AI 失败率"),
            Map.entry("ai_degraded_rate", "AI 降级率"),
            Map.entry("enrollment_approval_rate", "报名审批通过率"),
            Map.entry("enrollment_non_approved_rate", "报名未通过率"),
            Map.entry("enrollment_non_approved_total", "报名未通过总量"),
            Map.entry("enrollment_pending_rate", "报名待审核率"),
            Map.entry("enrollment_rejected_rate", "报名驳回率"));

    private static final Map<String, String> AGGREGATE_VALUE_LABELS = Map.ofEntries(
            Map.entry("ACTIVE", "正常"),
            Map.entry("NORMAL", "正常"),
            Map.entry("INACTIVE", "停用"),
            Map.entry("DISABLED", "已停用"),
            Map.entry("CLOSED", "关闭"),
            Map.entry("OPEN", "开放"),
            Map.entry("ENABLED", "已启用"),
            Map.entry("PENDING", "待处理"),
            Map.entry("RUNNING", "运行中"),
            Map.entry("SUBMITTED", "已提交"),
            Map.entry("APPROVED", "已批准"),
            Map.entry("BOOKED", "已预约"),
            Map.entry("CHECKED_IN", "已签到"),
            Map.entry("ASSIGNED", "已分配"),
            Map.entry("UNASSIGNED", "未分配"),
            Map.entry("CANCELLED", "已取消"),
            Map.entry("COMPLETED", "已完成"),
            Map.entry("SUCCESS", "成功"),
            Map.entry("SUCCEEDED", "成功"),
            Map.entry("PASSED", "已通过"),
            Map.entry("FAILED", "未通过"),
            Map.entry("ERROR", "异常"),
            Map.entry("TIMEOUT", "超时"),
            Map.entry("DEGRADED", "已降级"),
            Map.entry("MISSING", "缺失"),
            Map.entry("PARTIAL", "部分完成"),
            Map.entry("READY", "就绪"),
            Map.entry("INDEXED", "已建立索引"),
            Map.entry("ALL", "全部"),
            Map.entry("STUDENT", "学员"),
            Map.entry("COACH", "教练"),
            Map.entry("SCHOOL", "驾校"),
            Map.entry("ADMIN", "管理员"),
            Map.entry("SUBJECT1", "科目一"),
            Map.entry("SUBJECT2", "科目二"),
            Map.entry("SUBJECT3", "科目三"),
            Map.entry("SUBJECT4", "科目四"),
            Map.entry("1", "已启用"),
            Map.entry("0", "已停用"),
            Map.entry("失败", "失败"));

    private static final Set<String> EXAM_STATUS_CATEGORY_KEYS =
            Set.of("exam_status", "latestexamstatus");

    private AggregateLabelCatalog() {
    }

    public static Set<String> safeAggregateCategories() {
        return SAFE_AGGREGATE_CATEGORIES;
    }

    public static Set<String> safeAggregateValues() {
        return SAFE_AGGREGATE_VALUES;
    }

    public static Map<String, String> aggregateCategoryLabels() {
        return AGGREGATE_CATEGORY_LABELS;
    }

    public static Map<String, String> aggregateValueLabels() {
        return AGGREGATE_VALUE_LABELS;
    }

    public static Set<String> examStatusCategoryKeys() {
        return EXAM_STATUS_CATEGORY_KEYS;
    }

    public static String safeCategory(String raw) {
        String category = safeText(raw, 64);
        if (category.isBlank()) {
            return "聚合事项";
        }
        String normalized = category.toLowerCase(Locale.ROOT);
        return SAFE_AGGREGATE_CATEGORIES.contains(normalized) || "报名状态".equals(category)
                ? category : "聚合事项";
    }

    public static String safeValue(String raw) {
        String safe = safeText(raw, 128);
        if (safe.isBlank()) {
            return "";
        }
        String normalized = safe.toLowerCase(Locale.ROOT);
        if (SAFE_AGGREGATE_VALUES.contains(normalized)) {
            return safe.toUpperCase(Locale.ROOT);
        }
        if (normalized.matches("subject[1-4]")) {
            return normalized.toUpperCase(Locale.ROOT);
        }
        if (RATE_LITERAL.matcher(safe).matches() || SAFE_NUMERIC_LITERAL.matcher(safe).matches()) {
            return safe;
        }
        return "异常状态";
    }

    public static String displayCategory(String safeCategory) {
        if (safeCategory == null || safeCategory.isBlank()) {
            return "聚合指标";
        }
        String trimmed = safeCategory.trim();
        return AGGREGATE_CATEGORY_LABELS.getOrDefault(
                trimmed.toLowerCase(Locale.ROOT),
                AGGREGATE_CATEGORY_LABELS.getOrDefault(trimmed, trimmed));
    }

    public static String displayValue(String category, String safeValue) {
        if (safeValue == null || safeValue.isBlank()) {
            return safeValue == null ? "" : safeValue;
        }
        String trimmed = safeValue.trim();
        String normalized = trimmed.toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(normalized)) {
            return isExamStatusCategory(category) ? "未通过" : "已拒绝";
        }
        return AGGREGATE_VALUE_LABELS.getOrDefault(normalized, trimmed);
    }

    /** 人员事实行里的状态枚举（如 {@code latestExamStatus}）按考试状态口径映射为中文。 */
    public static String displayStatusValue(String safeValue) {
        if (safeValue == null || safeValue.isBlank()) {
            return safeValue == null ? "" : safeValue;
        }
        String normalized = safeValue.trim().toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(normalized)) {
            return "未通过";
        }
        return AGGREGATE_VALUE_LABELS.getOrDefault(normalized, safeValue.trim());
    }

    public static boolean isExamStatusCategory(String category) {
        return category != null
                && EXAM_STATUS_CATEGORY_KEYS.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean isRateValue(String value) {
        return value != null && RATE_LITERAL.matcher(value.trim()).matches();
    }

    public static boolean isAllBucketValue(String value) {
        return value != null && "ALL".equalsIgnoreCase(value.trim());
    }

    /**
     * 按聚合类别返回符合中文业务直觉的量词单位（如驾校用「家」、人用「人」、题用「题」、AI 调用用「次」）。
     */
    public static String unitForCategory(String category) {
        if (category == null || category.isBlank()) {
            return "条";
        }
        String norm = category.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "school_count", "school_onboarding" -> "家";
            case "coach_count", "coach_onboarding", "coach_with_students", "coach_without_students",
                    "student_onboarding", "student_enrollment", "student_without_school",
                    "student_without_coach", "user_count" -> "人";
            case "question_count" -> "题";
            case "ai_request_status", "ai_degraded", "ai_request_total",
                    "ai_failure_total", "ai_degraded_total" -> "次";
            case "stale_threshold_days" -> "天";
            default -> "条";
        };
    }

    /**
     * 完整聚合对象名（用于 {@code RoleAgentResultAssembler} 优先项与门禁对齐：如「题目数量：全部」）。
     */
    public static String displayAggregateName(RoleAgentFactRows.AggregateRow row) {
        if (row == null) {
            return "聚合事项";
        }
        String category = displayCategory(safeCategory(row.category()));
        String value = displayValue(row.category(), safeValue(row.value()));
        return safeText(value.isBlank() ? category : category + "：" + value, MAX_TEXT);
    }

    /**
     * 看板紧凑聚合对象名（总计桶 {@code ALL} 仅显示类别名，其余显示「类别：值」）。
     */
    public static String displayAggregateNameForDashboard(RoleAgentFactRows.AggregateRow row) {
        if (row == null) {
            return "聚合指标";
        }
        String category = displayCategory(row.category());
        if (isAllBucketValue(row.value())) {
            return category;
        }
        String value = displayValue(row.category(), row.value());
        return value.isBlank() ? category : category + "：" + value;
    }

    private static String safeText(String value, int maxCodePoints) {
        if (value == null) {
            return "";
        }
        String normalized = RoleAgentSensitiveDataPolicy.redactModelText(value)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        int count = normalized.codePointCount(0, normalized.length());
        return count <= maxCodePoints
                ? normalized
                : normalized.substring(0, normalized.offsetByCodePoints(0, maxCodePoints));
    }
}
