package com.jiakao.ydt.venueai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 考场线路 AI 3 分钟避坑清单响应 VO（#6A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VenueRouteTipsVO(
        Long routeId,
        Long venueId,
        String venueName,
        String routeName,
        String subjectHint,
        String summary,
        List<PitfallItem> pitfalls,
        List<String> preExamChecklist,
        List<String> ragEvidence,
        String source,
        boolean cached,
        int cooldownRemainingSeconds,
        LocalDateTime generatedAt) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_FALLBACK = "FALLBACK";

    public VenueRouteTipsVO {
        pitfalls = List.copyOf(pitfalls == null ? List.of() : pitfalls);
        preExamChecklist = List.copyOf(preExamChecklist == null ? List.of() : preExamChecklist);
        ragEvidence = List.copyOf(ragEvidence == null ? List.of() : ragEvidence);
    }

    public VenueRouteTipsVO withCacheMetadata(boolean cachedFlag, int cooldownRemaining) {
        return new VenueRouteTipsVO(
                routeId,
                venueId,
                venueName,
                routeName,
                subjectHint,
                summary,
                pitfalls,
                preExamChecklist,
                ragEvidence,
                source,
                cachedFlag,
                Math.max(0, cooldownRemaining),
                generatedAt);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PitfallItem(
            String title,
            String severity,
            String actionTip,
            String deductionHint) {
    }
}
