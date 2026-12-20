package com.jiakao.ydt.agent.school;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 驾校端 Agent v2 与实时教练质量监测引擎共用的全景事实模型（严格按 schoolId 隔离，零学员/教练敏感 PII）。
 */
public final class SchoolCoachQualityFacts {

    private SchoolCoachQualityFacts() {
    }

    public record SubjectRepeatSummary(
            String examSubject,
            String subjectLabel,
            int studentCount) {
    }

    public record CoachPortrait(
            Long coachId,
            Long userId,
            String displayName,
            String specialty,
            // Reviews
            int reviewCount,
            Double averageCoachStars,
            Double recentAverageCoachStars,
            int lowStarReviewCount,
            List<String> recentLowStarSnippets,
            // Students & Progress
            int totalStudentCount,
            int activeStudentCount,
            int graduatedStudentCount,
            int stalledStudentCount,
            int recent14dTrainingCount,
            double recent14dTrainingHours,
            int upcomingAppointmentCount,
            // Real exams & theory
            int repeatExamStudentCount,
            List<SubjectRepeatSummary> repeatSubjectBreakdown,
            int realExamTotalCount,
            int realExamPassCount,
            Double realExamPassRate,
            int theoryMockAttempts,
            Double theoryAverageScore,
            Double theoryPassRate) {

        public CoachPortrait {
            displayName = sanitizeName(displayName);
            specialty = sanitizeShort(specialty, 64);
            recentLowStarSnippets = recentLowStarSnippets == null ? List.of() : List.copyOf(recentLowStarSnippets);
            repeatSubjectBreakdown = repeatSubjectBreakdown == null ? List.of() : List.copyOf(repeatSubjectBreakdown);
        }

        public double stalledRatio() {
            if (activeStudentCount <= 0) {
                return 0.0;
            }
            return (double) stalledStudentCount / (double) activeStudentCount;
        }

        public Double effectiveStars() {
            return recentAverageCoachStars != null ? recentAverageCoachStars : averageCoachStars;
        }

        public String repeatSubjectsText() {
            if (repeatSubjectBreakdown.isEmpty()) {
                return "";
            }
            return repeatSubjectBreakdown.stream()
                    .map(s -> s.subjectLabel() + " " + s.studentCount() + " 人")
                    .reduce((a, b) -> a + "、" + b)
                    .orElse("");
        }
    }

    public record Snapshot(
            Long schoolId,
            int periodDays,
            LocalDateTime dataAsOf,
            List<CoachPortrait> coaches,
            int unassignedStudentCount,
            Map<String, Integer> enrollmentStatusCounts) {

        public Snapshot {
            coaches = coaches == null ? List.of() : List.copyOf(coaches);
            enrollmentStatusCounts = enrollmentStatusCounts == null ? Map.of() : Map.copyOf(enrollmentStatusCounts);
        }

        public boolean isEmpty() {
            return coaches.isEmpty();
        }
    }

    private static String sanitizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "教练";
        }
        String clean = RoleAgentSensitiveDataPolicy.redactModelText(raw).trim();
        return clean.length() <= 64 ? clean : clean.substring(0, 64);
    }

    private static String sanitizeShort(String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t]+", " ").trim();
        if (clean.codePointCount(0, clean.length()) <= maxCodePoints) {
            return clean;
        }
        return clean.substring(0, clean.offsetByCodePoints(0, maxCodePoints));
    }
}
