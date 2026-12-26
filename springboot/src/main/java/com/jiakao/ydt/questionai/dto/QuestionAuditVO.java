package com.jiakao.ydt.questionai.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 题库一键体检四维诊断报告 VO（#10A，0 外部网络 I/O）。
 */
public record QuestionAuditVO(
        Integer subject,
        int scannedCount,
        long totalCount,
        boolean truncated,
        int healthScore,
        int missingAnalysisCount,
        int dirtyChapterCount,
        int formatAnomalyCount,
        int duplicatePairCount,
        List<MissingAnalysisItem> missingAnalysisItems,
        List<DirtyChapterItem> dirtyChapterItems,
        List<FormatAnomalyItem> formatAnomalyItems,
        List<DuplicatePairVO> duplicatePairs,
        LocalDateTime generatedAt) {

    public QuestionAuditVO {
        missingAnalysisItems = List.copyOf(missingAnalysisItems == null ? List.of() : missingAnalysisItems);
        dirtyChapterItems = List.copyOf(dirtyChapterItems == null ? List.of() : dirtyChapterItems);
        formatAnomalyItems = List.copyOf(formatAnomalyItems == null ? List.of() : formatAnomalyItems);
        duplicatePairs = List.copyOf(duplicatePairs == null ? List.of() : duplicatePairs);
    }

    public record MissingAnalysisItem(
            QuestionSnapshotVO snapshot,
            int currentAnalysisLength) {
    }

    public record DirtyChapterItem(
            QuestionSnapshotVO snapshot,
            String currentChapter,
            String suggestedChapter,
            String reason) {
    }

    public record FormatAnomalyItem(
            QuestionSnapshotVO snapshot,
            String reason) {
    }

    public record DuplicatePairVO(
            QuestionSnapshotVO questionA,
            QuestionSnapshotVO questionB,
            double similarity,
            String matchType) {

        public static final String MATCH_EXACT = "EXACT";
        public static final String MATCH_BIGRAM = "BIGRAM";
    }
}
