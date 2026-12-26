package com.jiakao.ydt.coachai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 教练学员抽屉 AI 带教备课卡响应（#7B）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StudentPrepCardVO(
        Long studentId,
        String studentName,
        int learningStage,
        String learningStageLabel,
        String readinessLevel,
        String readinessLabel,
        String headline,
        PrepMetrics metrics,
        String recommendedSubject,
        int recommendedMinutes,
        List<String> todayFocus,
        List<String> cautionPoints,
        List<String> drillSequence,
        String coachScript,
        String source,
        boolean cached,
        int cooldownRemainingSeconds,
        LocalDateTime generatedAt) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_FALLBACK = "FALLBACK";

    public static final String READINESS_READY = "READY";
    public static final String READINESS_ATTENTION = "ATTENTION";
    public static final String READINESS_HIGH_RISK = "HIGH_RISK";

    public StudentPrepCardVO {
        todayFocus = List.copyOf(todayFocus == null ? List.of() : todayFocus);
        cautionPoints = List.copyOf(cautionPoints == null ? List.of() : cautionPoints);
        drillSequence = List.copyOf(drillSequence == null ? List.of() : drillSequence);
    }

    public StudentPrepCardVO withCacheMetadata(boolean cachedFlag, int cooldownRemaining) {
        return new StudentPrepCardVO(
                studentId,
                studentName,
                learningStage,
                learningStageLabel,
                readinessLevel,
                readinessLabel,
                headline,
                metrics,
                recommendedSubject,
                recommendedMinutes,
                todayFocus,
                cautionPoints,
                drillSequence,
                coachScript,
                source,
                cachedFlag,
                Math.max(0, cooldownRemaining),
                generatedAt);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PrepMetrics(
            Double subject1AvgScore,
            int subject1WrongCount,
            Double subject4AvgScore,
            int subject4WrongCount,
            int recent14dTrainingCount,
            String recent14dTrainingHours,
            Integer latestTrainingScore,
            String latestTrainingDate,
            int upcomingAppointmentCount,
            Integer daysSinceLastActivity,
            String worstRepeatSubject,
            int worstRepeatFails) {
    }
}
