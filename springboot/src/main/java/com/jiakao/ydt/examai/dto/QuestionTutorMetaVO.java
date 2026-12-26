package com.jiakao.ydt.examai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * First-frame 0-LLM metadata emitted as SSE {@code event: meta}.
 */
public record QuestionTutorMetaVO(
        Long questionId,
        Integer subject,
        String chapter,
        String correctAnswer,
        String userAnswer,
        @JsonProperty("isCorrect") boolean isCorrect,
        boolean cacheHit,
        List<RagEvidenceItem> ragEvidence,
        List<SimilarQuestionPreviewVO> similarQuestions,
        int remainingFollowUps
) {
    public QuestionTutorMetaVO {
        ragEvidence = ragEvidence == null ? List.of() : List.copyOf(ragEvidence);
        similarQuestions = similarQuestions == null ? List.of() : List.copyOf(similarQuestions);
    }

    public record RagEvidenceItem(
            String title,
            String snippet,
            String sourceType
    ) {
    }
}
