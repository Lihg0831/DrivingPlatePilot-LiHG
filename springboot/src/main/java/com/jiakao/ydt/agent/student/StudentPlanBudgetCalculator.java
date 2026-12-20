package com.jiakao.ydt.agent.student;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.TimePressure;
import com.jiakao.ydt.agent.student.StudentPlanBudget.PlanStage;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 服务端确定性备考计划预算器（无状态、0 LLM、无随机数、无 DB 写入）。
 */
@Component
public class StudentPlanBudgetCalculator {

    private static final int DEFAULT_DAILY_MINUTES = 30;
    private static final int MIN_DAILY_QUESTIONS = 15;
    private static final int MAX_DAILY_QUESTIONS = 200;
    private static final int TARGET_PASS_SCORE = 90;
    private static final int TARGET_SAFE_SCORE = 95;

    public StudentPlanBudget calculate(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPreferences prefs) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(diagnostic, "diagnostic");

        int rawMinutes = prefs != null && prefs.dailyMinutes() != null
                ? prefs.dailyMinutes()
                : DEFAULT_DAILY_MINUTES;
        int dailyMinutes = clamp(rawMinutes,
                StudentPreferences.MIN_DAILY_MINUTES, StudentPreferences.MAX_DAILY_MINUTES);

        String effectivePace = resolveEffectivePace(diagnostic, prefs);
        double qpm = resolveQuestionsPerMinute(subject, effectivePace);
        int rawDailyQuestions = (int) Math.round(dailyMinutes * qpm);
        int dailyTotalQuestions = clamp(roundToNearest5(rawDailyQuestions),
                MIN_DAILY_QUESTIONS, MAX_DAILY_QUESTIONS);

        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        int wrongBookCount = wrongBook == null ? 0 : Math.max(0, wrongBook.questionCount());
        int stubbornCount = wrongBook == null ? 0 : Math.max(0, wrongBook.stubbornQuestionCount());
        int dailyWrongReviewQuota = computeWrongReviewQuota(
                dailyTotalQuestions, wrongBookCount, stubbornCount, prefs);
        int dailyTargetedPracticeQuota = Math.max(0, dailyTotalQuestions - dailyWrongReviewQuota);

        Integer daysToExam = diagnostic.daysToExam();
        int mockExamsPerWeek = resolveMockExamsPerWeek(effectivePace, daysToExam);
        List<PlanStage> stages = buildStages(daysToExam);

        return new StudentPlanBudget(
                dailyMinutes,
                effectivePace,
                daysToExam,
                dailyTotalQuestions,
                dailyWrongReviewQuota,
                dailyTargetedPracticeQuota,
                mockExamsPerWeek,
                TARGET_PASS_SCORE,
                TARGET_SAFE_SCORE,
                stages
        );
    }

    private String resolveEffectivePace(StudentDiagnosticSummary diagnostic, StudentPreferences prefs) {
        if (prefs != null && prefs.studyPace() != null && !prefs.studyPace().isBlank()) {
            String normalized = prefs.studyPace().trim().toUpperCase(Locale.ROOT);
            if (StudentPreferences.ALLOWED_STUDY_PACES.contains(normalized)) {
                return normalized;
            }
        }
        return diagnostic.timePressure() == TimePressure.SPRINT
                ? StudentPreferences.STUDY_PACE_SPRINT
                : StudentPreferences.STUDY_PACE_BALANCED;
    }

    private double resolveQuestionsPerMinute(int subject, String effectivePace) {
        boolean isSubject4 = subject == 4;
        return switch (effectivePace) {
            case StudentPreferences.STUDY_PACE_RELAXED -> isSubject4 ? 1.0 : 1.2;
            case StudentPreferences.STUDY_PACE_SPRINT -> isSubject4 ? 1.5 : 1.8;
            default -> isSubject4 ? 1.3 : 1.5;
        };
    }

    private int computeWrongReviewQuota(
            int dailyTotalQuestions,
            int wrongBookCount,
            int stubbornCount,
            StudentPreferences prefs) {
        if (wrongBookCount <= 0) {
            return 0;
        }
        boolean emphasizeWrongBook = hasFocus(prefs, StudentPreferences.FOCUS_WRONG_BOOK)
                || wrongBookCount >= 20
                || stubbornCount >= 5;
        double wrongRatio = emphasizeWrongBook ? 0.45 : 0.30;
        int candidate = roundToNearest5(dailyTotalQuestions * wrongRatio);
        int floor = Math.min(wrongBookCount, 5);
        return Math.min(dailyTotalQuestions, Math.min(wrongBookCount, Math.max(floor, candidate)));
    }

    private boolean hasFocus(StudentPreferences prefs, String targetFocus) {
        if (prefs == null || prefs.focusAreas().isEmpty()) {
            return false;
        }
        return prefs.focusAreas().stream()
                .filter(Objects::nonNull)
                .anyMatch(area -> targetFocus.equalsIgnoreCase(area.trim()));
    }

    private int resolveMockExamsPerWeek(String effectivePace, Integer daysToExam) {
        return switch (effectivePace) {
            case StudentPreferences.STUDY_PACE_SPRINT ->
                    (daysToExam != null && daysToExam >= 1 && daysToExam <= 7)
                            ? Math.min(daysToExam, 5)
                            : 5;
            case StudentPreferences.STUDY_PACE_RELAXED -> 2;
            default -> 3;
        };
    }

    private List<PlanStage> buildStages(Integer daysToExam) {
        if (daysToExam == null) {
            return List.of(
                    new PlanStage("第一阶段：基础查漏", null, null,
                            "梳理薄弱章节并建立错题复盘习惯", "形成稳定日常刷题节奏"),
                    new PlanStage("第二阶段：薄弱强化", null, null,
                            "集中攻克易混考点与顽固错题", "错题反复率明显下降"),
                    new PlanStage("第三阶段：全真冲刺", null, null,
                            "全真模拟控时与考前错题回看", "稳定达到稳妥目标线")
            );
        }
        if (daysToExam == 0) {
            return List.of(
                    new PlanStage("考前当天：快速过错题与稳态热身", 0, 0,
                            "浏览高频错题与易混知识点并保持平和心态", "以稳健节奏完成考前热身")
            );
        }
        if (daysToExam == 1 || daysToExam == 2) {
            int lastStart = daysToExam == 1 ? 1 : 2;
            return List.of(
                    new PlanStage("第1天：高频错题清零与易混复盘", 1, 1,
                            "优先清理高频与顽固错题，复盘易混规则", "完成重点错题过筛"),
                    new PlanStage("考前最后冲刺：全真模拟与错题回看", lastStart, daysToExam,
                            "按考场节奏完成全真模拟并回看新增错题", "保持稳态自信应考")
            );
        }
        int d1 = Math.max(1, (int) Math.floor(daysToExam * 0.4));
        int d2 = Math.max(d1 + 1, Math.min(daysToExam - 1, (int) Math.floor(daysToExam * 0.75)));
        return List.of(
                new PlanStage(formatDayRange(1, d1), 1, d1,
                        "优先清理高频与顽固错题，补齐薄弱章节基础", "建立稳定的错题回看节奏"),
                new PlanStage(formatDayRange(d1 + 1, d2), d1 + 1, d2,
                        "强化易混考点与专项突破，穿插模拟检验", "模拟成绩稳步抬升"),
                new PlanStage(formatDayRange(d2 + 1, daysToExam), d2 + 1, daysToExam,
                        "全真模拟控时训练并回看考前错题清单", "达到稳妥目标线并从容应考")
        );
    }

    private String formatDayRange(int startDay, int endDay) {
        return startDay == endDay
                ? "第" + startDay + "天"
                : "第" + startDay + "-" + endDay + "天";
    }

    private int roundToNearest5(double value) {
        return ((int) Math.round(value / 5.0)) * 5;
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
