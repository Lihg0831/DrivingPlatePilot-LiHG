package com.jiakao.ydt.examai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Deterministic post-exam loss attribution breakdown plus concise AI summary and targeted drill CTA.
 */
public record ExamReviewSummaryVO(
        Integer subject,
        int score,
        int totalCount,
        int correctCount,
        int wrongCount,
        Integer durationSec,
        Integer avgSecondsPerQuestion,
        String paceLabel,
        List<ChapterStat> chapterBreakdown,
        List<QTypeStat> qTypeBreakdown,
        String aiSummary,
        boolean aiDegraded,
        RecommendedDrill recommendedDrill
) {
    public ExamReviewSummaryVO {
        chapterBreakdown = chapterBreakdown == null ? List.of() : List.copyOf(chapterBreakdown);
        qTypeBreakdown = qTypeBreakdown == null ? List.of() : List.copyOf(qTypeBreakdown);
        paceLabel = paceLabel == null ? "" : paceLabel;
        aiSummary = aiSummary == null ? "" : aiSummary;
    }

    public record ChapterStat(
            String chapter,
            int totalInExam,
            int wrongCount,
            double wrongRate
    ) {
    }

    public record QTypeStat(
            @JsonProperty("qType") Integer qType,
            String label,
            int totalInExam,
            int wrongCount,
            double wrongRate
    ) {
    }

    public record RecommendedDrill(
            Integer subject,
            String mode,
            int questionCount,
            List<Long> seedQuestionIds,
            List<String> focusChapters
    ) {
        public RecommendedDrill {
            seedQuestionIds = seedQuestionIds == null ? List.of() : List.copyOf(seedQuestionIds);
            focusChapters = focusChapters == null ? List.of() : List.copyOf(focusChapters);
        }
    }
}
