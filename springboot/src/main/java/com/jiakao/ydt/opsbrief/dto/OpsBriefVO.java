package com.jiakao.ydt.opsbrief.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Fact-ID 锚定周/月经营简报响应 VO（#10B，兼容 SCHOOL 本校与 ADMIN 全平台）。
 */
public record OpsBriefVO(
        String scopeType,
        String scopeName,
        String periodType,
        int periodDays,
        String periodLabel,
        LocalDate startDate,
        LocalDate endDate,
        String headline,
        List<BriefFactItem> facts,
        List<BriefPointVO> highlights,
        List<BriefPointVO> risks,
        List<BriefActionVO> actions,
        BriefReviewTagsVO reviewTags,
        String markdownReport,
        String source,
        boolean cached,
        int cooldownRemainingSeconds,
        LocalDateTime generatedAt) {

    public static final String SCOPE_SCHOOL = "SCHOOL";
    public static final String SCOPE_ADMIN = "ADMIN";
    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULE = "RULE";

    public OpsBriefVO {
        facts = List.copyOf(facts == null ? List.of() : facts);
        highlights = List.copyOf(highlights == null ? List.of() : highlights);
        risks = List.copyOf(risks == null ? List.of() : risks);
        actions = List.copyOf(actions == null ? List.of() : actions);
        cooldownRemainingSeconds = Math.max(0, cooldownRemainingSeconds);
    }

    public OpsBriefVO withCacheMetadata(boolean cachedFlag, int cooldownSeconds) {
        return new OpsBriefVO(
                scopeType,
                scopeName,
                periodType,
                periodDays,
                periodLabel,
                startDate,
                endDate,
                headline,
                facts,
                highlights,
                risks,
                actions,
                reviewTags,
                markdownReport,
                source,
                cachedFlag,
                Math.max(0, cooldownSeconds),
                generatedAt);
    }

    public record BriefFactItem(
            String factId,
            String label,
            String currentValue,
            String previousValue,
            String deltaText,
            String trend,
            String detail) {

        public static final String TREND_UP = "UP";
        public static final String TREND_DOWN = "DOWN";
        public static final String TREND_FLAT = "FLAT";
        public static final String TREND_NONE = "NONE";
    }

    public record BriefPointVO(
            String title,
            String detail,
            List<String> factIds) {

        public BriefPointVO {
            factIds = List.copyOf(factIds == null ? List.of() : factIds);
        }
    }

    public record BriefActionVO(
            String priority,
            String action,
            String ownerHint,
            List<String> factIds) {

        public BriefActionVO {
            factIds = List.copyOf(factIds == null ? List.of() : factIds);
        }
    }

    public record BriefReviewTagsVO(
            double avgStars,
            int reviewCount,
            List<String> pros,
            List<String> cons,
            String summaryText) {

        public BriefReviewTagsVO {
            pros = List.copyOf(pros == null ? List.of() : pros);
            cons = List.copyOf(cons == null ? List.of() : cons);
        }
    }
}
