package com.jiakao.ydt.agent.school;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.CoachPortrait;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.Snapshot;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.SubjectRepeatSummary;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.CoachBaseRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.CoachReviewItemRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.CoachTheoryAggRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.CoachTrainingAggRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.SchoolRealExamRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.SchoolStudentActivityRow;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper.StatusCountRow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 驾校端教练质量与学员进度全景聚合器（纯只读 SQL 组装，严格按 schoolId 隔离）。
 */
@Component
public class SchoolCoachQualityCollector {

    private static final Set<String> REAL_EXAM_COUNTABLE_STATUSES = Set.of("APPROVED", "PASSED", "FAILED");
    private static final List<String> SUBJECT_ORDER = List.of("SUBJECT1", "SUBJECT2", "SUBJECT3", "SUBJECT4");
    private static final int MAX_LOW_STAR_SNIPPETS = 3;
    private static final int MAX_SNIPPET_CODE_POINTS = 60;

    private final SchoolCoachQualityMapper qualityMapper;
    private final AlertProperties alertProperties;

    @Autowired
    public SchoolCoachQualityCollector(
            SchoolCoachQualityMapper qualityMapper,
            AlertProperties alertProperties) {
        this.qualityMapper = qualityMapper;
        this.alertProperties = alertProperties == null ? new AlertProperties() : alertProperties;
    }

    public SchoolCoachQualityCollector(SchoolCoachQualityMapper qualityMapper) {
        this(qualityMapper, new AlertProperties());
    }

    public Snapshot collectForSchool(Long schoolId, int periodDays, LocalDateTime cutoff) {
        return collectInternal(schoolId, null, periodDays, cutoff);
    }

    public Snapshot collectSingleCoach(Long schoolId, Long coachId, int periodDays, LocalDateTime cutoff) {
        return collectInternal(schoolId, coachId, periodDays, cutoff);
    }

    private Snapshot collectInternal(Long schoolId, Long coachId, int periodDays, LocalDateTime cutoff) {
        LocalDateTime effectiveCutoff = cutoff == null ? LocalDateTime.now() : cutoff;
        int safeDays = Math.max(1, Math.min(365, periodDays));
        LocalDateTime from = effectiveCutoff.minusDays(safeDays);
        LocalDateTime recent90dFrom = effectiveCutoff.minusDays(90);
        LocalDate cutoffDate = effectiveCutoff.toLocalDate();
        LocalDate recent14dFrom = cutoffDate.minusDays(14);
        AlertProperties.Thresholds t = alertProperties.getThresholds();

        List<CoachBaseRow> coaches = safeList(qualityMapper.selectCoaches(schoolId, coachId));
        Integer unassignedCount = coachId == null ? qualityMapper.countUnassignedStudents(schoolId) : 0;
        Map<String, Integer> enrollmentCounts = new LinkedHashMap<>();
        if (coachId == null) {
            for (StatusCountRow row : safeList(qualityMapper.selectEnrollmentStatusCounts(schoolId))) {
                if (row != null && row.status() != null && row.count() != null) {
                    enrollmentCounts.put(row.status(), row.count());
                }
            }
        }
        if (coaches.isEmpty()) {
            return new Snapshot(schoolId, safeDays, effectiveCutoff, List.of(),
                    unassignedCount == null ? 0 : unassignedCount, enrollmentCounts);
        }

        List<CoachReviewItemRow> reviews = safeList(
                qualityMapper.selectCoachReviews(schoolId, coachId, from, effectiveCutoff));
        List<SchoolStudentActivityRow> students = safeList(
                qualityMapper.selectAssignedStudents(schoolId, coachId, effectiveCutoff, cutoffDate));
        List<SchoolRealExamRow> realExams = safeList(
                qualityMapper.selectRealExams(schoolId, coachId));
        List<CoachTrainingAggRow> trainings = safeList(
                qualityMapper.selectCoachTrainings(schoolId, coachId, recent14dFrom, cutoffDate, effectiveCutoff));
        List<CoachTheoryAggRow> theoryStats = safeList(
                qualityMapper.selectCoachTheoryStats(schoolId, coachId, from, effectiveCutoff));

        Map<Long, List<CoachReviewItemRow>> reviewsByCoach = new LinkedHashMap<>();
        for (CoachReviewItemRow r : reviews) {
            if (r != null && r.coachId() != null) {
                reviewsByCoach.computeIfAbsent(r.coachId(), k -> new ArrayList<>()).add(r);
            }
        }
        Map<Long, List<SchoolStudentActivityRow>> studentsByCoach = new LinkedHashMap<>();
        for (SchoolStudentActivityRow s : students) {
            if (s != null && s.coachId() != null) {
                studentsByCoach.computeIfAbsent(s.coachId(), k -> new ArrayList<>()).add(s);
            }
        }
        Map<Long, List<SchoolRealExamRow>> examsByCoach = new LinkedHashMap<>();
        for (SchoolRealExamRow e : realExams) {
            if (e != null && e.coachId() != null) {
                examsByCoach.computeIfAbsent(e.coachId(), k -> new ArrayList<>()).add(e);
            }
        }
        Map<Long, CoachTrainingAggRow> trainingByCoach = new LinkedHashMap<>();
        for (CoachTrainingAggRow tr : trainings) {
            if (tr != null && tr.coachId() != null) {
                trainingByCoach.put(tr.coachId(), tr);
            }
        }
        Map<Long, CoachTheoryAggRow> theoryByCoach = new LinkedHashMap<>();
        for (CoachTheoryAggRow th : theoryStats) {
            if (th != null && th.coachId() != null) {
                theoryByCoach.put(th.coachId(), th);
            }
        }

        List<CoachPortrait> portraits = new ArrayList<>(coaches.size());
        for (CoachBaseRow c : coaches) {
            Long cid = c.coachId();
            ReviewAgg revAgg = aggregateReviews(reviewsByCoach.getOrDefault(cid, List.of()), recent90dFrom);
            StudentAgg stuAgg = aggregateStudents(studentsByCoach.getOrDefault(cid, List.of()), cutoffDate, t.getStalledMediumDays());
            RealExamAgg examAgg = aggregateRealExams(examsByCoach.getOrDefault(cid, List.of()), t);
            CoachTrainingAggRow tr = trainingByCoach.get(cid);
            CoachTheoryAggRow th = theoryByCoach.get(cid);

            int recent14dTrainCount = tr == null || tr.recent14dCount() == null ? 0 : tr.recent14dCount();
            double recent14dTrainHours = tr == null || tr.recent14dHours() == null
                    ? 0.0 : tr.recent14dHours().setScale(1, RoundingMode.HALF_UP).doubleValue();
            int upcomingAppts = tr == null || tr.upcomingAppointmentCount() == null ? 0 : tr.upcomingAppointmentCount();

            int theoryAttempts = th == null || th.attempts() == null ? 0 : th.attempts();
            Double theoryAvg = th == null || th.averageScore() == null
                    ? null : th.averageScore().setScale(1, RoundingMode.HALF_UP).doubleValue();
            Double theoryPass = th == null || th.passRate() == null
                    ? null : th.passRate().setScale(1, RoundingMode.HALF_UP).doubleValue();

            portraits.add(new CoachPortrait(
                    cid,
                    c.userId(),
                    c.displayName(),
                    c.specialty(),
                    revAgg.count,
                    revAgg.avgStars,
                    revAgg.recentAvgStars,
                    revAgg.lowStarCount,
                    revAgg.lowStarSnippets,
                    stuAgg.total,
                    stuAgg.active,
                    stuAgg.graduated,
                    stuAgg.stalled,
                    recent14dTrainCount,
                    recent14dTrainHours,
                    upcomingAppts,
                    examAgg.repeatStudentCount,
                    examAgg.subjectBreakdown,
                    examAgg.totalCompleted,
                    examAgg.passCount,
                    examAgg.passRate,
                    theoryAttempts,
                    theoryAvg,
                    theoryPass));
        }

        return new Snapshot(
                schoolId, safeDays, effectiveCutoff, portraits,
                unassignedCount == null ? 0 : unassignedCount, enrollmentCounts);
    }

    private static ReviewAgg aggregateReviews(List<CoachReviewItemRow> rows, LocalDateTime recent90dFrom) {
        if (rows.isEmpty()) {
            return ReviewAgg.EMPTY;
        }
        int totalCount = 0;
        int starSum = 0;
        int recentCount = 0;
        int recentSum = 0;
        int lowStarCount = 0;
        List<String> snippets = new ArrayList<>();

        for (CoachReviewItemRow r : rows) {
            if (r.coachStars() == null) {
                continue;
            }
            int stars = Math.max(1, Math.min(5, r.coachStars()));
            totalCount++;
            starSum += stars;
            if (r.createTime() != null && !r.createTime().isBefore(recent90dFrom)) {
                recentCount++;
                recentSum += stars;
            }
            if (stars <= 3) {
                lowStarCount++;
                if (snippets.size() < MAX_LOW_STAR_SNIPPETS && r.content() != null && !r.content().isBlank()) {
                    String clean = sanitizeSnippet(r.content());
                    if (!clean.isEmpty()) {
                        snippets.add(clean);
                    }
                }
            }
        }
        Double avg = totalCount == 0 ? null : round1((double) starSum / totalCount);
        Double recentAvg = recentCount == 0 ? null : round1((double) recentSum / recentCount);
        return new ReviewAgg(totalCount, avg, recentAvg, lowStarCount, List.copyOf(snippets));
    }

    private static StudentAgg aggregateStudents(
            List<SchoolStudentActivityRow> rows, LocalDate today, int stalledThresholdDays) {
        int total = rows.size();
        int active = 0;
        int graduated = 0;
        int stalled = 0;
        for (SchoolStudentActivityRow s : rows) {
            int stage = s.learningStage() == null ? 1 : s.learningStage();
            if (stage >= 5) {
                graduated++;
            } else {
                active++;
                Integer idleDays = computeIdleDays(today, s.lastTrainingDate(), s.lastAppointmentAt(),
                        s.lastMockAt(), s.enrollDate(), s.createTime());
                if (idleDays != null && idleDays >= stalledThresholdDays) {
                    stalled++;
                }
            }
        }
        return new StudentAgg(total, active, graduated, stalled);
    }

    private static RealExamAgg aggregateRealExams(List<SchoolRealExamRow> rows, AlertProperties.Thresholds t) {
        if (rows.isEmpty()) {
            return RealExamAgg.EMPTY;
        }
        // Group by studentId -> subject -> counts
        Map<Long, Map<String, int[]>> studentSubjectCounts = new LinkedHashMap<>();
        int totalCompleted = 0;
        int totalPassed = 0;

        for (SchoolRealExamRow r : rows) {
            if (r.studentId() == null || r.examSubject() == null || r.status() == null) {
                continue;
            }
            String subj = r.examSubject().trim().toUpperCase(Locale.ROOT);
            String st = r.status().trim().toUpperCase(Locale.ROOT);
            if ("REJECTED".equals(st)) {
                continue;
            }
            // int[3]: [0]=attempts, [1]=fails, [2]=passes
            int[] arr = studentSubjectCounts
                    .computeIfAbsent(r.studentId(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(subj, k -> new int[3]);
            if (REAL_EXAM_COUNTABLE_STATUSES.contains(st)) {
                arr[0]++;
            }
            if ("FAILED".equals(st)) {
                arr[1]++;
                totalCompleted++;
            } else if ("PASSED".equals(st)) {
                arr[2]++;
                totalCompleted++;
                totalPassed++;
            }
        }

        Set<Long> repeatStudentIds = new LinkedHashSet<>();
        Map<String, Integer> repeatBySubject = new LinkedHashMap<>();
        for (Map.Entry<Long, Map<String, int[]>> entry : studentSubjectCounts.entrySet()) {
            Long sid = entry.getKey();
            for (Map.Entry<String, int[]> se : entry.getValue().entrySet()) {
                int[] counts = se.getValue();
                int attempts = counts[0];
                int fails = counts[1];
                int passes = counts[2];
                if (passes == 0 && (attempts >= t.getRepeatExamAttemptsThreshold()
                        || fails >= t.getRepeatExamFailsThreshold())) {
                    repeatStudentIds.add(sid);
                    repeatBySubject.merge(se.getKey(), 1, Integer::sum);
                }
            }
        }

        List<SubjectRepeatSummary> breakdown = new ArrayList<>();
        List<String> ordered = new ArrayList<>(SUBJECT_ORDER);
        repeatBySubject.keySet().stream().filter(s -> !ordered.contains(s)).forEach(ordered::add);
        for (String subj : ordered) {
            Integer cnt = repeatBySubject.get(subj);
            if (cnt != null && cnt > 0) {
                breakdown.add(new SubjectRepeatSummary(subj, CoachStudentDetailFacts.subjectChineseLabel(subj), cnt));
            }
        }

        Double passRate = totalCompleted == 0 ? null : round1((double) totalPassed * 100.0 / totalCompleted);
        return new RealExamAgg(repeatStudentIds.size(), List.copyOf(breakdown), totalCompleted, totalPassed, passRate);
    }

    private static Integer computeIdleDays(
            LocalDate today,
            LocalDate lastTrainingDate,
            LocalDateTime lastAppointmentAt,
            LocalDateTime lastMockAt,
            LocalDate enrollDate,
            LocalDateTime createTime) {
        List<LocalDate> dates = new ArrayList<>(4);
        if (lastTrainingDate != null) dates.add(lastTrainingDate);
        if (lastAppointmentAt != null) dates.add(lastAppointmentAt.toLocalDate());
        if (lastMockAt != null) dates.add(lastMockAt.toLocalDate());
        LocalDate latest = dates.stream().max(Comparator.naturalOrder()).orElse(null);
        if (latest == null) {
            latest = enrollDate != null ? enrollDate : (createTime != null ? createTime.toLocalDate() : null);
        }
        if (latest == null) {
            return null;
        }
        return (int) Math.max(0L, ChronoUnit.DAYS.between(latest, today));
    }

    private static String sanitizeSnippet(String raw) {
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.isEmpty()) {
            return "";
        }
        if (redacted.codePointCount(0, redacted.length()) <= MAX_SNIPPET_CODE_POINTS) {
            return redacted;
        }
        return redacted.substring(0, redacted.offsetByCodePoints(0, MAX_SNIPPET_CODE_POINTS)) + "…";
    }

    private static double round1(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static <T> List<T> safeList(List<T> raw) {
        return raw == null ? List.of() : raw;
    }

    private record ReviewAgg(
            int count, Double avgStars, Double recentAvgStars, int lowStarCount, List<String> lowStarSnippets) {
        static final ReviewAgg EMPTY = new ReviewAgg(0, null, null, 0, List.of());
    }

    private record StudentAgg(int total, int active, int graduated, int stalled) {
    }

    private record RealExamAgg(
            int repeatStudentCount,
            List<SubjectRepeatSummary> subjectBreakdown,
            int totalCompleted,
            int passCount,
            Double passRate) {
        static final RealExamAgg EMPTY = new RealExamAgg(0, List.of(), 0, 0, null);
    }
}
