package com.jiakao.ydt.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * IM 固定业务群 AI 群重点总结响应（#8B）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatGroupSummaryVO(
        Long conversationId,
        String status,
        String headline,
        List<String> keyPoints,
        List<String> actionItems,
        List<String> unresolvedQuestions,
        String essenceDraft,
        int analyzedCount,
        String timeRange,
        String source,
        boolean canPinEssence,
        int currentPinnedCount,
        int maxPinnedCount,
        boolean cached,
        int cooldownRemainingSeconds,
        LocalDateTime generatedAt) {

    public static final String STATUS_READY = "READY";
    public static final String STATUS_INSUFFICIENT_MESSAGES = "INSUFFICIENT_MESSAGES";

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_FALLBACK = "FALLBACK";
    public static final String SOURCE_NONE = "NONE";

    public ChatGroupSummaryVO {
        keyPoints = List.copyOf(keyPoints == null ? List.of() : keyPoints);
        actionItems = List.copyOf(actionItems == null ? List.of() : actionItems);
        unresolvedQuestions = List.copyOf(unresolvedQuestions == null ? List.of() : unresolvedQuestions);
    }
}
