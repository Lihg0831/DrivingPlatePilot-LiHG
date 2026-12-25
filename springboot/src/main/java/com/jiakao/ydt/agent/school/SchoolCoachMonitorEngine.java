package com.jiakao.ydt.agent.school;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.CoachPortrait;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.Snapshot;
import com.jiakao.ydt.alert.config.AlertProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 驾校端确定性教练质量监测引擎（Pure Java，0 LLM）。
 *
 * <p>被实时事件监测（评价/实考/分配）、定时巡检与驾校端 Agent v2 100% 共用，覆盖 6 类教练考核规则。</p>
 */
@Component
public class SchoolCoachMonitorEngine {

    public static final String RULE_LOW_RATING = "COACH_LOW_RATING";
    public static final String RULE_STUDENT_REPEAT_EXAM = "COACH_STUDENT_REPEAT_EXAM";
    public static final String RULE_LOW_STUDENTS = "COACH_LOW_STUDENTS";
    public static final String RULE_OVERLOAD = "COACH_OVERLOAD";
    public static final String RULE_INACTIVE_TRAINING = "COACH_INACTIVE_TRAINING";
    public static final String RULE_STALLED_STUDENTS = "COACH_STALLED_STUDENTS";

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

    public record CoachFinding(
            CoachPortrait coach,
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
            List<CoachFinding> findings,
            int totalCoaches,
            int highCount,
            int mediumCount,
            int normalCount,
            int totalActiveStudents,
            int totalRepeatExamStudents,
            Double schoolAverageStars,
            int lowRatingCoachCount,
            int repeatExamCoachCount,
            int lowStudentCoachCount,
            int overloadCoachCount) {

        public int alertCoachCount() {
            return highCount + mediumCount;
        }
    }

    private final AlertProperties alertProperties;

    public SchoolCoachMonitorEngine(AlertProperties alertProperties) {
        this.alertProperties = alertProperties == null ? new AlertProperties() : alertProperties;
    }

    public SchoolCoachMonitorEngine() {
        this(new AlertProperties());
    }

    public MonitorReport evaluate(Snapshot snapshot, RoleAgentAnalysisType analysisType) {
        if (snapshot == null || snapshot.coaches().isEmpty()) {
            return new MonitorReport(List.of(), 0, 0, 0, 0, 0, 0, null, 0, 0, 0, 0);
        }
        AlertProperties.Thresholds t = alertProperties.getThresholds();
        List<CoachFinding> findings = new ArrayList<>(snapshot.coaches().size());
        int highCount = 0;
        int mediumCount = 0;
        int normalCount = 0;
        int totalActiveStudents = 0;
        int totalRepeatExamStudents = 0;
        double weightedStarSum = 0.0;
        int weightedReviewCount = 0;
        int lowRatingCoaches = 0;
        int repeatExamCoaches = 0;
        int lowStudentCoaches = 0;
        int overloadCoaches = 0;

        for (CoachPortrait coach : snapshot.coaches()) {
            totalActiveStudents += coach.activeStudentCount();
            totalRepeatExamStudents += coach.repeatExamStudentCount();
            if (coach.reviewCount() > 0 && coach.averageCoachStars() != null) {
                weightedStarSum += coach.averageCoachStars() * coach.reviewCount();
                weightedReviewCount += coach.reviewCount();
            }

            CoachFinding finding = evaluateCoach(coach, t);
            findings.add(finding);

            if (SEV_HIGH.equals(finding.highestSeverity())) {
                highCount++;
            } else if (SEV_MEDIUM.equals(finding.highestSeverity())) {
                mediumCount++;
            } else {
                normalCount++;
            }
            if (finding.hits().stream().anyMatch(h -> RULE_LOW_RATING.equals(h.ruleCode()))) lowRatingCoaches++;
            if (finding.hits().stream().anyMatch(h -> RULE_STUDENT_REPEAT_EXAM.equals(h.ruleCode()))) repeatExamCoaches++;
            if (finding.hits().stream().anyMatch(h -> RULE_LOW_STUDENTS.equals(h.ruleCode()))) lowStudentCoaches++;
            if (finding.hits().stream().anyMatch(h -> RULE_OVERLOAD.equals(h.ruleCode()))) overloadCoaches++;
        }

        findings.sort(comparatorFor(analysisType));
        Double schoolAvgStars = weightedReviewCount == 0 ? null
                : BigDecimal.valueOf(weightedStarSum / weightedReviewCount).setScale(1, RoundingMode.HALF_UP).doubleValue();

        return new MonitorReport(
                List.copyOf(findings),
                snapshot.coaches().size(),
                highCount,
                mediumCount,
                normalCount,
                totalActiveStudents,
                totalRepeatExamStudents,
                schoolAvgStars,
                lowRatingCoaches,
                repeatExamCoaches,
                lowStudentCoaches,
                overloadCoaches);
    }

    public CoachFinding evaluateCoach(CoachPortrait coach) {
        return evaluateCoach(coach, alertProperties.getThresholds());
    }

    public CoachFinding evaluateCoach(CoachPortrait coach, AlertProperties.Thresholds t) {
        List<RuleHit> hits = new ArrayList<>();
        String name = coach.displayName();

        // Rule 1: COACH_LOW_RATING (HIGH: stars < 3.5 or lowStarCount >= 2; MEDIUM: stars < 4.0 or lowStarCount == 1)
        Double stars = coach.effectiveStars();
        if (coach.reviewCount() > 0) {
            boolean isHigh = (stars != null && stars < t.getCoachHighRatingThreshold())
                    || coach.lowStarReviewCount() >= t.getCoachHighLowStarCount();
            boolean isMedium = !isHigh
                    && ((stars != null && stars < t.getCoachMediumRatingThreshold())
                    || coach.lowStarReviewCount() == 1);
            if (isHigh || isMedium) {
                String sev = isHigh ? SEV_HIGH : SEV_MEDIUM;
                String reason = "学员评价均星 " + formatNum(stars) + " 分（累计 " + coach.reviewCount()
                        + " 条评价，低星差评 " + coach.lowStarReviewCount() + " 条）";
                hits.add(new RuleHit(
                        RULE_LOW_RATING,
                        sev,
                        reason,
                        "开展一对一教学服务复盘，针对学员低星反馈改进沟通方式与带教态度",
                        "学员评价质量整改提醒",
                        name + "您好，近期驾校监测到您的" + reason + "，请及时复盘学员反馈并提升教学沟通与服务质量。",
                        RULE_LOW_RATING + ":coach=" + coach.coachId()));
            }
        }

        // Rule 2: COACH_STUDENT_REPEAT_EXAM (HIGH: >=2 students repeat-exam; MEDIUM: 1 student)
        if (coach.repeatExamStudentCount() >= 1) {
            boolean isHigh = coach.repeatExamStudentCount() >= t.getCoachRepeatStudentsHighMin();
            String sev = isHigh ? SEV_HIGH : SEV_MEDIUM;
            String subjDetail = coach.repeatSubjectsText();
            String reason = "名下有 " + coach.repeatExamStudentCount() + " 名学员同一科目实考次数过多或多次未通过"
                    + (subjDetail.isEmpty() ? "" : "（" + subjDetail + "）");
            hits.add(new RuleHit(
                    RULE_STUDENT_REPEAT_EXAM,
                    sev,
                    reason,
                    "重点复盘复考集中科目的教学方法，对复考学员开展专项补训后再约考",
                    "学员同科复考偏多教学提醒",
                    name + "您好，监测到您" + reason + "，请优化对应科目教学与考前把关，优先对复考学员开展专项辅导。",
                    RULE_STUDENT_REPEAT_EXAM + ":coach=" + coach.coachId()));
        }

        // Rule 3: COACH_LOW_STUDENTS (HIGH: 0 active; MEDIUM: 1..2 active)
        if (coach.activeStudentCount() == 0) {
            hits.add(new RuleHit(
                    RULE_LOW_STUDENTS,
                    SEV_HIGH,
                    "当前在训学员数为 0 人（教练资源闲置）",
                    "核实教练在岗与招生对接情况，尽快合理分配新报名学员",
                    "在训学员数量不足提醒",
                    name + "您好，系统监测到您当前名下在训学员为 0 人，请及时与驾校教务对接生源分配与排班安排。",
                    RULE_LOW_STUDENTS + ":coach=" + coach.coachId()));
        } else if (coach.activeStudentCount() <= t.getCoachLowStudentsMediumMax()) {
            hits.add(new RuleHit(
                    RULE_LOW_STUDENTS,
                    SEV_MEDIUM,
                    "当前在训学员仅 " + coach.activeStudentCount() + " 人（生源偏少）",
                    "配合驾校招生与转介绍跟进，保持积极接训与良好口碑",
                    "在训学员偏少跟进提醒",
                    name + "您好，您当前在训学员仅 " + coach.activeStudentCount() + " 人，建议配合驾校跟进新学员对接并维护学员口碑。",
                    RULE_LOW_STUDENTS + ":coach=" + coach.coachId()));
        }

        // Rule 4: COACH_OVERLOAD (HIGH: >=18 active; MEDIUM: >=12 active)
        if (coach.activeStudentCount() >= t.getCoachOverloadMediumMin()) {
            boolean isHigh = coach.activeStudentCount() >= t.getCoachOverloadHighMin();
            String sev = isHigh ? SEV_HIGH : SEV_MEDIUM;
            hits.add(new RuleHit(
                    RULE_OVERLOAD,
                    sev,
                    "当前在训学员达 " + coach.activeStudentCount() + " 人（带教负荷偏高）",
                    "统筹协调排班或适度分流新学员，保障每位学员练车频次与通过率",
                    "带教负荷偏高提醒",
                    name + "您好，您当前在训学员已达 " + coach.activeStudentCount() + " 人，请注意合理排课，确保每位学员训练时长与质量。",
                    RULE_OVERLOAD + ":coach=" + coach.coachId()));
        }

        // Rule 5: COACH_INACTIVE_TRAINING (MEDIUM: active > 0 && recent 14d trainings == 0)
        if (coach.activeStudentCount() > 0 && coach.recent14dTrainingCount() == 0) {
            hits.add(new RuleHit(
                    RULE_INACTIVE_TRAINING,
                    SEV_MEDIUM,
                    "名下有 " + coach.activeStudentCount() + " 名在训学员，但近 14 天培训签到记录为 0 次",
                    "核查近期排课与实操签到登记情况，督促尽快恢复正常练车",
                    "近期无实操培训签到提醒",
                    name + "您好，您名下有 " + coach.activeStudentCount() + " 名在训学员，近 14 天暂无培训签到记录，请及时排课并做好签到登记。",
                    RULE_INACTIVE_TRAINING + ":coach=" + coach.coachId()));
        }

        // Rule 6: COACH_STALLED_STUDENTS (MEDIUM: stalled >= 3 && ratio >= 40%)
        if (coach.stalledStudentCount() >= t.getCoachStalledStudentsMin()
                && coach.stalledRatio() >= t.getCoachStalledRatioMin()) {
            int pct = (int) Math.round(coach.stalledRatio() * 100.0);
            hits.add(new RuleHit(
                    RULE_STALLED_STUDENTS,
                    SEV_MEDIUM,
                    "名下 " + coach.stalledStudentCount() + "/" + coach.activeStudentCount()
                            + " 名在训学员（约 " + pct + "%）超过 14 天无活动",
                    "逐一回访停滞学员排查原因，制定恢复练车与刷题计划",
                    "名下学员进度停滞提醒",
                    name + "您好，您名下有 " + coach.stalledStudentCount() + " 名在训学员连续超过 14 天无训练或模考记录，请及时回访并跟进进度。",
                    RULE_STALLED_STUDENTS + ":coach=" + coach.coachId()));
        }

        hits.sort(Comparator.comparingInt(h -> severityRank(h.severity())));
        if (hits.isEmpty()) {
            return new CoachFinding(coach, SEV_LOW, List.of(), "", "评价、生源与学员带教进度整体良好",
                    "保持当前带教与周期复盘节奏", "", "");
        }
        RuleHit primary = hits.get(0);
        String combinedReason = hits.stream()
                .limit(2)
                .map(RuleHit::reason)
                .reduce((a, b) -> a + "；" + b)
                .orElse(primary.reason());
        return new CoachFinding(
                coach,
                primary.severity(),
                List.copyOf(hits),
                primary.ruleCode(),
                combinedReason,
                primary.suggestedAction(),
                primary.reminderTitle(),
                primary.reminderContent());
    }

    private static Comparator<CoachFinding> comparatorFor(RoleAgentAnalysisType analysisType) {
        return (a, b) -> {
            int sevDiff = Integer.compare(severityRank(a.highestSeverity()), severityRank(b.highestSeverity()));
            if (sevDiff != 0) {
                return sevDiff;
            }
            if (analysisType == RoleAgentAnalysisType.COACH_LOAD_REVIEW) {
                int loadDiff = Integer.compare(loadFocusScore(b), loadFocusScore(a));
                if (loadDiff != 0) return loadDiff;
            } else if (analysisType == RoleAgentAnalysisType.STUDENT_PROGRESS_RISK) {
                int progDiff = Integer.compare(progressFocusScore(b), progressFocusScore(a));
                if (progDiff != 0) return progDiff;
            }
            int hitDiff = Integer.compare(b.hits().size(), a.hits().size());
            if (hitDiff != 0) return hitDiff;
            return a.coach().displayName().compareTo(b.coach().displayName());
        };
    }

    private static int loadFocusScore(CoachFinding f) {
        int s = 0;
        for (RuleHit h : f.hits()) {
            if (RULE_OVERLOAD.equals(h.ruleCode()) || RULE_LOW_STUDENTS.equals(h.ruleCode())) s += 30;
            else if (RULE_INACTIVE_TRAINING.equals(h.ruleCode())) s += 20;
        }
        return s;
    }

    private static int progressFocusScore(CoachFinding f) {
        int s = 0;
        for (RuleHit h : f.hits()) {
            if (RULE_STUDENT_REPEAT_EXAM.equals(h.ruleCode())) s += 30;
            else if (RULE_STALLED_STUDENTS.equals(h.ruleCode())) s += 20;
        }
        return s;
    }

    private static int severityRank(String sev) {
        if (SEV_HIGH.equals(sev)) return 0;
        if (SEV_MEDIUM.equals(sev)) return 1;
        return 2;
    }

    private static String formatNum(Double d) {
        if (d == null) return "暂无";
        return java.math.BigDecimal.valueOf(d)
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }
}
