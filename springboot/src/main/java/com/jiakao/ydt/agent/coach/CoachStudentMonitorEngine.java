package com.jiakao.ydt.agent.coach;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.Snapshot;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.StudentPortrait;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectMockStats;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectRealExamStats;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.alert.config.AlertProperties;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 教练端确定性学员达标监测引擎（Pure Java，0 LLM）。
 *
 * <p>被实时事件监听器、定时巡检与教练端 Agent v2 100% 共用，确保顶栏实时预警铃铛与 Agent 看板结论严格一致。</p>
 */
@Component
public class CoachStudentMonitorEngine {

    public static final String RULE_EXAM_REPEAT_FAIL = "STUDENT_EXAM_REPEAT_FAIL";
    public static final String RULE_PRE_EXAM_RISK = "STUDENT_PRE_EXAM_RISK";
    public static final String RULE_MOCK_LOW = "STUDENT_MOCK_LOW";
    public static final String RULE_REAL_EXAM_FAIL_ONCE = "STUDENT_REAL_EXAM_FAIL_ONCE";
    public static final String RULE_STAGE_STALLED = "STUDENT_STAGE_STALLED";

    public static final String SEV_HIGH = "HIGH";
    public static final String SEV_MEDIUM = "MEDIUM";
    public static final String SEV_LOW = "LOW";

    public record RuleHit(
            String ruleCode,
            String severity,
            String reason,
            String suggestedAction,
            String reminderTitle,
            String reminderContent,
            String dedupKey) {
    }

    public record StudentFinding(
            StudentPortrait student,
            String highestSeverity,
            List<RuleHit> hits,
            String primaryRuleCode,
            String combinedReason,
            String recommendedAction,
            String defaultReminderTitle,
            String defaultReminderContent) {

        public boolean isUnqualified() {
            return !hits.isEmpty();
        }
    }

    public record MonitorReport(
            List<StudentFinding> findings,
            int totalStudents,
            int highCount,
            int mediumCount,
            int normalCount,
            int mockUnqualifiedCount,
            int repeatExamBlockedCount,
            int stalledCount,
            Map<Integer, Integer> stageDistribution) {

        public int unqualifiedCount() {
            return highCount + mediumCount;
        }
    }

    private final AlertProperties alertProperties;

    public CoachStudentMonitorEngine(AlertProperties alertProperties) {
        this.alertProperties = alertProperties == null ? new AlertProperties() : alertProperties;
    }

    public CoachStudentMonitorEngine() {
        this(new AlertProperties());
    }

    public MonitorReport evaluate(Snapshot snapshot, RoleAgentAnalysisType analysisType) {
        LocalDate today = snapshot.dataAsOf() == null ? LocalDate.now() : snapshot.dataAsOf().toLocalDate();
        return evaluate(snapshot, analysisType, today);
    }

    public MonitorReport evaluate(Snapshot snapshot, RoleAgentAnalysisType analysisType, LocalDate today) {
        if (snapshot == null || snapshot.students().isEmpty()) {
            return new MonitorReport(List.of(), 0, 0, 0, 0, 0, 0, 0, Map.of());
        }
        AlertProperties.Thresholds t = alertProperties.getThresholds();
        List<StudentFinding> findings = new ArrayList<>(snapshot.students().size());
        int highCount = 0;
        int mediumCount = 0;
        int normalCount = 0;
        int mockUnqualifiedCount = 0;
        int repeatExamBlockedCount = 0;
        int stalledCount = 0;
        Map<Integer, Integer> stageDist = new LinkedHashMap<>();
        for (int s = 1; s <= 5; s++) {
            stageDist.put(s, 0);
        }

        for (StudentPortrait student : snapshot.students()) {
            int stage = Math.max(1, Math.min(5, student.learningStage()));
            stageDist.merge(stage, 1, Integer::sum);

            StudentFinding finding = evaluateStudent(student, today, t);
            findings.add(finding);

            if (SEV_HIGH.equals(finding.highestSeverity())) {
                highCount++;
            } else if (SEV_MEDIUM.equals(finding.highestSeverity())) {
                mediumCount++;
            } else {
                normalCount++;
            }
            if (finding.hits().stream().anyMatch(h -> RULE_MOCK_LOW.equals(h.ruleCode()))) {
                mockUnqualifiedCount++;
            }
            if (finding.hits().stream().anyMatch(h -> RULE_EXAM_REPEAT_FAIL.equals(h.ruleCode()))) {
                repeatExamBlockedCount++;
            }
            if (finding.hits().stream().anyMatch(h -> RULE_STAGE_STALLED.equals(h.ruleCode()))) {
                stalledCount++;
            }
        }

        findings.sort(comparatorFor(analysisType));
        return new MonitorReport(
                List.copyOf(findings),
                snapshot.students().size(),
                highCount,
                mediumCount,
                normalCount,
                mockUnqualifiedCount,
                repeatExamBlockedCount,
                stalledCount,
                Map.copyOf(stageDist));
    }

    public StudentFinding evaluateStudent(StudentPortrait student, LocalDate today) {
        return evaluateStudent(student, today, alertProperties.getThresholds());
    }

    public StudentFinding evaluateStudent(StudentPortrait student, LocalDate today, AlertProperties.Thresholds t) {
        List<RuleHit> hits = new ArrayList<>();
        String name = student.displayName();

        // Rule 1: STUDENT_EXAM_REPEAT_FAIL (HIGH) - per-subject unpassed attempts >= 3 or fails >= 2
        List<String> repeatSubjects = new ArrayList<>();
        for (SubjectRealExamStats exam : student.realExams()) {
            if (exam.passCount() == 0
                    && (exam.attempts() >= t.getRepeatExamAttemptsThreshold()
                    || exam.failCount() >= t.getRepeatExamFailsThreshold())) {
                String subjLabel = exam.subjectLabel();
                repeatSubjects.add(exam.examSubject());
                String reason = subjLabel + "实考已累计 " + exam.attempts() + " 次"
                        + (exam.failCount() > 0 ? "（未通过 " + exam.failCount() + " 次）" : "")
                        + "且尚未通过";
                hits.add(new RuleHit(
                        RULE_EXAM_REPEAT_FAIL,
                        SEV_HIGH,
                        reason,
                        "暂停盲目约考，针对" + subjLabel + "开展一对一失分复盘后再报考",
                        "关于" + subjLabel + "复考提醒",
                        name + "同学，你的" + subjLabel + "已累计考试 " + exam.attempts() + " 次"
                                + (exam.failCount() > 0 ? "（未通过 " + exam.failCount() + " 次）" : "")
                                + "，建议先暂停盲目约考，尽快联系教练复盘失分点并开展专项巩固。",
                        RULE_EXAM_REPEAT_FAIL + ":student=" + student.studentId() + ":subj=" + exam.examSubject()));
            }
        }

        // Rule 2: STUDENT_PRE_EXAM_RISK (HIGH) - upcoming exam within 7 days with weak readiness for THAT subject
        if (student.hasUpcomingExamWithinDays(today, t.getPreExamDaysWindow())
                && student.upcomingExamSubject() != null) {
            String upcomingSubj = student.upcomingExamSubject().trim().toUpperCase(Locale.ROOT);
            String subjLabel = CoachStudentDetailFacts.subjectChineseLabel(upcomingSubj);
            long daysLeft = Math.max(0L, ChronoUnit.DAYS.between(today, student.upcomingExamDate()));
            if ("SUBJECT1".equals(upcomingSubj) || "SUBJECT4".equals(upcomingSubj)) {
                int mockSubj = "SUBJECT4".equals(upcomingSubj) ? 4 : 1;
                SubjectMockStats ms = student.mockStatsForSubject(mockSubj);
                boolean weak = !ms.hasHistory()
                        || (ms.averageScore() != null && ms.averageScore() < t.getMockMediumAvgThreshold())
                        || (ms.latestScore() != null && ms.latestScore() < t.getMockMediumLatestThreshold());
                if (weak) {
                    String detail = !ms.hasHistory()
                            ? "暂无" + subjLabel + "模拟考记录"
                            : subjLabel + "模拟均分 " + formatNum(ms.averageScore()) + " 分、最近 " + ms.latestScore() + " 分";
                    hits.add(new RuleHit(
                            RULE_PRE_EXAM_RISK,
                            SEV_HIGH,
                            "距" + subjLabel + "考试仅 " + daysLeft + " 天，" + detail,
                            "考前集中清错题并连续完成" + subjLabel + "全真模拟直至稳定 90 分以上",
                            subjLabel + "临考冲刺提醒",
                            name + "同学，距离你的" + subjLabel + "考试仅剩 " + daysLeft + " 天（" + detail
                                    + "），请抓紧在系统内清理薄弱错题并完成全真模拟冲刺。",
                            RULE_PRE_EXAM_RISK + ":student=" + student.studentId() + ":subj=" + upcomingSubj));
                }
            } else if ("SUBJECT2".equals(upcomingSubj) || "SUBJECT3".equals(upcomingSubj)) {
                int recentTrainings = "SUBJECT2".equals(upcomingSubj)
                        ? student.recent14dSubject2Trainings()
                        : student.recent14dSubject3Trainings();
                if (recentTrainings == 0) {
                    hits.add(new RuleHit(
                            RULE_PRE_EXAM_RISK,
                            SEV_HIGH,
                            "距" + subjLabel + "实考仅 " + daysLeft + " 天，近 14 天无" + subjLabel + "实操培训记录",
                            "尽快安排考前" + subjLabel + "实操强化练车与模拟路线走场",
                            subjLabel + "考前练车提醒",
                            name + "同学，距离你的" + subjLabel + "考试仅剩 " + daysLeft
                                    + " 天，近 14 天尚未有实操签到记录，请尽快预约考前加固练车。",
                            RULE_PRE_EXAM_RISK + ":student=" + student.studentId() + ":subj=" + upcomingSubj));
                }
            }
        }

        // Rule 3: STUDENT_MOCK_LOW (HIGH / MEDIUM) - ONLY checks matching subject for stage 1 (subject 1) or stage 4 (subject 4)
        if (student.learningStage() == 1 || student.learningStage() == 4) {
            int targetSubj = student.learningStage() == 4 ? 4 : 1;
            SubjectMockStats ms = student.mockStatsForSubject(targetSubj);
            String subjLabel = targetSubj == 4 ? "科目四" : "科目一";
            if (ms.hasHistory()) {
                boolean isHigh = (ms.averageScore() != null && ms.averageScore() < t.getMockHighAvgThreshold())
                        || (ms.latestScore() != null && ms.latestScore() < t.getMockHighLatestThreshold());
                boolean isMedium = !isHigh
                        && ((ms.averageScore() != null && ms.averageScore() < t.getMockMediumAvgThreshold())
                        || (ms.latestScore() != null && ms.latestScore() < t.getMockMediumLatestThreshold()));
                if (isHigh || isMedium) {
                    String sev = isHigh ? SEV_HIGH : SEV_MEDIUM;
                    String reason = subjLabel + "模拟均分 " + formatNum(ms.averageScore()) + " 分、最近 "
                            + ms.latestScore() + " 分"
                            + (ms.wrongQuestionCount() > 0 ? "（错题 " + ms.wrongQuestionCount() + " 题）" : "");
                    hits.add(new RuleHit(
                            RULE_MOCK_LOW,
                            sev,
                            reason,
                            "优先清理" + subjLabel + "错题本再进行全真模拟检测",
                            subjLabel + "模拟成绩提升提醒",
                            name + "同学，你近期" + reason + "，距离 90 分及格线仍有差距，建议先清理错题本再做全真模拟。",
                            RULE_MOCK_LOW + ":student=" + student.studentId() + ":subj=" + targetSubj));
                }
            }
        }

        // Rule 4: STUDENT_REAL_EXAM_FAIL_ONCE (MEDIUM) - 1 failed real exam not yet passed & not already repeat-fail
        for (SubjectRealExamStats exam : student.realExams()) {
            if (exam.passCount() == 0
                    && exam.failCount() == 1
                    && !repeatSubjects.contains(exam.examSubject())) {
                String subjLabel = exam.subjectLabel();
                String scoreNote = exam.latestScore() != null ? "（实考 " + exam.latestScore() + " 分）" : "";
                hits.add(new RuleHit(
                        RULE_REAL_EXAM_FAIL_ONCE,
                        SEV_MEDIUM,
                        subjLabel + "近期实考未通过 1 次" + scoreNote + "且尚未补考通过",
                        "安抚备考心态并针对失分项安排补训后再约补考",
                        subjLabel + "补考复盘提醒",
                        name + "同学，你的" + subjLabel + "考试暂未通过" + scoreNote
                                + "，别灰心，建议与教练复盘失分环节并加固练习后再约补考。",
                        RULE_REAL_EXAM_FAIL_ONCE + ":student=" + student.studentId() + ":subj=" + exam.examSubject()));
            }
        }

        // Rule 5: STUDENT_STAGE_STALLED (HIGH >=30d / MEDIUM >=14d) for active stages 1..4
        if (student.learningStage() >= 1 && student.learningStage() <= 4
                && student.daysSinceLastActivity() != null
                && student.daysSinceLastActivity() >= t.getStalledMediumDays()) {
            int days = student.daysSinceLastActivity();
            boolean isHigh = days >= t.getStalledHighDays();
            String sev = isHigh ? SEV_HIGH : SEV_MEDIUM;
            hits.add(new RuleHit(
                    RULE_STAGE_STALLED,
                    sev,
                    student.stageLabel() + "阶段已超过 " + days + " 天无模考、预约或培训记录",
                    "联系学员了解进度障碍，尽快预约练车或恢复刷题节奏",
                    "学车进度恢复提醒",
                    name + "同学，你在" + student.stageLabel() + "阶段已连续 " + days
                            + " 天未练习或约车，建议尽快安排训练恢复学车进度。",
                    RULE_STAGE_STALLED + ":student=" + student.studentId()));
        }

        hits.sort(Comparator.comparingInt(h -> severityRank(h.severity())));
        if (hits.isEmpty()) {
            return new StudentFinding(student, SEV_LOW, List.of(), "", "当前阶段训练与成绩整体正常",
                    "保持当前复习与实操节奏", "", "");
        }
        RuleHit primary = hits.get(0);
        boolean hasPreExamMockDetail = hits.stream()
                .anyMatch(h -> RULE_PRE_EXAM_RISK.equals(h.ruleCode()) && h.reason().contains("模拟均分"));
        List<String> distinctReasons = new ArrayList<>();
        for (RuleHit hit : hits) {
            if (hasPreExamMockDetail && RULE_MOCK_LOW.equals(hit.ruleCode())) {
                continue;
            }
            if (!distinctReasons.contains(hit.reason())) {
                distinctReasons.add(hit.reason());
            }
            if (distinctReasons.size() >= 2) {
                break;
            }
        }
        String combinedReason = distinctReasons.isEmpty()
                ? primary.reason()
                : String.join("；", distinctReasons);
        return new StudentFinding(
                student,
                primary.severity(),
                List.copyOf(hits),
                primary.ruleCode(),
                combinedReason,
                primary.suggestedAction(),
                primary.reminderTitle(),
                primary.reminderContent());
    }

    private static Comparator<StudentFinding> comparatorFor(RoleAgentAnalysisType analysisType) {
        return (a, b) -> {
            int sevDiff = Integer.compare(severityRank(a.highestSeverity()), severityRank(b.highestSeverity()));
            if (sevDiff != 0) {
                return sevDiff;
            }
            if (analysisType == RoleAgentAnalysisType.EXAM_READINESS) {
                int examDiff = Integer.compare(examFocusScore(b), examFocusScore(a));
                if (examDiff != 0) {
                    return examDiff;
                }
            } else if (analysisType == RoleAgentAnalysisType.TEACHING_PLAN) {
                int planDiff = Integer.compare(teachingPlanScore(b), teachingPlanScore(a));
                if (planDiff != 0) {
                    return planDiff;
                }
            }
            int hitDiff = Integer.compare(b.hits().size(), a.hits().size());
            if (hitDiff != 0) {
                return hitDiff;
            }
            return a.student().displayName().compareTo(b.student().displayName());
        };
    }

    private static int examFocusScore(StudentFinding f) {
        int s = 0;
        for (RuleHit h : f.hits()) {
            if (RULE_PRE_EXAM_RISK.equals(h.ruleCode())) s += 30;
            else if (RULE_EXAM_REPEAT_FAIL.equals(h.ruleCode())) s += 25;
            else if (RULE_REAL_EXAM_FAIL_ONCE.equals(h.ruleCode())) s += 15;
        }
        return s;
    }

    private static int teachingPlanScore(StudentFinding f) {
        int s = 0;
        for (RuleHit h : f.hits()) {
            if (RULE_STAGE_STALLED.equals(h.ruleCode())) s += 25;
            else if (RULE_MOCK_LOW.equals(h.ruleCode())) s += 20;
        }
        return s;
    }

    private static int severityRank(String sev) {
        if (SEV_HIGH.equals(sev)) return 0;
        if (SEV_MEDIUM.equals(sev)) return 1;
        return 2;
    }

    private static String formatNum(Double d) {
        if (d == null) return "0";
        return java.math.BigDecimal.valueOf(d)
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }
}
