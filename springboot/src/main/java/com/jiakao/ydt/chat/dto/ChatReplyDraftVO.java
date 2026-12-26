package com.jiakao.ydt.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * IM 驾校/教练 AI 专业答复草稿响应（#8A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatReplyDraftVO(
        Long conversationId,
        String draftText,
        String tone,
        String contextMode,
        List<String> referencedFacts,
        List<String> ragEvidence,
        String source,
        LocalDateTime generatedAt) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_FALLBACK = "FALLBACK";

    public static final String MODE_INTERNAL_COLLAB = "INTERNAL_COLLAB";
    public static final String MODE_SCHOOL_EXTERNAL = "SCHOOL_EXTERNAL";
    public static final String MODE_COACH_STUDENT = "COACH_STUDENT";

    public ChatReplyDraftVO {
        referencedFacts = List.copyOf(referencedFacts == null ? List.of() : referencedFacts);
        ragEvidence = List.copyOf(ragEvidence == null ? List.of() : ragEvidence);
    }
}
