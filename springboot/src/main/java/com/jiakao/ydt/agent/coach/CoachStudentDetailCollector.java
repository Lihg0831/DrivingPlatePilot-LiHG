package com.jiakao.ydt.agent.coach;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.Snapshot;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.StudentPortrait;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectMockStats;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectRealExamStats;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.ActivityRow;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.MockSubjectRow;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.RealExamRow;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.StudentBaseRow;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.TrainingRow;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper.WrongSubjectRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 教练名下学员全景事实聚合器（纯只读 SQL 组装，按科目独立聚合模拟考与真实考试）。
 */
@Component
@RequiredArgsConstructor
public class CoachStudentDetailCollector {

    private static final Set<String> REAL_EXAM_COUNTABLE_STATUSES = Set.of("APPROVED", "PASSED", "FAILED");
    private static final List<String> SUBJECT_ORDER = List.of("SUBJECT1", "SUBJECT2", "SUBJECT3", "SUBJECT4");

    private final CoachStudentDetailMapper detailMapper;

    public Snapshot collectForCoach(
            Long schoolId,
            Long coachId,
            Long coachUserId,
            int periodDays,
            LocalDateTime cutoff) {
        return collectInternal(schoolId, coachId, coachUserId, null, periodDays, cutoff);
    }

    public Snapshot collectSingleStudent(
            Long schoolId,
            Long coachId,
            Long coachUserId,
            Long studentId,
            int mockWindowDays,
            LocalDateTime cutoff) {
        return collectInternal(schoolId, coachId, coachUserId, studentId, mockWindowDays, cutoff);
    }

    private Snapshot collectInternal(
            Long schoolId,
            Long coachId,
            Long coachUserId,
            Long studentId,
            int periodDays,
            LocalDateTime cutoff) {
        LocalDateTime effectiveCutoff = cutoff == null ? LocalDateTime.now() : cutoff;
        int safeDays = Math.max(1, Math.min(365, periodDays));
        LocalDateTime from = effectiveCutoff.minusDays(safeDays);
        LocalDate cutoffDate = effectiveCutoff.toLocalDate();
        LocalDate fromDate = from.toLocalDate();
        LocalDate recent14dFrom = cutoffDate.minusDays(14);

        List<StudentBaseRow> bases = safeList(detailMapper.selectStudents(schoolId, coachId, studentId));
        if (bases.isEmpty()) {
            return new Snapshot(schoolId, coachId, coachUserId, safeDays, effectiveCutoff, List.of());
        }

        List<MockSubjectRow> mockRows = safeList(
                detailMapper.selectMockStatsBySubject(schoolId, coachId, studentId, from, effectiveCutoff));
        List<WrongSubjectRow> wrongRows = safeList(
                detailMapper.selectWrongCountsBySubject(schoolId, coachId, studentId));
        List<RealExamRow> realExamRows = safeList(
                detailMapper.selectRealExams(schoolId, coachId, studentId));
        List<TrainingRow> trainingRows = safeList(
                detailMapper.selectTrainings(schoolId, coachId, studentId, fromDate, cutoffDate));
        List<ActivityRow> activityRows = safeList(
                detailMapper.selectActivities(schoolId, coachId, studentId, effectiveCutoff, cutoffDate));

        Map<Long, Map<Integer, MockSubjectRow>> mockByStudent = new LinkedHashMap<>();
        for (MockSubjectRow row : mockRows) {
            if (row != null && row.studentId() != null && row.subject() != null) {
                mockByStudent.computeIfAbsent(row.studentId(), k -> new LinkedHashMap<>()).put(row.subject(), row);
            }
        }
        Map<Long, Map<Integer, WrongSubjectRow>> wrongByStudent = new LinkedHashMap<>();
        for (WrongSubjectRow row : wrongRows) {
            if (row != null && row.studentId() != null && row.subject() != null) {
                wrongByStudent.computeIfAbsent(row.studentId(), k -> new LinkedHashMap<>()).put(row.subject(), row);
            }
        }
        Map<Long, List<RealExamRow>> examsByStudent = new LinkedHashMap<>();
        for (RealExamRow row : realExamRows) {
            if (row != null && row.studentId() != null) {
                examsByStudent.computeIfAbsent(row.studentId(), k -> new ArrayList<>()).add(row);
            }
        }
        Map<Long, List<TrainingRow>> trainingsByStudent = new LinkedHashMap<>();
        for (TrainingRow row : trainingRows) {
            if (row != null && row.studentId() != null) {
                trainingsByStudent.computeIfAbsent(row.studentId(), k -> new ArrayList<>()).add(row);
            }
        }
        Map<Long, ActivityRow> activityByStudent = new LinkedHashMap<>();
        for (ActivityRow row : activityRows) {
            if (row != null && row.studentId() != null) {
                activityByStudent.put(row.studentId(), row);
            }
        }

        List<StudentPortrait> portraits = new ArrayList<>(bases.size());
        for (StudentBaseRow base : bases) {
            Long sid = base.studentId();
            SubjectMockStats s1 = buildMockStats(1,
                    mockByStudent.getOrDefault(sid, Map.of()).get(1),
                    wrongByStudent.getOrDefault(sid, Map.of()).get(1));
            SubjectMockStats s4 = buildMockStats(4,
                    mockByStudent.getOrDefault(sid, Map.of()).get(4),
                    wrongByStudent.getOrDefault(sid, Map.of()).get(4));

            List<RealExamRow> studentExams = examsByStudent.getOrDefault(sid, List.of());
            ExamAggregation examAgg = aggregateRealExams(studentExams, cutoffDate);

            List<TrainingRow> studentTrainings = trainingsByStudent.getOrDefault(sid, List.of());
            TrainingAggregation trainAgg = aggregateTrainings(studentTrainings, recent14dFrom);

            ActivityRow act = activityByStudent.get(sid);
            LocalDate lastTrainingDate = act != null ? act.lastTrainingDate() : null;
            LocalDateTime lastAppointmentAt = act != null ? act.lastAppointmentAt() : null;
            LocalDateTime lastMockAt = act != null ? act.lastMockAt() : null;
            int upcomingAppointments = act != null && act.upcomingAppointmentCount() != null
                    ? act.upcomingAppointmentCount() : 0;

            Integer daysSinceLastActivity = computeDaysSinceLastActivity(
                    cutoffDate, lastTrainingDate, lastAppointmentAt, lastMockAt,
                    base.enrollDate(), base.createTime());

            portraits.add(new StudentPortrait(
                    sid,
                    base.userId(),
                    base.displayName(),
                    base.learningStage() == null ? 1 : base.learningStage(),
                    base.enrollDate(),
                    s1,
                    s4,
                    examAgg.perSubject,
                    examAgg.worstRepeatSubject,
                    examAgg.worstRepeatAttempts,
                    examAgg.worstRepeatFails,
                    examAgg.latestSubject,
                    examAgg.latestStatus,
                    examAgg.latestScore,
                    examAgg.latestDate,
                    examAgg.upcomingSubject,
                    examAgg.upcomingDate,
                    trainAgg.recent14dCount,
                    trainAgg.recent14dHours,
                    trainAgg.recent14dSubject2Count,
                    trainAgg.recent14dSubject3Count,
                    trainAgg.windowCount,
                    trainAgg.windowHours,
                    trainAgg.averageScore,
                    lastTrainingDate,
                    upcomingAppointments,
                    lastAppointmentAt,
                    daysSinceLastActivity));
        }

        return new Snapshot(schoolId, coachId, coachUserId, safeDays, effectiveCutoff, portraits);
    }

    private static SubjectMockStats buildMockStats(int subject, MockSubjectRow mock, WrongSubjectRow wrong) {
        int attempts = mock == null || mock.attempts() == null ? 0 : mock.attempts();
        Double avg = mock == null || mock.averageScore() == null
                ? null : mock.averageScore().setScale(1, RoundingMode.HALF_UP).doubleValue();
        Integer latest = mock == null ? null : mock.latestScore();
        Double passRate = mock == null || mock.passRate() == null
                ? null : mock.passRate().setScale(1, RoundingMode.HALF_UP).doubleValue();
        int wrongCount = wrong == null || wrong.wrongCount() == null ? 0 : wrong.wrongCount();
        int stubbornCount = wrong == null || wrong.stubbornCount() == null ? 0 : wrong.stubbornCount();
        LocalDateTime lastMockAt = mock == null ? null : mock.lastMockAt();
        return new SubjectMockStats(subject, attempts, avg, latest, passRate, wrongCount, stubbornCount, lastMockAt);
    }

    private static ExamAggregation aggregateRealExams(List<RealExamRow> rows, LocalDate today) {
        if (rows.isEmpty()) {
            return ExamAggregation.EMPTY;
        }
        Map<String, List<RealExamRow>> bySubject = new LinkedHashMap<>();
        RealExamRow latestCompleted = null;
        RealExamRow earliestUpcoming = null;

        for (RealExamRow row : rows) {
            if (row.examSubject() == null || row.status() == null) {
                continue;
            }
            String subj = row.examSubject().trim().toUpperCase(Locale.ROOT);
            String st = row.status().trim().toUpperCase(Locale.ROOT);
            // REJECTED = registration audit rejection, strictly excluded from real exam counts
            if ("REJECTED".equals(st)) {
                continue;
            }
            bySubject.computeIfAbsent(subj, k -> new ArrayList<>()).add(row);

            if (("PASSED".equals(st) || "FAILED".equals(st)) && latestCompleted == null) {
                latestCompleted = row;
            }
            if (("APPROVED".equals(st) || "SUBMITTED".equals(st))
                    && row.examDate() != null
                    && !row.examDate().isBefore(today)) {
                if (earliestUpcoming == null || row.examDate().isBefore(earliestUpcoming.examDate())) {
                    earliestUpcoming = row;
                }
            }
        }

        List<SubjectRealExamStats> statsList = new ArrayList<>();
        String worstSubject = null;
        int worstAttempts = 0;
        int worstFails = 0;

        List<String> orderedSubjects = new ArrayList<>(SUBJECT_ORDER);
        bySubject.keySet().stream().filter(s -> !orderedSubjects.contains(s)).forEach(orderedSubjects::add);

        for (String subj : orderedSubjects) {
            List<RealExamRow> list = bySubject.get(subj);
            if (list == null || list.isEmpty()) {
                continue;
            }
            int attempts = 0;
            int fails = 0;
            int passes = 0;
            String latestStatus = null;
            Integer latestScore = null;
            LocalDate latestDate = null;
            LocalDate upcomingDate = null;

            for (RealExamRow r : list) {
                String st = r.status().trim().toUpperCase(Locale.ROOT);
                if (REAL_EXAM_COUNTABLE_STATUSES.contains(st)) {
                    attempts++;
                }
                if ("FAILED".equals(st)) {
                    fails++;
                } else if ("PASSED".equals(st)) {
                    passes++;
                }
                if (latestStatus == null) {
                    latestStatus = st;
                    latestScore = r.examScore();
                    latestDate = r.examDate();
                }
                if (("APPROVED".equals(st) || "SUBMITTED".equals(st))
                        && r.examDate() != null
                        && !r.examDate().isBefore(today)) {
                    if (upcomingDate == null || r.examDate().isBefore(upcomingDate)) {
                        upcomingDate = r.examDate();
                    }
                }
            }

            statsList.add(new SubjectRealExamStats(
                    subj, attempts, fails, passes, latestStatus, latestScore, latestDate, upcomingDate));

            // Track worst unpassed subject for repeat-exam visibility
            if (passes == 0 && (attempts > worstAttempts || (attempts == worstAttempts && fails > worstFails))) {
                worstSubject = subj;
                worstAttempts = attempts;
                worstFails = fails;
            }
        }

        return new ExamAggregation(
                statsList,
                worstSubject,
                worstAttempts,
                worstFails,
                latestCompleted == null ? null : latestCompleted.examSubject(),
                latestCompleted == null ? null : latestCompleted.status(),
                latestCompleted == null ? null : latestCompleted.examScore(),
                latestCompleted == null ? null : latestCompleted.examDate(),
                earliestUpcoming == null ? null : earliestUpcoming.examSubject(),
                earliestUpcoming == null ? null : earliestUpcoming.examDate());
    }

    private static TrainingAggregation aggregateTrainings(List<TrainingRow> rows, LocalDate recent14dFrom) {
        if (rows.isEmpty()) {
            return TrainingAggregation.EMPTY;
        }
        int recentCount = 0;
        double recentHours = 0.0;
        int recentS2 = 0;
        int recentS3 = 0;
        int windowCount = 0;
        double windowHours = 0.0;
        int scoreSum = 0;
        int scoreCount = 0;

        for (TrainingRow r : rows) {
            windowCount++;
            double hours = r.durationHours() == null ? 0.0 : r.durationHours().doubleValue();
            windowHours += hours;
            if (r.score() != null) {
                scoreSum += r.score();
                scoreCount++;
            }
            if (r.trainingDate() != null && !r.trainingDate().isBefore(recent14dFrom)) {
                recentCount++;
                recentHours += hours;
                String subj = r.subjectType() == null ? "" : r.subjectType().trim().toUpperCase(Locale.ROOT);
                if ("SUBJECT2".equals(subj)) {
                    recentS2++;
                } else if ("SUBJECT3".equals(subj)) {
                    recentS3++;
                }
            }
        }
        Double avgScore = scoreCount == 0 ? null
                : BigDecimal.valueOf((double) scoreSum / scoreCount).setScale(1, RoundingMode.HALF_UP).doubleValue();
        return new TrainingAggregation(
                recentCount, round1(recentHours), recentS2, recentS3,
                windowCount, round1(windowHours), avgScore);
    }

    private static Integer computeDaysSinceLastActivity(
            LocalDate today,
            LocalDate lastTrainingDate,
            LocalDateTime lastAppointmentAt,
            LocalDateTime lastMockAt,
            LocalDate enrollDate,
            LocalDateTime createTime) {
        List<LocalDate> dates = new ArrayList<>(4);
        if (lastTrainingDate != null) {
            dates.add(lastTrainingDate);
        }
        if (lastAppointmentAt != null) {
            dates.add(lastAppointmentAt.toLocalDate());
        }
        if (lastMockAt != null) {
            dates.add(lastMockAt.toLocalDate());
        }
        LocalDate latest = dates.stream().max(Comparator.naturalOrder()).orElse(null);
        if (latest == null) {
            latest = enrollDate != null ? enrollDate : (createTime != null ? createTime.toLocalDate() : null);
        }
        if (latest == null) {
            return null;
        }
        long diff = ChronoUnit.DAYS.between(latest, today);
        return (int) Math.max(0L, diff);
    }

    private static double round1(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static <T> List<T> safeList(List<T> raw) {
        return raw == null ? List.of() : raw;
    }

    private record ExamAggregation(
            List<SubjectRealExamStats> perSubject,
            String worstRepeatSubject,
            int worstRepeatAttempts,
            int worstRepeatFails,
            String latestSubject,
            String latestStatus,
            Integer latestScore,
            LocalDate latestDate,
            String upcomingSubject,
            LocalDate upcomingDate) {
        static final ExamAggregation EMPTY = new ExamAggregation(
                List.of(), null, 0, 0, null, null, null, null, null, null);
    }

    private record TrainingAggregation(
            int recent14dCount,
            double recent14dHours,
            int recent14dSubject2Count,
            int recent14dSubject3Count,
            int windowCount,
            double windowHours,
            Double averageScore) {
        static final TrainingAggregation EMPTY = new TrainingAggregation(0, 0.0, 0, 0, 0, 0.0, null);
    }
}
