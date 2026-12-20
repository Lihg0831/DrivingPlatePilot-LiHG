package com.jiakao.ydt.agent.student;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.PaceDiagnosis;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.ReadinessLevel;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary.TimePressure;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 服务端确定性学情诊断引擎（无状态、0 LLM、无随机数、无 DB 写入）。
 */
@Component
public class StudentDiagnosticEngine {

    private static final String SOURCE_USER_PREF = "用户设定";
    private static final String SOURCE_REGISTRATION = "报考记录";
    private static final int MAX_HIGH_RISK_CHAPTERS = 5;

    public StudentDiagnosticSummary diagnose(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentPreferences prefs) {
        return diagnose(subject, snapshot, prefs, LocalDate.now());
    }

    public StudentDiagnosticSummary diagnose(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentPreferences prefs,
            LocalDate today) {
        Objects.requireNonNull(snapshot, "snapshot");
        LocalDate effectiveToday = today == null ? LocalDate.now() : today;
        MockExamStatsTool.Stats examStats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        int wrongBookCount = wrongBook == null ? 0 : Math.max(0, wrongBook.questionCount());
        int stubbornWrongCount = wrongBook == null ? 0 : Math.max(0, wrongBook.stubbornQuestionCount());

        ReadinessLevel readiness = resolveReadiness(examStats, wrongBookCount, stubbornWrongCount);
        PaceDiagnosis pace = resolvePace(subject, examStats);
        EffectiveExamDate examDate = resolveEffectiveExamDate(prefs, snapshot.progressContext());
        Integer daysToExam = examDate.date() == null
                ? null
                : Math.max(0, (int) ChronoUnit.DAYS.between(effectiveToday, examDate.date()));
        TimePressure pressure = resolveTimePressure(daysToExam);
        List<String> highRiskOverlap = resolveHighRiskOverlapChapters(wrongBook, snapshot.questionActions());
        Integer fullExamAvgMinutes = toRoundedMinutes(examStats.fullExamAverageDurationSec());

        return new StudentDiagnosticSummary(
                readiness,
                pace,
                pressure,
                examDate.date(),
                examDate.source(),
                daysToExam,
                highRiskOverlap,
                stubbornWrongCount,
                examStats.averageSecondsPerQuestion(),
                fullExamAvgMinutes
        );
    }

    private ReadinessLevel resolveReadiness(
            MockExamStatsTool.Stats examStats,
            int wrongBookCount,
            int stubbornWrongCount) {
        if (!examStats.hasHistory() && wrongBookCount == 0) {
            return ReadinessLevel.NOT_STARTED;
        }
        if (examStats.examCount() >= 3 && examStats.recentPassStreak() >= 3 && stubbornWrongCount <= 3) {
            return ReadinessLevel.EXAM_READY;
        }
        boolean weakHistory = examStats.hasHistory()
                && (examStats.averageScore() < 80.0 || examStats.passRate() < 60.0);
        boolean heavyUnstartedWrongBook = !examStats.hasHistory() && wrongBookCount >= 20;
        if (weakHistory || heavyUnstartedWrongBook) {
            return ReadinessLevel.NEEDS_FOUNDATION;
        }
        return ReadinessLevel.CONSOLIDATING;
    }

    private PaceDiagnosis resolvePace(int subject, MockExamStatsTool.Stats examStats) {
        Integer avgSecPerQuestion = examStats.averageSecondsPerQuestion();
        if (avgSecPerQuestion == null || examStats.examCount() == 0) {
            return PaceDiagnosis.INSUFFICIENT_DATA;
        }
        int fastThreshold = subject == 4 ? 12 : 8;
        int slowThreshold = subject == 4 ? 50 : 30;
        if (avgSecPerQuestion < fastThreshold && examStats.averageScore() < 90.0) {
            return PaceDiagnosis.TOO_FAST_CARELESS;
        }
        if (avgSecPerQuestion > slowThreshold) {
            return PaceDiagnosis.SLOW_HESITANT;
        }
        return PaceDiagnosis.BALANCED;
    }

    private EffectiveExamDate resolveEffectiveExamDate(
            StudentPreferences prefs,
            StudentProgressContextTool.Result progressContext) {
        if (prefs != null && prefs.targetExamDate() != null) {
            return new EffectiveExamDate(prefs.targetExamDate(), SOURCE_USER_PREF);
        }
        if (progressContext != null && progressContext.upcomingExamDate() != null) {
            return new EffectiveExamDate(progressContext.upcomingExamDate(), SOURCE_REGISTRATION);
        }
        return new EffectiveExamDate(null, "");
    }

    private TimePressure resolveTimePressure(Integer daysToExam) {
        if (daysToExam != null && daysToExam <= 7) {
            return TimePressure.SPRINT;
        }
        if (daysToExam != null && daysToExam <= 21) {
            return TimePressure.STANDARD;
        }
        return TimePressure.LONG_TERM;
    }

    private List<String> resolveHighRiskOverlapChapters(
            WrongBookTool.Result wrongBook,
            StudentQuestionActionTool.Result questionActions) {
        if (wrongBook == null || wrongBook.chapterCounts().isEmpty() || questionActions == null) {
            return List.of();
        }
        Set<String> subjectiveChapters = new HashSet<>();
        subjectiveChapters.addAll(questionActions.markedChapterCounts().keySet());
        subjectiveChapters.addAll(questionActions.favoriteChapterCounts().keySet());
        if (subjectiveChapters.isEmpty()) {
            return List.of();
        }
        return wrongBook.chapterCounts().entrySet().stream()
                .filter(entry -> entry.getKey() != null && !entry.getKey().isBlank())
                .filter(entry -> subjectiveChapters.contains(entry.getKey()))
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(
                                entry -> entry.getValue() == null ? 0 : entry.getValue())
                        .reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(MAX_HIGH_RISK_CHAPTERS)
                .map(Map.Entry::getKey)
                .toList();
    }

    private Integer toRoundedMinutes(Integer seconds) {
        if (seconds == null || seconds <= 0) {
            return null;
        }
        return Math.max(1, (int) Math.round(seconds / 60.0));
    }

    private record EffectiveExamDate(LocalDate date, String source) {
    }
}
