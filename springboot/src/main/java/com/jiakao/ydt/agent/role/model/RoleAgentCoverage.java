package com.jiakao.ydt.agent.role.model;

import java.time.LocalDateTime;

/** Public coverage metadata for the fact snapshot used by a role-Agent result. */
public record RoleAgentCoverage(
        int studentRiskRows,
        int coachLoadRows,
        int aggregateRows,
        int theoryPracticeRows,
        int coachReviewRows,
        int subjectOneRows,
        int subjectFourRows,
        LocalDateTime dataAsOf
) {

    public RoleAgentCoverage {
        if (studentRiskRows < 0 || coachLoadRows < 0 || aggregateRows < 0
                || theoryPracticeRows < 0 || coachReviewRows < 0
                || subjectOneRows < 0 || subjectFourRows < 0) {
            throw new IllegalArgumentException("事实覆盖数量不能为负数");
        }
    }

    public static RoleAgentCoverage empty() {
        return new RoleAgentCoverage(0, 0, 0, 0, 0, 0, 0, null);
    }
}
