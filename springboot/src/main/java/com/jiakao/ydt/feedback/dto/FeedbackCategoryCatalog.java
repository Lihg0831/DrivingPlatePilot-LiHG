package com.jiakao.ydt.feedback.dto;

import com.jiakao.ydt.common.Roles;

import java.util.List;
import java.util.Map;

public final class FeedbackCategoryCatalog {

    private FeedbackCategoryCatalog() {}

    public record CategoryOption(String code, String label) {}

    public static final List<CategoryOption> STUDENT_CATEGORIES = List.of(
            new CategoryOption("TEACHING_SERVICE", "驾校/教练服务反馈"),
            new CategoryOption("EXAM_BOOKING", "约车/约考异常"),
            new CategoryOption("QUESTION_AI", "题库/AI答疑纠错"),
            new CategoryOption("PRODUCT_SUGGESTION", "体验建议")
    );

    public static final List<CategoryOption> COACH_CATEGORIES = List.of(
            new CategoryOption("SCHEDULE_TRAINING", "排班/签到问题"),
            new CategoryOption("STUDENT_APPEAL", "学员异常报备"),
            new CategoryOption("ACCOUNT_DATA", "账号/数据异常"),
            new CategoryOption("PRODUCT_SUGGESTION", "功能建议")
    );

    public static final List<CategoryOption> SCHOOL_CATEGORIES = List.of(
            new CategoryOption("QUALIFICATION_INFO", "入驻资料/资质变更"),
            new CategoryOption("DATA_APPEAL", "统计/评价申诉"),
            new CategoryOption("COOPERATION", "运营合作诉求"),
            new CategoryOption("PRODUCT_SUGGESTION", "平台建议")
    );

    private static final Map<String, List<CategoryOption>> BY_ROLE = Map.of(
            Roles.STUDENT, STUDENT_CATEGORIES,
            Roles.COACH, COACH_CATEGORIES,
            Roles.SCHOOL, SCHOOL_CATEGORIES
    );

    public static List<CategoryOption> optionsForRole(String roleCode) {
        return BY_ROLE.getOrDefault(roleCode, List.of());
    }

    public static boolean isValidForRole(String roleCode, String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            return false;
        }
        return optionsForRole(roleCode).stream()
                .anyMatch(o -> o.code().equalsIgnoreCase(categoryCode.trim()));
    }

    public static String labelOf(String roleCode, String categoryCode) {
        if (categoryCode == null) return "";
        return optionsForRole(roleCode).stream()
                .filter(o -> o.code().equalsIgnoreCase(categoryCode))
                .map(CategoryOption::label)
                .findFirst()
                .orElse(categoryCode);
    }

    public static String labelOfAnyRole(String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            return "";
        }
        String norm = categoryCode.trim();
        for (List<CategoryOption> options : BY_ROLE.values()) {
            for (CategoryOption option : options) {
                if (option.code().equalsIgnoreCase(norm)) {
                    return option.label();
                }
            }
        }
        return norm;
    }
}
