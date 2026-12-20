package com.jiakao.ydt.agent.student;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.PaceDiagnosis;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.ReadinessLevel;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.TimePressure;
import com.jiakao.ydt.agent.student.StudentPlanBudget.PlanStage;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StudentDiagnosticAndBudgetTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 12, 19, 10, 0);

    private final StudentDiagnosticEngine diagnosticEngine = new StudentDiagnosticEngine();
    private final StudentPlanBudgetCalculator budgetCalculator = new StudentPlanBudgetCalculator();

    // ------------------------------------------------------------------
    // 1. ReadinessLevel & labels
    // ------------------------------------------------------------------

    @Test
    void readinessLevelCoversAllFourBranchesAndChineseLabels() {
        // NOT_STARTED: no exam history and wrongBookCount == 0 (or wrongBook == null)
        StudentDiagnosticSummary notStarted = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), wrongBook(1, 0, 0, Map.of()), null, null), null, TODAY);
        assertThat(notStarted.readinessLevel()).isEqualTo(ReadinessLevel.NOT_STARTED);
        assertThat(notStarted.readinessLevel().label()).isEqualTo("待开始模拟");

        StudentDiagnosticSummary notStartedNullWrongBook = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null), null, TODAY);
        assertThat(notStartedNullWrongBook.readinessLevel()).isEqualTo(ReadinessLevel.NOT_STARTED);

        // EXAM_READY: examCount >= 3 && recentPassStreak >= 3 && stubbornWrongCount <= 3
        StudentDiagnosticSummary examReady = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 92.0, 100.0, 3, 18, 1800), wrongBook(1, 8, 3, Map.of()), null, null),
                null, TODAY);
        assertThat(examReady.readinessLevel()).isEqualTo(ReadinessLevel.EXAM_READY);
        assertThat(examReady.readinessLevel().label()).isEqualTo("备考稳态");

        // EXAM_READY boundary: stubbornWrongCount == 4 falls through to CONSOLIDATING
        StudentDiagnosticSummary tooManyStubborn = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 92.0, 100.0, 3, 18, 1800), wrongBook(1, 8, 4, Map.of()), null, null),
                null, TODAY);
        assertThat(tooManyStubborn.readinessLevel()).isEqualTo(ReadinessLevel.CONSOLIDATING);

        // EXAM_READY boundary: examCount == 2 falls through to CONSOLIDATING
        StudentDiagnosticSummary onlyTwoExams = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 2, 92.0, 100.0, 2, 18, 1800), wrongBook(1, 2, 0, Map.of()), null, null),
                null, TODAY);
        assertThat(onlyTwoExams.readinessLevel()).isEqualTo(ReadinessLevel.CONSOLIDATING);

        // NEEDS_FOUNDATION: averageScore < 80
        StudentDiagnosticSummary lowAvg = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 4, 79.9, 75.0, 0, 18, 1800), wrongBook(1, 5, 1, Map.of()), null, null),
                null, TODAY);
        assertThat(lowAvg.readinessLevel()).isEqualTo(ReadinessLevel.NEEDS_FOUNDATION);
        assertThat(lowAvg.readinessLevel().label()).isEqualTo("基础筑牢");

        // NEEDS_FOUNDATION: passRate < 60 even if averageScore >= 80
        StudentDiagnosticSummary lowPassRate = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 4, 82.0, 50.0, 1, 18, 1800), wrongBook(1, 5, 1, Map.of()), null, null),
                null, TODAY);
        assertThat(lowPassRate.readinessLevel()).isEqualTo(ReadinessLevel.NEEDS_FOUNDATION);

        // NEEDS_FOUNDATION: no exam history but wrongBookCount >= 20
        StudentDiagnosticSummary manyWrongsNoExam = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), wrongBook(1, 20, 2, Map.of()), null, null), null, TODAY);
        assertThat(manyWrongsNoExam.readinessLevel()).isEqualTo(ReadinessLevel.NEEDS_FOUNDATION);

        // CONSOLIDATING: no exam history with 1..19 wrong questions
        StudentDiagnosticSummary fewWrongsNoExam = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), wrongBook(1, 19, 0, Map.of()), null, null), null, TODAY);
        assertThat(fewWrongsNoExam.readinessLevel()).isEqualTo(ReadinessLevel.CONSOLIDATING);
        assertThat(fewWrongsNoExam.readinessLevel().label()).isEqualTo("查漏补缺");

        // CONSOLIDATING: averageScore >= 80 && passRate >= 60 && streak < 3
        StudentDiagnosticSummary consolidating = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 5, 86.0, 60.0, 2, 18, 1800), wrongBook(1, 10, 2, Map.of()), null, null),
                null, TODAY);
        assertThat(consolidating.readinessLevel()).isEqualTo(ReadinessLevel.CONSOLIDATING);
    }

    // ------------------------------------------------------------------
    // 2. PaceDiagnosis per-question thresholds (immune to short drills)
    // ------------------------------------------------------------------

    @Test
    void paceDiagnosisUsesPerQuestionThresholdsForSubject1AndSubject4() {
        // Missing timing or zero exams -> INSUFFICIENT_DATA
        StudentDiagnosticSummary nullPace = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 85.0, 66.7, 1, null, null), null, null, null), null, TODAY);
        assertThat(nullPace.paceDiagnosis()).isEqualTo(PaceDiagnosis.INSUFFICIENT_DATA);
        assertThat(nullPace.paceDiagnosis().label()).isEqualTo("暂无用时样本");

        StudentDiagnosticSummary zeroExams = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 0, 0.0, 0.0, 0, 5, null), null, null, null), null, TODAY);
        assertThat(zeroExams.paceDiagnosis()).isEqualTo(PaceDiagnosis.INSUFFICIENT_DATA);

        // Subject 1: < 8s && avg < 90 -> TOO_FAST_CARELESS
        StudentDiagnosticSummary s1FastCareless = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 89.9, 66.7, 0, 7, 700), null, null, null), null, TODAY);
        assertThat(s1FastCareless.paceDiagnosis()).isEqualTo(PaceDiagnosis.TOO_FAST_CARELESS);
        assertThat(s1FastCareless.paceDiagnosis().label()).isEqualTo("答题偏快易审题失误");

        // Subject 1: < 8s && avg >= 90 -> BALANCED (accurate fast reader)
        StudentDiagnosticSummary s1FastAccurate = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 90.0, 100.0, 3, 7, 700), null, null, null), null, TODAY);
        assertThat(s1FastAccurate.paceDiagnosis()).isEqualTo(PaceDiagnosis.BALANCED);
        assertThat(s1FastAccurate.paceDiagnosis().label()).isEqualTo("答题节奏稳健");

        // 10-question 150s short drill => 15s/题 -> MUST be BALANCED, NOT TOO_FAST_CARELESS
        StudentDiagnosticSummary shortDrill = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 1, 70.0, 0.0, 0, 15, null), null, null, null), null, TODAY);
        assertThat(shortDrill.paceDiagnosis()).isEqualTo(PaceDiagnosis.BALANCED);
        assertThat(shortDrill.averageSecondsPerQuestion()).isEqualTo(15);

        // Subject 1 boundary: 8s and 30s -> BALANCED; 31s -> SLOW_HESITANT
        assertThat(diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 2, 75.0, 0.0, 0, 8, 800), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.BALANCED);
        assertThat(diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 2, 92.0, 100.0, 2, 30, 3000), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.BALANCED);
        StudentDiagnosticSummary s1Slow = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 2, 92.0, 100.0, 2, 31, 3100), null, null, null), null, TODAY);
        assertThat(s1Slow.paceDiagnosis()).isEqualTo(PaceDiagnosis.SLOW_HESITANT);
        assertThat(s1Slow.paceDiagnosis().label()).isEqualTo("单题用时偏长");

        // Subject 4: < 12s && avg < 90 -> TOO_FAST_CARELESS; < 12s && avg >= 90 -> BALANCED
        assertThat(diagnosticEngine.diagnose(
                4, snapshot(examStats(4, 2, 89.9, 50.0, 0, 11, 550), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.TOO_FAST_CARELESS);
        assertThat(diagnosticEngine.diagnose(
                4, snapshot(examStats(4, 2, 90.0, 100.0, 2, 11, 550), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.BALANCED);

        // Subject 4 boundary: 12s and 50s -> BALANCED; 51s -> SLOW_HESITANT
        assertThat(diagnosticEngine.diagnose(
                4, snapshot(examStats(4, 2, 75.0, 0.0, 0, 12, 600), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.BALANCED);
        assertThat(diagnosticEngine.diagnose(
                4, snapshot(examStats(4, 2, 88.0, 50.0, 0, 50, 2500), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.BALANCED);
        assertThat(diagnosticEngine.diagnose(
                4, snapshot(examStats(4, 2, 88.0, 50.0, 0, 51, 2550), null, null, null), null, TODAY).paceDiagnosis())
                .isEqualTo(PaceDiagnosis.SLOW_HESITANT);
    }

    // ------------------------------------------------------------------
    // 3. Countdown precedence, TimePressure, timing numbers & duration min
    // ------------------------------------------------------------------

    @Test
    void examDatePrecedenceTimePressureAndTimingNumbers() {
        StudentProgressContextTool.Result progressWithDate = new StudentProgressContextTool.Result(
                TODAY.plusDays(14), "APPROVED", "城南考场", 0, List.of(), 0, null, 0, BigDecimal.ZERO);
        StudentPreferences prefsWithDate = new StudentPreferences(
                TODAY.plusDays(7), 30, null, List.of(), null);

        // prefs.targetExamDate beats progressContext.upcomingExamDate
        StudentDiagnosticSummary fromPrefs = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 86.0, 66.7, 1, 18, 1530), wrongBook(1, 10, 2, Map.of()),
                        null, progressWithDate), prefsWithDate, TODAY);
        assertThat(fromPrefs.effectiveExamDate()).isEqualTo(TODAY.plusDays(7));
        assertThat(fromPrefs.examDateSource()).isEqualTo("用户设定");
        assertThat(fromPrefs.daysToExam()).isEqualTo(7);
        assertThat(fromPrefs.timePressure()).isEqualTo(TimePressure.SPRINT);
        assertThat(fromPrefs.timePressure().label()).isEqualTo("考前冲刺");
        assertThat(fromPrefs.fullExamAverageDurationMinutes()).isEqualTo(26);
        assertThat(fromPrefs.stubbornWrongCount()).isEqualTo(2);
        assertThat(fromPrefs.diagnosticTimingNumbers()).containsExactlyInAnyOrder("7", "18", "26");
        assertThatThrownBy(() -> fromPrefs.diagnosticTimingNumbers().add("999"))
                .isInstanceOf(UnsupportedOperationException.class);

        // Fallback to progressContext.upcomingExamDate
        StudentDiagnosticSummary fromProgress = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 86.0, 66.7, 1, 18, 15), null, null, progressWithDate), null, TODAY);
        assertThat(fromProgress.effectiveExamDate()).isEqualTo(TODAY.plusDays(14));
        assertThat(fromProgress.examDateSource()).isEqualTo("报考记录");
        assertThat(fromProgress.daysToExam()).isEqualTo(14);
        assertThat(fromProgress.timePressure()).isEqualTo(TimePressure.STANDARD);
        assertThat(fromProgress.timePressure().label()).isEqualTo("稳步提分");
        // > 0 sec rounds up to min 1 minute
        assertThat(fromProgress.fullExamAverageDurationMinutes()).isEqualTo(1);

        // Boundary 21 -> STANDARD, 22 -> LONG_TERM
        assertThat(diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null),
                new StudentPreferences(TODAY.plusDays(21), null, null, List.of(), null), TODAY).timePressure())
                .isEqualTo(TimePressure.STANDARD);
        StudentDiagnosticSummary longTerm = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null),
                new StudentPreferences(TODAY.plusDays(22), null, null, List.of(), null), TODAY);
        assertThat(longTerm.timePressure()).isEqualTo(TimePressure.LONG_TERM);
        assertThat(longTerm.timePressure().label()).isEqualTo("长期备考");

        // No date at all -> null, "", LONG_TERM, empty timing numbers when no exam timings
        StudentDiagnosticSummary noDate = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null), null, TODAY);
        assertThat(noDate.effectiveExamDate()).isNull();
        assertThat(noDate.examDateSource()).isEmpty();
        assertThat(noDate.daysToExam()).isNull();
        assertThat(noDate.fullExamAverageDurationMinutes()).isNull();
        assertThat(noDate.timePressure()).isEqualTo(TimePressure.LONG_TERM);
        assertThat(noDate.diagnosticTimingNumbers()).isEmpty();

        // Past exam date clamps daysToExam to 0 (SPRINT)
        StudentDiagnosticSummary pastDate = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null),
                new StudentPreferences(TODAY.minusDays(3), null, null, List.of(), null), TODAY);
        assertThat(pastDate.daysToExam()).isEqualTo(0);
        assertThat(pastDate.timePressure()).isEqualTo(TimePressure.SPRINT);

        // 3-arg overload executes without error
        StudentDiagnosticSummary overload = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), null, null, null), null);
        assertThat(overload.readinessLevel()).isEqualTo(ReadinessLevel.NOT_STARTED);
    }

    // ------------------------------------------------------------------
    // 4. highRiskOverlapChapters
    // ------------------------------------------------------------------

    @Test
    void highRiskOverlapChaptersComputesSortedTop5Intersection() {
        Map<String, Integer> wrongChapters = new LinkedHashMap<>();
        wrongChapters.put("交通标志", 8);
        wrongChapters.put("罚款与记分", 12);
        wrongChapters.put("高速行车", 5);
        wrongChapters.put("信号灯规则", 5);
        wrongChapters.put("灯光使用", 3);
        wrongChapters.put("让行规则", 9);
        wrongChapters.put("未标记章节", 99);

        StudentQuestionActionTool.Result actions = new StudentQuestionActionTool.Result(
                1, 4, 4,
                Map.of("交通标志", 2, "高速行车", 1, "信号灯规则", 1, "仅标记无错题", 5),
                Map.of("罚款与记分", 1, "灯光使用", 1, "让行规则", 1, "交通标志", 1));

        StudentDiagnosticSummary summary = diagnosticEngine.diagnose(
                1, snapshot(examStats(1, 3, 80.0, 66.7, 1, 20, 1800),
                        wrongBook(1, 42, 6, wrongChapters), actions, null), null, TODAY);

        // Ties (高速行车=5 vs 信号灯规则=5) broken by chapter name ascending, capped at 5
        assertThat(summary.highRiskOverlapChapters()).containsExactly(
                "罚款与记分",
                "让行规则",
                "交通标志",
                "信号灯规则",
                "高速行车"
        );
        assertThatThrownBy(() -> summary.highRiskOverlapChapters().add("其他"))
                .isInstanceOf(UnsupportedOperationException.class);

        // Null questionActions -> empty list
        StudentDiagnosticSummary noActions = diagnosticEngine.diagnose(
                1, snapshot(noExam(1), wrongBook(1, 10, 1, wrongChapters), null, null), null, TODAY);
        assertThat(noActions.highRiskOverlapChapters()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 5. StudentPlanBudgetCalculator formulas & invariants
    // ------------------------------------------------------------------

    @Test
    void budgetCalculatorSubject1ThirtyMinutesSevenDaysTwentyThreeWrongs() {
        DeterministicFactSnapshot.StudentFactsSnapshot facts = snapshot(
                examStats(1, 4, 83.0, 50.0, 0, 16, 1600),
                wrongBook(1, 23, 3, Map.of("交通标志", 10, "让行规则", 13)),
                null, null);
        StudentPreferences prefs = new StudentPreferences(TODAY.plusDays(7), 30, null, List.of(), null);
        StudentDiagnosticSummary diagnostic = diagnosticEngine.diagnose(1, facts, prefs, TODAY);
        StudentPlanBudget budget = budgetCalculator.calculate(1, facts, diagnostic, prefs);

        // Auto-escalates to SPRINT because timePressure == SPRINT and studyPace is blank
        assertThat(budget.dailyMinutes()).isEqualTo(30);
        assertThat(budget.effectivePace()).isEqualTo("SPRINT");
        assertThat(budget.paceChineseLabel()).isEqualTo("冲刺");
        assertThat(budget.daysToExam()).isEqualTo(7);
        // 30 * 1.8 = 54 -> nearest 5 = 55
        assertThat(budget.dailyTotalQuestions()).isEqualTo(55);
        // wrongBookCount = 23 >= 20 -> ratio 0.45; roundTo5(55 * 0.45 = 24.75) = 25; capped by wrongBookCount 23
        assertThat(budget.dailyWrongReviewQuota()).isEqualTo(23);
        assertThat(budget.dailyTargetedPracticeQuota()).isEqualTo(32);
        assertThat(budget.dailyWrongReviewQuota() + budget.dailyTargetedPracticeQuota())
                .isEqualTo(budget.dailyTotalQuestions());
        assertThat(budget.mockExamsPerWeek()).isEqualTo(5);
        assertThat(budget.targetPassScore()).isEqualTo(90);
        assertThat(budget.targetSafeScore()).isEqualTo(95);

        assertThat(budget.stages()).hasSize(3);
        assertThat(budget.stages().get(0).startDay()).isEqualTo(1);
        assertThat(budget.stages().get(0).endDay()).isEqualTo(2);
        assertThat(budget.stages().get(0).phaseLabel()).isEqualTo("第1-2天");
        assertThat(budget.stages().get(1).startDay()).isEqualTo(3);
        assertThat(budget.stages().get(1).endDay()).isEqualTo(5);
        assertThat(budget.stages().get(1).phaseLabel()).isEqualTo("第3-5天");
        assertThat(budget.stages().get(2).startDay()).isEqualTo(6);
        assertThat(budget.stages().get(2).endDay()).isEqualTo(7);
        assertThat(budget.stages().get(2).phaseLabel()).isEqualTo("第6-7天");
        assertNoDigitsInStageDescriptions(budget.stages());

        Set<String> allowed = budget.allowedBudgetNumbers();
        assertThat(allowed).containsExactlyInAnyOrder(
                "30", "55", "23", "32", "5", "90", "95", "7", "1", "2", "3", "6");
        assertThatThrownBy(() -> allowed.add("100"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> budget.stages().add(new PlanStage("extra", null, null, "", "")))
                .isInstanceOf(UnsupportedOperationException.class);

        // Determinism
        assertThat(budgetCalculator.calculate(1, facts, diagnostic, prefs)).isEqualTo(budget);
    }

    @Test
    void budgetCalculatorSubject4UsesSlowerQpmAndRespectsPaceOverrides() {
        DeterministicFactSnapshot.StudentFactsSnapshot facts = snapshot(
                examStats(4, 3, 84.0, 66.7, 1, 25, 1300),
                wrongBook(4, 15, 1, Map.of("安全文明", 15)),
                null, null);

        StudentDiagnosticSummary noDateDiag = diagnosticEngine.diagnose(4, facts, null, TODAY);
        // Subject 4 BALANCED: 30 * 1.3 = 39 -> 40
        StudentPlanBudget balanced = budgetCalculator.calculate(4, facts, noDateDiag, null);
        assertThat(balanced.effectivePace()).isEqualTo("BALANCED");
        assertThat(balanced.paceChineseLabel()).isEqualTo("常规");
        assertThat(balanced.dailyTotalQuestions()).isEqualTo(40);
        // wrongBookCount 15 (<20), stubborn 1 (<5), no WRONG_BOOK focus -> 0.30; roundTo5(12)=10
        assertThat(balanced.dailyWrongReviewQuota()).isEqualTo(10);
        assertThat(balanced.dailyTargetedPracticeQuota()).isEqualTo(30);
        assertThat(balanced.mockExamsPerWeek()).isEqualTo(3);

        // Subject 4 RELAXED: 30 * 1.0 = 30
        StudentPreferences relaxedPrefs = new StudentPreferences(null, 30, "RELAXED", List.of(), null);
        StudentPlanBudget relaxed = budgetCalculator.calculate(4, facts, noDateDiag, relaxedPrefs);
        assertThat(relaxed.effectivePace()).isEqualTo("RELAXED");
        assertThat(relaxed.paceChineseLabel()).isEqualTo("轻松");
        assertThat(relaxed.dailyTotalQuestions()).isEqualTo(30);
        assertThat(relaxed.mockExamsPerWeek()).isEqualTo(2);

        // Subject 4 SPRINT with 3 days left: 30 * 1.5 = 45, mockExamsPerWeek = min(3, 5) = 3
        StudentPreferences sprintPrefs = new StudentPreferences(TODAY.plusDays(3), 30, "SPRINT", List.of(), null);
        StudentDiagnosticSummary sprintDiag = diagnosticEngine.diagnose(4, facts, sprintPrefs, TODAY);
        StudentPlanBudget sprint = budgetCalculator.calculate(4, facts, sprintDiag, sprintPrefs);
        assertThat(sprint.effectivePace()).isEqualTo("SPRINT");
        assertThat(sprint.dailyTotalQuestions()).isEqualTo(45);
        assertThat(sprint.mockExamsPerWeek()).isEqualTo(3);

        // Explicit RELAXED overrides timePressure == SPRINT auto-escalation
        StudentPreferences forcedRelaxed = new StudentPreferences(TODAY.plusDays(5), 30, "RELAXED", List.of(), null);
        StudentDiagnosticSummary fiveDaysDiag = diagnosticEngine.diagnose(4, facts, forcedRelaxed, TODAY);
        StudentPlanBudget overridden = budgetCalculator.calculate(4, facts, fiveDaysDiag, forcedRelaxed);
        assertThat(overridden.effectivePace()).isEqualTo("RELAXED");
        assertThat(overridden.mockExamsPerWeek()).isEqualTo(2);
    }

    @Test
    void budgetCalculatorWrongRatioTriggersAndClamping() {
        // Trigger 0.45 via FOCUS_WRONG_BOOK
        DeterministicFactSnapshot.StudentFactsSnapshot factsSmall = snapshot(
                examStats(1, 2, 85.0, 50.0, 0, 15, 1500),
                wrongBook(1, 15, 1, Map.of("标志", 15)), null, null);
        StudentPreferences focusWrong = new StudentPreferences(null, 25, "BALANCED",
                List.of(StudentPreferences.FOCUS_WRONG_BOOK), null);
        StudentDiagnosticSummary diagSmall = diagnosticEngine.diagnose(1, factsSmall, focusWrong, TODAY);
        StudentPlanBudget focusBudget = budgetCalculator.calculate(1, factsSmall, diagSmall, focusWrong);
        // 25 * 1.5 = 37.5 -> 38 -> roundTo5 = 40; 40 * 0.45 = 18 -> 20 -> capped to 15
        assertThat(focusBudget.dailyTotalQuestions()).isEqualTo(40);
        assertThat(focusBudget.dailyWrongReviewQuota()).isEqualTo(15);
        assertThat(focusBudget.dailyTargetedPracticeQuota()).isEqualTo(25);

        // Trigger 0.45 via stubbornQuestionCount >= 5
        DeterministicFactSnapshot.StudentFactsSnapshot factsStubborn = snapshot(
                examStats(1, 2, 85.0, 50.0, 0, 15, 1500),
                wrongBook(1, 18, 5, Map.of("标志", 18)), null, null);
        StudentPlanBudget stubbornBudget = budgetCalculator.calculate(
                1, factsStubborn, diagnosticEngine.diagnose(1, factsStubborn, null, TODAY),
                new StudentPreferences(null, 25, "BALANCED", List.of(), null));
        assertThat(stubbornBudget.dailyTotalQuestions()).isEqualTo(40);
        assertThat(stubbornBudget.dailyWrongReviewQuota()).isEqualTo(18);
        assertThat(stubbornBudget.dailyTargetedPracticeQuota()).isEqualTo(22);

        // Clamping max dailyMinutes=180 & max dailyTotalQuestions=200
        StudentPreferences extreme = new StudentPreferences(null, 240, "SPRINT", List.of(), null);
        StudentPlanBudget maxBudget = budgetCalculator.calculate(
                1, factsSmall, diagnosticEngine.diagnose(1, factsSmall, extreme, TODAY), extreme);
        assertThat(maxBudget.dailyMinutes()).isEqualTo(180);
        assertThat(maxBudget.dailyTotalQuestions()).isEqualTo(200);
        assertThat(maxBudget.dailyWrongReviewQuota()).isEqualTo(15);
        assertThat(maxBudget.dailyTargetedPracticeQuota()).isEqualTo(185);
    }

    @Test
    void budgetCalculatorCoversStageLayoutsForZeroOneTwoThreeFourAndNullDays() {
        DeterministicFactSnapshot.StudentFactsSnapshot facts = snapshot(
                noExam(1), wrongBook(1, 0, 0, Map.of()), null, null);

        // daysToExam == null
        StudentPlanBudget nullDays = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, null, TODAY), null);
        assertThat(nullDays.stages()).extracting(PlanStage::phaseLabel).containsExactly(
                "第一阶段：基础查漏", "第二阶段：薄弱强化", "第三阶段：全真冲刺");
        assertThat(nullDays.stages()).allMatch(s -> s.startDay() == null && s.endDay() == null);
        assertThat(nullDays.allowedBudgetNumbers()).containsExactlyInAnyOrder("30", "45", "0", "3", "90", "95");
        assertNoDigitsInStageDescriptions(nullDays.stages());

        // daysToExam == 0
        StudentPreferences day0Prefs = new StudentPreferences(TODAY, 30, null, List.of(), null);
        StudentPlanBudget day0 = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, day0Prefs, TODAY), day0Prefs);
        assertThat(day0.stages()).hasSize(1);
        assertThat(day0.stages().get(0).phaseLabel()).isEqualTo("考前当天：快速过错题与稳态热身");
        assertThat(day0.stages().get(0).startDay()).isEqualTo(0);
        assertThat(day0.stages().get(0).endDay()).isEqualTo(0);
        // daysToExam == 0 -> mockExamsPerWeek in SPRINT is 5 (not clamped by 1..7)
        assertThat(day0.mockExamsPerWeek()).isEqualTo(5);
        assertNoDigitsInStageDescriptions(day0.stages());

        // daysToExam == 1
        StudentPreferences day1Prefs = new StudentPreferences(TODAY.plusDays(1), 30, null, List.of(), null);
        StudentPlanBudget day1 = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, day1Prefs, TODAY), day1Prefs);
        assertThat(day1.stages()).extracting(PlanStage::phaseLabel).containsExactly(
                "第1天：高频错题清零与易混复盘", "考前最后冲刺：全真模拟与错题回看");
        assertThat(day1.stages()).extracting(PlanStage::startDay).containsExactly(1, 1);
        assertThat(day1.stages()).extracting(PlanStage::endDay).containsExactly(1, 1);
        assertThat(day1.mockExamsPerWeek()).isEqualTo(1);
        assertNoDigitsInStageDescriptions(day1.stages());

        // daysToExam == 2
        StudentPreferences day2Prefs = new StudentPreferences(TODAY.plusDays(2), 30, null, List.of(), null);
        StudentPlanBudget day2 = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, day2Prefs, TODAY), day2Prefs);
        assertThat(day2.stages()).extracting(PlanStage::phaseLabel).containsExactly(
                "第1天：高频错题清零与易混复盘", "考前最后冲刺：全真模拟与错题回看");
        assertThat(day2.stages()).extracting(PlanStage::startDay).containsExactly(1, 2);
        assertThat(day2.stages()).extracting(PlanStage::endDay).containsExactly(1, 2);
        assertThat(day2.mockExamsPerWeek()).isEqualTo(2);
        assertNoDigitsInStageDescriptions(day2.stages());

        // daysToExam == 3 (single-day labels)
        StudentPreferences day3Prefs = new StudentPreferences(TODAY.plusDays(3), 30, null, List.of(), null);
        StudentPlanBudget day3 = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, day3Prefs, TODAY), day3Prefs);
        assertThat(day3.stages()).extracting(PlanStage::phaseLabel).containsExactly("第1天", "第2天", "第3天");
        assertThat(day3.stages()).extracting(PlanStage::startDay).containsExactly(1, 2, 3);
        assertThat(day3.stages()).extracting(PlanStage::endDay).containsExactly(1, 2, 3);
        assertNoDigitsInStageDescriptions(day3.stages());

        // daysToExam == 4 (mixed single/range labels)
        StudentPreferences day4Prefs = new StudentPreferences(TODAY.plusDays(4), 30, null, List.of(), null);
        StudentPlanBudget day4 = budgetCalculator.calculate(
                1, facts, diagnosticEngine.diagnose(1, facts, day4Prefs, TODAY), day4Prefs);
        assertThat(day4.stages()).extracting(PlanStage::phaseLabel).containsExactly("第1天", "第2-3天", "第4天");
        assertThat(day4.stages()).extracting(PlanStage::startDay).containsExactly(1, 2, 4);
        assertThat(day4.stages()).extracting(PlanStage::endDay).containsExactly(1, 3, 4);
        assertNoDigitsInStageDescriptions(day4.stages());
    }

    @Test
    void budgetCalculatorHandlesNoDataAndSingleWrongEdgeCases() {
        // NO_DATA: wrongBook == null
        DeterministicFactSnapshot.StudentFactsSnapshot noData = snapshot(noExam(1), null, null, null);
        StudentPlanBudget noDataBudget = budgetCalculator.calculate(
                1, noData, diagnosticEngine.diagnose(1, noData, null, TODAY), null);
        assertThat(noDataBudget.dailyTotalQuestions()).isEqualTo(45);
        assertThat(noDataBudget.dailyWrongReviewQuota()).isZero();
        assertThat(noDataBudget.dailyTargetedPracticeQuota()).isEqualTo(45);

        // Edge case: wrongBookCount == 1, dailyMinutes == 10
        DeterministicFactSnapshot.StudentFactsSnapshot oneWrong = snapshot(
                noExam(1), wrongBook(1, 1, 0, Map.of("交通标志", 1)), null, null);
        StudentPreferences minPrefs = new StudentPreferences(null, 10, "BALANCED", List.of(), null);
        StudentPlanBudget edgeBudget = budgetCalculator.calculate(
                1, oneWrong, diagnosticEngine.diagnose(1, oneWrong, minPrefs, TODAY), minPrefs);
        assertThat(edgeBudget.dailyMinutes()).isEqualTo(10);
        assertThat(edgeBudget.dailyTotalQuestions()).isEqualTo(15);
        assertThat(edgeBudget.dailyWrongReviewQuota()).isEqualTo(1);
        assertThat(edgeBudget.dailyTargetedPracticeQuota()).isEqualTo(14);
        assertThat(edgeBudget.dailyWrongReviewQuota() + edgeBudget.dailyTargetedPracticeQuota()).isEqualTo(15);

        // Subject 4 RELAXED 10 min clamps raw 10 up to min 15
        StudentPreferences s4Min = new StudentPreferences(null, 10, "RELAXED", List.of(), null);
        StudentPlanBudget s4Edge = budgetCalculator.calculate(
                4, oneWrong, diagnosticEngine.diagnose(4, oneWrong, s4Min, TODAY), s4Min);
        assertThat(s4Edge.dailyTotalQuestions()).isEqualTo(15);
        assertThat(s4Edge.dailyWrongReviewQuota()).isEqualTo(1);
        assertThat(s4Edge.dailyTargetedPracticeQuota()).isEqualTo(14);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private void assertNoDigitsInStageDescriptions(List<PlanStage> stages) {
        for (PlanStage stage : stages) {
            assertThat(stage.focus()).doesNotMatch(".*\\d.*");
            assertThat(stage.milestone()).doesNotMatch(".*\\d.*");
        }
    }

    private static MockExamStatsTool.Stats noExam(int subject) {
        return new MockExamStatsTool.Stats(subject, 0, 0.0, null, 0.0, List.of(), "数据不足",
                List.of(), List.of(), List.of());
    }

    private static MockExamStatsTool.Stats examStats(
            int subject,
            int examCount,
            double avgScore,
            double passRate,
            int streak,
            Integer avgSecondsPerQuestion,
            Integer fullExamAvgDurationSec) {
        int latest = (int) Math.round(avgScore);
        return new MockExamStatsTool.Stats(
                subject, examCount, avgScore, examCount > 0 ? latest : null, passRate,
                examCount > 0 ? List.of(latest) : List.of(), "稳定",
                List.of(), List.of(), List.of(),
                avgSecondsPerQuestion, fullExamAvgDurationSec,
                examCount > 0 ? latest : null, examCount > 0 ? latest : null,
                streak, List.of());
    }

    private static WrongBookTool.Result wrongBook(
            int subject, int questionCount, int stubbornCount, Map<String, Integer> chapterCounts) {
        return new WrongBookTool.Result(
                subject, questionCount, questionCount, List.of(),
                chapterCounts, Map.of(), stubbornCount, Map.of(), null);
    }

    private static DeterministicFactSnapshot.StudentFactsSnapshot snapshot(
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            StudentQuestionActionTool.Result actions,
            StudentProgressContextTool.Result progress) {
        boolean empty = !examStats.hasHistory() && (wrongBook == null || wrongBook.questionCount() == 0);
        return new DeterministicFactSnapshot.StudentFactsSnapshot(
                null, examStats, wrongBook, List.of(), List.of(), false, empty, CUTOFF, 2, actions, progress);
    }
}
