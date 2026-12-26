package com.jiakao.ydt.feedbackai.dto;

import java.util.Locale;

/**
 * 官方回复草稿生成请求体（#9）。
 */
public record FeedbackReplyDraftRequest(String tone) {

    public static final String TONE_OFFICIAL = "OFFICIAL";
    public static final String TONE_EMPATHETIC = "EMPATHETIC";
    public static final String TONE_CONCISE = "CONCISE";

    public String normalizedTone() {
        if (tone == null || tone.isBlank()) {
            return TONE_OFFICIAL;
        }
        String upper = tone.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case TONE_EMPATHETIC, TONE_CONCISE -> upper;
            default -> TONE_OFFICIAL;
        };
    }
}
