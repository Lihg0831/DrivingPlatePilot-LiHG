package com.jiakao.ydt.feedbackai.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理员官方回复草稿响应 VO（仅预填不自动发送）。
 */
public record FeedbackReplyDraftVO(
        String draftText,
        String suggestedStatus,
        List<String> checkPoints,
        List<String> ragEvidence,
        String source,
        LocalDateTime generatedAt) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULE = "RULE";

    public FeedbackReplyDraftVO {
        checkPoints = List.copyOf(checkPoints == null ? List.of() : checkPoints);
        ragEvidence = List.copyOf(ragEvidence == null ? List.of() : ragEvidence);
    }
}
