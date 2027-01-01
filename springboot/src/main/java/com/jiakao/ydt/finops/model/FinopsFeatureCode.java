package com.jiakao.ydt.finops.model;

import java.util.Locale;
import java.util.Map;

/**
 * 全平台 AI 功能模块编码与默认分级映射（SPEC §3.1.2）。
 */
public final class FinopsFeatureCode {

    public static final String ROLE_AGENT_STUDENT = "ROLE_AGENT_STUDENT";
    public static final String ROLE_AGENT_COACH = "ROLE_AGENT_COACH";
    public static final String ROLE_AGENT_SCHOOL = "ROLE_AGENT_SCHOOL";
    public static final String ROLE_AGENT_ADMIN = "ROLE_AGENT_ADMIN";
    public static final String HOME_CHAT = "HOME_CHAT";
    public static final String HOME_SUGGESTION = "HOME_SUGGESTION";
    public static final String EXAM_TUTOR = "EXAM_TUTOR";
    public static final String EXAM_REVIEW = "EXAM_REVIEW";
    public static final String MNEMONIC = "MNEMONIC";
    public static final String VENUE_TIPS = "VENUE_TIPS";
    public static final String COACH_COPILOT = "COACH_COPILOT";
    public static final String CHAT_COPILOT = "CHAT_COPILOT";
    public static final String REVIEW_INSIGHT = "REVIEW_INSIGHT";
    public static final String FEEDBACK_AI = "FEEDBACK_AI";
    public static final String QUESTION_AI = "QUESTION_AI";
    public static final String OPS_BRIEF = "OPS_BRIEF";
    public static final String EVAL_ARENA = "EVAL_ARENA";
    public static final String EMBEDDING = "EMBEDDING";

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(ROLE_AGENT_STUDENT, "学员智能诊断"),
            Map.entry(ROLE_AGENT_COACH, "教练教学分析"),
            Map.entry(ROLE_AGENT_SCHOOL, "驾校经营分析"),
            Map.entry(ROLE_AGENT_ADMIN, "平台治理分析"),
            Map.entry(HOME_CHAT, "首页智能对话"),
            Map.entry(HOME_SUGGESTION, "首页动态追问"),
            Map.entry(EXAM_TUTOR, "单题 AI 讲题"),
            Map.entry(EXAM_REVIEW, "交卷 10 秒点评"),
            Map.entry(MNEMONIC, "通勤速记口诀"),
            Map.entry(VENUE_TIPS, "考场避坑清单"),
            Map.entry(COACH_COPILOT, "教练带教助手"),
            Map.entry(CHAT_COPILOT, "IM 智能副驾驶"),
            Map.entry(REVIEW_INSIGHT, "口碑维度洞察"),
            Map.entry(FEEDBACK_AI, "反馈智能分诊"),
            Map.entry(QUESTION_AI, "题库编题质检"),
            Map.entry(OPS_BRIEF, "周/月经营简报"),
            Map.entry(EVAL_ARENA, "黄金评测竞技场"),
            Map.entry(EMBEDDING, "知识库向量化"));

    private FinopsFeatureCode() {
    }

    public static String forRoleAgent(String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            return ROLE_AGENT_STUDENT;
        }
        return switch (roleCode.trim().toUpperCase(Locale.ROOT)) {
            case "COACH" -> ROLE_AGENT_COACH;
            case "SCHOOL" -> ROLE_AGENT_SCHOOL;
            case "ADMIN" -> ROLE_AGENT_ADMIN;
            default -> ROLE_AGENT_STUDENT;
        };
    }

    public static FinopsTierLevel defaultTierFor(String featureCode) {
        if (featureCode == null || featureCode.isBlank()) {
            return FinopsTierLevel.STANDARD;
        }
        return switch (featureCode.trim().toUpperCase(Locale.ROOT)) {
            case HOME_SUGGESTION, MNEMONIC, VENUE_TIPS, CHAT_COPILOT, FEEDBACK_AI -> FinopsTierLevel.LIGHT;
            case ROLE_AGENT_COACH, ROLE_AGENT_SCHOOL, ROLE_AGENT_ADMIN, OPS_BRIEF -> FinopsTierLevel.FLAGSHIP;
            case EMBEDDING -> FinopsTierLevel.EMBEDDING;
            default -> FinopsTierLevel.STANDARD;
        };
    }

    public static String labelOf(String featureCode) {
        if (featureCode == null || featureCode.isBlank()) {
            return "未知模块";
        }
        String key = featureCode.trim().toUpperCase(Locale.ROOT);
        return LABELS.getOrDefault(key, key);
    }

    public static String normalizeFeature(String raw) {
        if (raw == null || raw.isBlank()) {
            return HOME_CHAT;
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        return trimmed.length() <= 48 ? trimmed : trimmed.substring(0, 48);
    }

    public static String normalizeRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return "SYSTEM";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "GUEST", "STUDENT", "COACH", "SCHOOL", "ADMIN", "SYSTEM" -> upper;
            default -> upper.length() <= 24 ? upper : upper.substring(0, 24);
        };
    }
}
