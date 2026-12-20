package com.jiakao.ydt.agent.student;

import com.jiakao.ydt.agent.model.StudentPreferences;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 学员端 Agent 确定性量化备考计划预算（不可变，附带精确双域校验数字白名单）。
 */
public record StudentPlanBudget(
        int dailyMinutes,
        String effectivePace,
        Integer daysToExam,
        int dailyTotalQuestions,
        int dailyWrongReviewQuota,
        int dailyTargetedPracticeQuota,
        int mockExamsPerWeek,
        int targetPassScore,
        int targetSafeScore,
        List<PlanStage> stages
) {

    public StudentPlanBudget {
        effectivePace = effectivePace == null || effectivePace.isBlank()
                ? StudentPreferences.STUDY_PACE_BALANCED
                : effectivePace;
        stages = stages == null ? List.of() : List.copyOf(stages);
    }

    /**
     * 返回允许出现在规划/行动分节及标题中的精确计划预算数字白名单（不可变）。
     */
    public Set<String> allowedBudgetNumbers() {
        LinkedHashSet<String> numbers = new LinkedHashSet<>();
        numbers.add(String.valueOf(dailyMinutes));
        numbers.add(String.valueOf(dailyTotalQuestions));
        numbers.add(String.valueOf(dailyWrongReviewQuota));
        numbers.add(String.valueOf(dailyTargetedPracticeQuota));
        numbers.add(String.valueOf(mockExamsPerWeek));
        numbers.add(String.valueOf(targetPassScore));
        numbers.add(String.valueOf(targetSafeScore));
        if (daysToExam != null) {
            numbers.add(String.valueOf(daysToExam));
        }
        for (PlanStage stage : stages) {
            if (stage.startDay() != null) {
                numbers.add(String.valueOf(stage.startDay()));
            }
            if (stage.endDay() != null) {
                numbers.add(String.valueOf(stage.endDay()));
            }
        }
        return Collections.unmodifiableSet(numbers);
    }

    public String paceChineseLabel() {
        return StudentPreferences.STUDY_PACE_LABELS.getOrDefault(effectivePace, "常规");
    }

    public record PlanStage(
            String phaseLabel,
            Integer startDay,
            Integer endDay,
            String focus,
            String milestone
    ) {
    }
}
