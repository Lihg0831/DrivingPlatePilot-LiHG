package com.jiakao.ydt.questionai.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 新增/编辑单题 AI 编题质检助手响应 VO（#10A）。
 */
public record QuestionAssistVO(
        String suggestedAnalysis,
        String suggestedChapter,
        AnswerAuditVO answerAudit,
        List<String> formatWarnings,
        List<DuplicateCandidateVO> duplicateCandidates,
        List<String> ragEvidence,
        String source,
        LocalDateTime generatedAt) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULE = "RULE";

    public QuestionAssistVO {
        formatWarnings = List.copyOf(formatWarnings == null ? List.of() : formatWarnings);
        duplicateCandidates = List.copyOf(duplicateCandidates == null ? List.of() : duplicateCandidates);
        ragEvidence = List.copyOf(ragEvidence == null ? List.of() : ragEvidence);
    }

    public record AnswerAuditVO(
            String status,
            String currentAnswer,
            String suggestedAnswer,
            String reason) {

        public static final String STATUS_MATCH = "MATCH";
        public static final String STATUS_MISMATCH = "MISMATCH";
        public static final String STATUS_NEED_REVIEW = "NEED_REVIEW";
    }

    public record DuplicateCandidateVO(
            Long id,
            Integer subject,
            @JsonProperty("qType") @JsonAlias("qtype") Integer qType,
            String title,
            String chapter,
            double similarity,
            String matchSource) {

        public static final String MATCH_VECTOR = "VECTOR";
        public static final String MATCH_TEXT = "TEXT";
    }
}
