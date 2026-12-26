package com.jiakao.ydt.questionai.dto;

/**
 * 单题批量补全待审解析草稿 VO（含完整权威题目快照，纯读不写库）。
 */
public record QuestionAnalysisDraftVO(
        Long questionId,
        QuestionSnapshotVO snapshot,
        boolean hasFormatAnomaly,
        String formatAnomalyReason,
        String suggestedAnalysis,
        String suggestedChapter,
        String source) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULE = "RULE";
}
