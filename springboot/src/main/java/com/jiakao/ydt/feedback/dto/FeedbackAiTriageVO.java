package com.jiakao.ydt.feedback.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 管理员专属平台反馈 AI 分诊元数据 VO（#9）。
 *
 * <p>置于 {@code feedback.dto} 避免与 {@code feedbackai} 产生包循环依赖；
 * 非管理员视图恒为 {@code null}。</p>
 */
public record FeedbackAiTriageVO(
        String sentiment,
        String aiUrgency,
        boolean urgencyMismatch,
        String clusterKey,
        String clusterLabel,
        String summary,
        String source,
        LocalDateTime triagedAt,
        int similarCount,
        List<SimilarFeedbackBrief> similarFeedbacks,
        int cooldownRemainingSeconds) {

    public static final String SENTIMENT_POSITIVE = "POSITIVE";
    public static final String SENTIMENT_NEUTRAL = "NEUTRAL";
    public static final String SENTIMENT_FRUSTRATED = "FRUSTRATED";
    public static final String SENTIMENT_ANGRY = "ANGRY";

    public static final String URGENCY_LOW = "LOW";
    public static final String URGENCY_MEDIUM = "MEDIUM";
    public static final String URGENCY_HIGH = "HIGH";
    public static final String URGENCY_CRITICAL = "CRITICAL";

    public static final String SOURCE_RULE = "RULE";
    public static final String SOURCE_LLM = "LLM";

    public FeedbackAiTriageVO {
        similarFeedbacks = List.copyOf(similarFeedbacks == null ? List.of() : similarFeedbacks);
        similarCount = Math.max(0, similarCount);
        cooldownRemainingSeconds = Math.max(0, cooldownRemainingSeconds);
    }

    public FeedbackAiTriageVO withCooldownRemainingSeconds(int seconds) {
        return new FeedbackAiTriageVO(
                sentiment,
                aiUrgency,
                urgencyMismatch,
                clusterKey,
                clusterLabel,
                summary,
                source,
                triagedAt,
                similarCount,
                similarFeedbacks,
                Math.max(0, seconds));
    }

    /**
     * 判断提交人自选紧急度与 AI 评估真实紧急度是否存在明显偏离。
     */
    public static boolean computeUrgencyMismatch(String submitterUrgency, String aiUrgency) {
        if (submitterUrgency == null || aiUrgency == null) {
            return false;
        }
        String sub = submitterUrgency.trim().toUpperCase(Locale.ROOT);
        String ai = aiUrgency.trim().toUpperCase(Locale.ROOT);
        if (("INFO".equals(sub) || "NORMAL".equals(sub))
                && (URGENCY_HIGH.equals(ai) || URGENCY_CRITICAL.equals(ai))) {
            return true;
        }
        return "URGENT".equals(sub) && URGENCY_LOW.equals(ai);
    }

    public static String formatClusterLabel(String clusterKey, String roleCode) {
        if (clusterKey == null || clusterKey.isBlank()) {
            return "";
        }
        String trimmed = clusterKey.trim();
        int idx = trimmed.indexOf(':');
        if (idx <= 0 || idx >= trimmed.length() - 1) {
            return trimmed;
        }
        String cat = trimmed.substring(0, idx).trim();
        String sub = trimmed.substring(idx + 1).trim();
        String catLabel = (roleCode != null && !roleCode.isBlank())
                ? FeedbackCategoryCatalog.labelOf(roleCode, cat)
                : FeedbackCategoryCatalog.labelOfAnyRole(cat);
        if (catLabel == null || catLabel.isBlank() || catLabel.equalsIgnoreCase(cat)) {
            catLabel = FeedbackCategoryCatalog.labelOfAnyRole(cat);
        }
        return catLabel + " · " + sub;
    }

    public record SimilarFeedbackBrief(
            Long id,
            String title,
            String status,
            String urgency,
            String aiUrgency,
            LocalDateTime createTime) {
    }
}
