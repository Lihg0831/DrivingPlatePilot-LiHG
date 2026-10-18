package com.jiakao.ydt.agent.role.facts;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

/** Whitelisted, display-safe projections returned by role-Agent readers. */
public final class RoleAgentFactRows {

    /** Shared score boundary used to identify theory weaknesses. */
    public static final int THEORY_WEAKNESS_SCORE_THRESHOLD = 90;

    private RoleAgentFactRows() {
    }

    public record CoachStudentRiskRow(
            @JsonIgnore
            Long studentId,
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
        public CoachStudentRiskRow {
            validateInternalId(studentId, "studentId");
            displayName = bound(displayName, 128);
            latestTrainingSubject = allowedSubject(latestTrainingSubject);
            latestExamStatus = bound(latestExamStatus, 64);
        }

        /** Compatibility constructor for callers that only have display-safe fields. */
        public CoachStudentRiskRow(
                String displayName,
                Integer learningStage,
                LocalDateTime lastAppointmentAt,
                LocalDate lastTrainingDate,
                String latestTrainingSubject,
                Integer latestMockScore,
                String latestExamStatus,
                boolean coachAssigned,
                LocalDateTime dataAsOf) {
            this(null, displayName, learningStage, lastAppointmentAt, lastTrainingDate,
                    latestTrainingSubject, latestMockScore, latestExamStatus, coachAssigned, dataAsOf);
        }
    }

    public record CoachLoadRow(
            @JsonIgnore
            Long coachId,
            String displayName,
            long studentCount,
            long upcomingAppointmentCount,
            long trainingCount,
            LocalDateTime dataAsOf
    ) {
        public CoachLoadRow {
            validateInternalId(coachId, "coachId");
            displayName = bound(displayName, 128);
        }

        /** Compatibility constructor for callers that only have display-safe fields. */
        public CoachLoadRow(
                String displayName,
                long studentCount,
                long upcomingAppointmentCount,
                long trainingCount,
                LocalDateTime dataAsOf) {
            this(null, displayName, studentCount, upcomingAppointmentCount, trainingCount, dataAsOf);
        }
    }

    public record AggregateRow(
            String category,
            String value,
            long count,
            LocalDateTime dataAsOf
    ) {
        public AggregateRow {
            category = bound(category, 64);
            value = bound(value, 128);
        }
    }

    public record TheoryPracticeRow(
            @JsonIgnore
            Long studentId,
            String displayName,
            Integer subject,
            long attempts,
            BigDecimal averageScore,
            Integer latestScore,
            BigDecimal passRate,
            long wrongQuestionCount,
            long wrongBookQuestionCount,
            List<Integer> wrongBookBreakdownCounts,
            LocalDateTime lastPracticeAt,
            LocalDateTime dataAsOf
    ) {
        /**
         * 错题本题型/章节分布计数的上限：{@code WrongBookTool} 每次最多读 100 道错题，
         * 因此两段分布合计不可能超过这个数。
         */
        private static final int MAX_WRONG_BOOK_BREAKDOWN = 128;

        public TheoryPracticeRow {
            validateInternalId(studentId, "studentId");
            displayName = bound(displayName, 128);
            if (subject == null || (subject != 1 && subject != 4)) {
                throw new IllegalArgumentException("理论事实只允许科目一和科目四");
            }
            if (attempts < 0 || attempts > 100_000 || wrongQuestionCount < 0 || wrongQuestionCount > 100_000
                    || wrongBookQuestionCount < 0 || wrongBookQuestionCount > 100_000) {
                throw new IllegalArgumentException("理论事实数量超出范围");
            }
            List<Integer> rawBreakdown = wrongBookBreakdownCounts == null
                    ? List.of() : wrongBookBreakdownCounts;
            if (rawBreakdown.size() > MAX_WRONG_BOOK_BREAKDOWN) {
                throw new IllegalArgumentException("错题分布超出范围");
            }
            for (Integer count : rawBreakdown) {
                if (count == null || count < 0 || count > 100_000) {
                    throw new IllegalArgumentException("错题分布超出范围");
                }
            }
            wrongBookBreakdownCounts = List.copyOf(rawBreakdown);
            averageScore = boundedScore(averageScore);
            latestScore = boundedScore(latestScore);
            passRate = boundedRate(passRate);
        }

        /**
         * 兼容构造器：理论事实的三条 {@code @Select} 都投影 10 列（{@code s.id AS studentId, displayName,
         * subject, attempts, averageScore, latestScore, passRate, wrongQuestionCount, lastPracticeAt,
         * dataAsOf}），而 MyBatis 的构造器自动映射按"<strong>参数个数 + 逐位置类型</strong>"挑选构造器
         * （{@code DefaultResultSetHandler#findUsableConstructorByArgTypes}，默认关闭按名匹配）。
         *
         * <p>错题本扩展字段因此<strong>必须</strong>在这个 10 参形状上取默认值：若只保留 12 参的规范构造器，
         * 10 列的投影会找不到任何可用构造器并抛 {@code No constructor found in ...}——
         * 那是教练/驾校/管理员读事实链路的整体故障，不是测试问题。</p>
         */
        public TheoryPracticeRow(
                Long studentId,
                String displayName,
                Integer subject,
                long attempts,
                BigDecimal averageScore,
                Integer latestScore,
                BigDecimal passRate,
                long wrongQuestionCount,
                LocalDateTime lastPracticeAt,
                LocalDateTime dataAsOf) {
            this(studentId, displayName, subject, attempts, averageScore, latestScore, passRate,
                    wrongQuestionCount, 0, List.of(), lastPracticeAt, dataAsOf);
        }

        /** Compatibility constructor for callers that only have display-safe fields. */
        public TheoryPracticeRow(
                String displayName,
                Integer subject,
                long attempts,
                BigDecimal averageScore,
                Integer latestScore,
                BigDecimal passRate,
                long wrongQuestionCount,
                LocalDateTime lastPracticeAt,
                LocalDateTime dataAsOf) {
            this(null, displayName, subject, attempts, averageScore, latestScore, passRate,
                    wrongQuestionCount, 0, List.of(), lastPracticeAt, dataAsOf);
        }
    }

    public record CoachReviewRow(
            @JsonIgnore
            Long coachId,
            String displayName,
            long reviewCount,
            BigDecimal averageCoachStars,
            BigDecimal recentAverageCoachStars,
            LocalDateTime dataAsOf
    ) {
        public CoachReviewRow {
            validateInternalId(coachId, "coachId");
            displayName = bound(displayName, 128);
            if (reviewCount < 0 || reviewCount > 100_000) {
                throw new IllegalArgumentException("评价数量超出范围");
            }
            averageCoachStars = boundedStars(averageCoachStars);
            recentAverageCoachStars = boundedStars(recentAverageCoachStars);
        }

        /** Compatibility constructor for callers that only have display-safe fields. */
        public CoachReviewRow(
                String displayName,
                long reviewCount,
                BigDecimal averageCoachStars,
                BigDecimal recentAverageCoachStars,
                LocalDateTime dataAsOf) {
            this(null, displayName, reviewCount, averageCoachStars,
                    recentAverageCoachStars, dataAsOf);
        }
    }

    static String bound(String value, int maxCodePoints) {
        if (value == null) {
            return null;
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(value);
        int codePoints = redacted.codePointCount(0, redacted.length());
        if (codePoints <= maxCodePoints) {
            return redacted;
        }
        return redacted.substring(0, redacted.offsetByCodePoints(0, maxCodePoints));
    }

    private static BigDecimal boundedScore(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("分数超出范围");
        }
        return value;
    }

    private static Integer boundedScore(Integer value) {
        if (value == null) {
            return null;
        }
        if (value < 0 || value > 100) {
            throw new IllegalArgumentException("分数超出范围");
        }
        return value;
    }

    private static BigDecimal boundedRate(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("通过率超出范围");
        }
        return value;
    }

    private static BigDecimal boundedStars(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(BigDecimal.valueOf(5)) > 0) {
            throw new IllegalArgumentException("评价星级超出范围");
        }
        return value;
    }

    private static String allowedSubject(String value) {
        return value == null || value.equals("SUBJECT2") || value.equals("SUBJECT3") ? value : null;
    }

    private static void validateInternalId(Long value, String fieldName) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(fieldName + " 必须为正数");
        }
    }
}
