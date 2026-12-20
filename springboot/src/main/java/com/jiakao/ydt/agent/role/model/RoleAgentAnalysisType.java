package com.jiakao.ydt.agent.role.model;

import java.util.Arrays;
import java.util.List;

public enum RoleAgentAnalysisType {
    STUDENT_RISK_REVIEW(RoleAgentType.COACH_TEACHING, "学员风险盘点", 365, "COACH_FACTS", false,
            "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS"),
    TEACHING_PLAN(RoleAgentType.COACH_TEACHING, "近期教学计划", 365, "COACH_FACTS", false,
            "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS"),
    EXAM_READINESS(RoleAgentType.COACH_TEACHING, "考试准备度", 365, "COACH_FACTS", true,
            "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS"),
    OPERATIONS_PULSE(RoleAgentType.SCHOOL_OPERATION, "运营健康盘点", 365, "SCHOOL_FACTS", false,
            "SCHOOL_COACH_REVIEWS", "SCHOOL_COACH_LOAD", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL"),
    COACH_LOAD_REVIEW(RoleAgentType.SCHOOL_OPERATION, "教练负载分析", 365, "SCHOOL_FACTS", false,
            "SCHOOL_COACH_REVIEWS", "SCHOOL_COACH_LOAD"),
    STUDENT_PROGRESS_RISK(RoleAgentType.SCHOOL_OPERATION, "学员进度风险", 365, "SCHOOL_FACTS", false,
            "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL"),
    PLATFORM_PULSE(RoleAgentType.ADMIN_GOVERNANCE, "平台运营总览", 365, "ADMIN_FACTS", false,
            // ADMIN_DATA_QUALITY（2026-09-18）：平台治理报告必然引用"报名状态滞留（stale_enrollment）"
            // 这类**数据质量**结论，而该事实只由数据质量工具产出。此前它不在平台总览的工具集里，
            // 于是服务端自己的数据质量结论在交付物里成了"事实外"内容（线上 run 221 的
            // 「数据时效性异常」被判成"状态词异常未被服务端事实支持"而降级）。
            "ADMIN_ONBOARDING", "ADMIN_ENROLLMENT", "ADMIN_DATA_QUALITY"),
    DATA_QUALITY_REVIEW(RoleAgentType.ADMIN_GOVERNANCE, "数据质量检查", 365, "ADMIN_FACTS", false,
            "ADMIN_DATA_QUALITY"),
    AI_GOVERNANCE_REVIEW(RoleAgentType.ADMIN_GOVERNANCE, "AI治理检查", 365, "ADMIN_FACTS", false,
            "ADMIN_AI_GOVERNANCE");

    private final RoleAgentType roleAgentType;
    private final String title;
    private final int defaultPeriodDays;
    private final String toolName;
    private final boolean usesKnowledge;
    private final List<String> fixedToolNames;

    RoleAgentAnalysisType(
            RoleAgentType roleAgentType,
            String title,
            int defaultPeriodDays,
            String toolName,
            boolean usesKnowledge,
            String... fixedToolNames) {
        this.roleAgentType = roleAgentType;
        this.title = title;
        this.defaultPeriodDays = defaultPeriodDays;
        this.toolName = toolName;
        this.usesKnowledge = usesKnowledge;
        this.fixedToolNames = List.of(fixedToolNames);
    }

    public RoleAgentType roleAgentType() {
        return roleAgentType;
    }

    public String title() {
        return title;
    }

    public int defaultPeriodDays() {
        return defaultPeriodDays;
    }

    public String toolName() {
        return toolName;
    }

    /** Compatibility alias for the server-owned fact Tool name. */
    public String factToolName() {
        return toolName;
    }

    /** Canonical ordered Tool sequence for this analysis. */
    public List<String> fixedToolNames() {
        return fixedToolNames;
    }

    public boolean usesKnowledge() {
        return usesKnowledge;
    }

    public static List<RoleAgentAnalysisType> forAgent(RoleAgentType roleAgentType) {
        return Arrays.stream(values())
                .filter(type -> type.roleAgentType == roleAgentType)
                .toList();
    }

    public static RoleAgentType ownerOf(String toolName) {
        if (toolName == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(type -> type.toolName.equals(toolName) || type.fixedToolNames.contains(toolName))
                .map(type -> type.roleAgentType)
                .findFirst()
                .orElse(null);
    }
}

