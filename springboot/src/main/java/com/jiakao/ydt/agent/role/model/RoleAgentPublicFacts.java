package com.jiakao.ydt.agent.role.model;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Bounded, display-safe facts exposed as part of a role-Agent result.
 *
 * <p>The DTO deliberately contains only server-owned projections. It does not
 * expose database identifiers or the raw output of a Tool.</p>
 */
public record RoleAgentPublicFacts(
        List<StudentRisk> studentRisks,
        List<CoachLoad> coachLoads,
        List<Aggregate> aggregates,
        List<TheoryPractice> theoryPractice,
        List<CoachReview> coachReviews
) {

    public RoleAgentPublicFacts {
        studentRisks = List.copyOf(studentRisks == null ? List.of() : studentRisks);
        coachLoads = List.copyOf(coachLoads == null ? List.of() : coachLoads);
        aggregates = List.copyOf(aggregates == null ? List.of() : aggregates);
        theoryPractice = List.copyOf(theoryPractice == null ? List.of() : theoryPractice);
        coachReviews = List.copyOf(coachReviews == null ? List.of() : coachReviews);
    }

    public static RoleAgentPublicFacts empty() {
        return new RoleAgentPublicFacts(List.of(), List.of(), List.of(), List.of(), List.of());
    }

    public record StudentRisk(
            String displayName,
            Integer learningStage,
            LocalDateTime lastAppointmentAt,
            LocalDate lastTrainingDate,
            String latestTrainingSubject,
            Integer latestMockScore,
            String latestExamStatus,
            boolean coachAssigned,
            LocalDateTime dataAsOf
    ) {
        public StudentRisk {
            displayName = safeText(displayName, 128);
            latestTrainingSubject = safeText(latestTrainingSubject, 64);
            latestExamStatus = safeText(latestExamStatus, 64);
        }
    }

    public record CoachLoad(
            String displayName,
            long studentCount,
            long upcomingAppointmentCount,
            long trainingCount,
            LocalDateTime dataAsOf
    ) {
        public CoachLoad {
            displayName = safeText(displayName, 128);
        }
    }

    public record Aggregate(
            String category,
            String value,
            long count,
            LocalDateTime dataAsOf
    ) {
        public Aggregate {
            category = safeText(category, 64);
            value = safeText(value, 128);
        }
    }

    public record TheoryPractice(
            String displayName,
            Integer subject,
            long attempts,
            BigDecimal averageScore,
            Integer latestScore,
            BigDecimal passRate,
            long wrongQuestionCount,
            LocalDateTime lastPracticeAt,
            LocalDateTime dataAsOf
    ) {
        public TheoryPractice {
            displayName = safeText(displayName, 128);
        }
    }

    public record CoachReview(
            String displayName,
            long reviewCount,
            BigDecimal averageCoachStars,
            BigDecimal recentAverageCoachStars,
            LocalDateTime dataAsOf
    ) {
        public CoachReview {
            displayName = safeText(displayName, 128);
        }
    }

    private static String safeText(String value, int maxCodePoints) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(value)
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        int count = safe.codePointCount(0, safe.length());
        return count <= maxCodePoints
                ? safe
                : safe.substring(0, safe.offsetByCodePoints(0, maxCodePoints));
    }
}
