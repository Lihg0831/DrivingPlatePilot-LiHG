package com.jiakao.ydt.agent.dashboard.strategy;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Coach dashboard builder (v1 and v2).
 */
public final class CoachDashboardBuilder {

    public BusinessDashboardView assembleV1(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        List<RoleAgentFactRows.CoachStudentRiskRow> risks = facts.studentRisks();
        List<RoleAgentFactRows.TheoryPracticeRow> theory = facts.theoryPractice();

        int highCount = 0;
        int mediumCount = 0;
        int lowCount = 0;
        List<DashboardAssemblerSupport.RankedHighlight> rankedHighlights = new ArrayList<>();
        int seq = 0;

        for (RoleAgentFactRows.CoachStudentRiskRow row : risks) {
            String level = classifyCoachStudentRisk(row);
            switch (level) {
                case BusinessDashboardView.HIGHLIGHT_HIGH -> highCount++;
                case BusinessDashboardView.HIGHLIGHT_MEDIUM -> mediumCount++;
                default -> lowCount++;
            }
            rankedHighlights.add(new DashboardAssemblerSupport.RankedHighlight(
                    seq++, level, new BusinessDashboardView.HighlightItem(
                    DashboardAssemblerSupport.safeName(row.displayName()),
                    level,
                    DashboardAssemblerSupport.highlightLabel(level, "重点关注", "需留意", "状态良好"),
                    coachStudentReason(row),
                    coachStudentAction(level, DashboardAssemblerSupport.safeName(row.displayName())))));
        }

        long theoryWeakCount = theory.stream()
                .filter(row -> (row.latestScore() != null && row.latestScore() < 90)
                        || (row.averageScore() != null && row.averageScore().compareTo(BigDecimal.valueOf(90)) < 0)
                        || row.wrongQuestionCount() > 0)
                .count();

        if (rankedHighlights.isEmpty() && !theory.isEmpty()) {
            for (RoleAgentFactRows.TheoryPracticeRow row : theory) {
                String level = classifyTheoryRisk(row);
                rankedHighlights.add(new DashboardAssemblerSupport.RankedHighlight(
                        seq++, level, new BusinessDashboardView.HighlightItem(
                        DashboardAssemblerSupport.safeName(row.displayName()),
                        level,
                        DashboardAssemblerSupport.highlightLabel(level, "重点关注", "需留意", "状态良好"),
                        theoryReason(row),
                        "复核该学员理论错题记录并安排专项复练")));
            }
        }

        List<BusinessDashboardView.HighlightItem> highlights =
                DashboardAssemblerSupport.sortAndLimitHighlights(rankedHighlights);

        int totalStudents = !risks.isEmpty() ? risks.size()
                : (int) theory.stream().map(r -> DashboardAssemblerSupport.safeName(r.displayName())).distinct().count();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        cards.add(new BusinessDashboardView.MetricCard(
                "student_total", "名下学员数", String.valueOf(totalStudents), "人",
                BusinessDashboardView.TONE_INFO, "当前范围覆盖学员"));
        cards.add(new BusinessDashboardView.MetricCard(
                "high_risk", "重点关注", String.valueOf(highCount), "人",
                highCount > 0 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_GOOD,
                highCount > 0 ? "存在低分/挂科或未绑定风险" : "暂无高风险学员"));
        cards.add(new BusinessDashboardView.MetricCard(
                "medium_risk", "需留意", String.valueOf(mediumCount), "人",
                mediumCount > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                mediumCount > 0 ? "成绩待巩固或近期未约练" : "暂无中风险学员"));
        if (!theory.isEmpty()) {
            cards.add(new BusinessDashboardView.MetricCard(
                    "theory_weak", "理论薄弱记录", String.valueOf(theoryWeakCount), "条",
                    theoryWeakCount > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                    "模拟未达90分或存在错题记录"));
        } else {
            cards.add(new BusinessDashboardView.MetricCard(
                    "good_students", "状态良好", String.valueOf(lowCount), "人",
                    BusinessDashboardView.TONE_GOOD, "保持常规带教节奏"));
        }

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        if (!risks.isEmpty()) {
            int total = risks.size();
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_RISK_SEGMENT,
                    "学员风险分布",
                    List.of(
                            new BusinessDashboardView.ChartItem("重点关注", highCount, "人",
                                    DashboardAssemblerSupport.ratio(highCount, total), BusinessDashboardView.TONE_DANGER),
                            new BusinessDashboardView.ChartItem("需留意", mediumCount, "人",
                                    DashboardAssemblerSupport.ratio(mediumCount, total), BusinessDashboardView.TONE_WARNING),
                            new BusinessDashboardView.ChartItem("状态良好", lowCount, "人",
                                    DashboardAssemblerSupport.ratio(lowCount, total), BusinessDashboardView.TONE_GOOD))));
        }

        if (!theory.isEmpty()) {
            List<RoleAgentFactRows.TheoryPracticeRow> withWrong = theory.stream()
                    .filter(r -> r.wrongQuestionCount() > 0)
                    .sorted(Comparator.comparingLong(RoleAgentFactRows.TheoryPracticeRow::wrongQuestionCount).reversed())
                    .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                    .toList();
            if (!withWrong.isEmpty()) {
                long sum = withWrong.stream().mapToLong(RoleAgentFactRows.TheoryPracticeRow::wrongQuestionCount).sum();
                List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
                for (RoleAgentFactRows.TheoryPracticeRow row : withWrong) {
                    String tone = row.wrongQuestionCount() >= 15 ? BusinessDashboardView.TONE_DANGER
                            : (row.wrongQuestionCount() >= 5 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                    items.add(new BusinessDashboardView.ChartItem(
                            DashboardAssemblerSupport.safeName(row.displayName()),
                            row.wrongQuestionCount(),
                            "题",
                            DashboardAssemblerSupport.ratio(row.wrongQuestionCount(), sum),
                            tone));
                }
                charts.add(new BusinessDashboardView.ChartSeries(
                        BusinessDashboardView.CHART_HORIZONTAL_BAR, "学员理论错题分布", items));
            }
        }

        BusinessDashboardView.StatusBadge badge;
        if (highCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING, "存在重点关注学员",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下" + totalStudents + "名学员中有" + highCount + "名需重点关注，建议优先复核跟进"));
        } else if (mediumCount > 0 || theoryWeakCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "部分学员需加强跟进",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下" + totalStudents + "名学员整体可控，建议重点巩固薄弱学员理论与练习节奏"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "带教状态整体良好",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下" + totalStudents + "名学员状态平稳，保持常规带教与周期复核即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add("优先复核「" + highlights.get(0).title() + "」的模拟成绩与训练记录");
        }
        if (theoryWeakCount > 0) {
            fallbackActions.add("核对理论薄弱学员的错题记录并安排对应章节复练");
        }
        fallbackActions.add("按常规节奏持续观察名下学员约练与模考变化");

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    public BusinessDashboardView assembleV2(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(report, "report");

        if (snapshot.isEmpty() || report.totalStudents() == 0) {
            BusinessDashboardView.StatusBadge emptyBadge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA,
                    "暂无名下学员",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "当前尚未分配名下学员，待驾校绑定学员后即可自动开展学情监测与带教诊断"));
            List<BusinessDashboardView.MetricCard> emptyCards = List.of(
                    new BusinessDashboardView.MetricCard("student_total", "名下学员", "0", "人",
                            BusinessDashboardView.TONE_NEUTRAL, "暂无在册学员"),
                    new BusinessDashboardView.MetricCard("unqualified_total", "待提醒学员", "0", "人",
                            BusinessDashboardView.TONE_GOOD, "暂无预警对象"));
            List<BusinessDashboardView.ActionRoute> emptyQuick = List.of(
                    BusinessDashboardView.ActionRoute.safeOrNull("/app/my-students", Map.of(), "查看我的学员"));
            return new BusinessDashboardView(
                    emptyBadge, emptyCards, List.of(), List.of(),
                    DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions,
                            List.of("核对驾校学员分配情况，完成绑定后再次发起学情分析")),
                    emptyQuick);
        }

        int total = report.totalStudents();
        int unqualified = report.unqualifiedCount();
        int highCount = report.highCount();
        int mediumCount = report.mediumCount();
        int normalCount = report.normalCount();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(5);
        cards.add(new BusinessDashboardView.MetricCard(
                "student_total", "名下学员", String.valueOf(total), "人",
                BusinessDashboardView.TONE_INFO, "当前归属名下在册学员"));
        cards.add(new BusinessDashboardView.MetricCard(
                "unqualified_total", "待提醒学员", String.valueOf(unqualified), "人",
                highCount > 0 ? BusinessDashboardView.TONE_DANGER
                        : (mediumCount > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD),
                highCount > 0 ? "高危 " + highCount + " 人、需留意 " + mediumCount + " 人"
                        : (mediumCount > 0 ? "需留意 " + mediumCount + " 人" : "全部学员状态正常")));
        cards.add(new BusinessDashboardView.MetricCard(
                "mock_unqualified", "模考未达标", String.valueOf(report.mockUnqualifiedCount()), "人",
                report.mockUnqualifiedCount() > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                "科目一/四理论均分或最近分未稳达 90 分"));
        cards.add(new BusinessDashboardView.MetricCard(
                "repeat_exam_blocked", "实考复考受阻", String.valueOf(report.repeatExamBlockedCount()), "人",
                report.repeatExamBlockedCount() > 0 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_GOOD,
                "同科实考累计 ≥3 次或未通过 ≥2 次"));
        cards.add(new BusinessDashboardView.MetricCard(
                "stalled_students", "长期停滞", String.valueOf(report.stalledCount()), "人",
                report.stalledCount() > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                "超过 14 天无模考、预约或培训记录"));

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>(3);
        charts.add(new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_RISK_SEGMENT,
                "名下学员达标分布",
                List.of(
                        new BusinessDashboardView.ChartItem("高危待提醒", highCount, "人",
                                DashboardAssemblerSupport.ratio(highCount, total), BusinessDashboardView.TONE_DANGER),
                        new BusinessDashboardView.ChartItem("需留意", mediumCount, "人",
                                DashboardAssemblerSupport.ratio(mediumCount, total), BusinessDashboardView.TONE_WARNING),
                        new BusinessDashboardView.ChartItem("进展良好", normalCount, "人",
                                DashboardAssemblerSupport.ratio(normalCount, total), BusinessDashboardView.TONE_GOOD))));

        List<BusinessDashboardView.ChartItem> stageItems = new ArrayList<>();
        int maxStage = report.stageDistribution().values().stream().mapToInt(Integer::intValue).max().orElse(1);
        for (int s = 1; s <= 5; s++) {
            int cnt = report.stageDistribution().getOrDefault(s, 0);
            if (cnt > 0) {
                stageItems.add(new BusinessDashboardView.ChartItem(
                        CoachStudentDetailFacts.stageChineseLabel(s), cnt, "人",
                        DashboardAssemblerSupport.ratio(cnt, Math.max(1, maxStage)),
                        s == 5 ? BusinessDashboardView.TONE_GOOD : BusinessDashboardView.TONE_INFO));
            }
        }
        if (!stageItems.isEmpty()) {
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "学员当前训练阶段分布", stageItems));
        }

        List<CoachStudentMonitorEngine.StudentFinding> focusStudents = report.findings().stream()
                .filter(f -> f.student().totalWrongQuestions() > 0 || f.student().worstRepeatAttempts() > 0)
                .sorted(Comparator.comparingInt((CoachStudentMonitorEngine.StudentFinding f) ->
                        f.student().worstRepeatAttempts() * 10 + f.student().totalWrongQuestions()).reversed())
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        if (!focusStudents.isEmpty()) {
            boolean useRepeatChart = focusStudents.stream().anyMatch(f -> f.student().worstRepeatAttempts() >= 2);
            if (useRepeatChart) {
                List<CoachStudentMonitorEngine.StudentFinding> repeatRows = focusStudents.stream()
                        .filter(f -> f.student().worstRepeatAttempts() > 0)
                        .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                        .toList();
                int maxAttempts = Math.max(1, repeatRows.stream()
                        .mapToInt(f -> f.student().worstRepeatAttempts()).max().orElse(1));
                List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
                for (CoachStudentMonitorEngine.StudentFinding f : repeatRows) {
                    int att = f.student().worstRepeatAttempts();
                    items.add(new BusinessDashboardView.ChartItem(
                            f.student().displayName(), att, "次",
                            DashboardAssemblerSupport.ratio(att, maxAttempts),
                            att >= 3 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_WARNING));
                }
                charts.add(new BusinessDashboardView.ChartSeries(
                        BusinessDashboardView.CHART_HORIZONTAL_BAR, "实考未通过科目累计参考次数", items));
            } else {
                int maxWrong = Math.max(1, focusStudents.stream()
                        .mapToInt(f -> f.student().totalWrongQuestions()).max().orElse(1));
                List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
                for (CoachStudentMonitorEngine.StudentFinding f : focusStudents) {
                    int wc = f.student().totalWrongQuestions();
                    items.add(new BusinessDashboardView.ChartItem(
                            f.student().displayName(), wc, "题",
                            DashboardAssemblerSupport.ratio(wc, maxWrong),
                            wc >= 15 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_WARNING));
                }
                charts.add(new BusinessDashboardView.ChartSeries(
                        BusinessDashboardView.CHART_HORIZONTAL_BAR, "学员积压错题排行", items));
            }
        }

        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        for (CoachStudentMonitorEngine.StudentFinding f : report.findings()) {
            if (highlights.size() >= DashboardAssemblerSupport.MAX_HIGHLIGHTS) {
                break;
            }
            CoachStudentDetailFacts.StudentPortrait p = f.student();
            String level = f.highestSeverity();
            String levelLabel = DashboardAssemblerSupport.highlightLabel(level, "重点提醒", "需留意", "进展良好");
            boolean examIssue = CoachStudentMonitorEngine.RULE_EXAM_REPEAT_FAIL.equals(f.primaryRuleCode())
                    || CoachStudentMonitorEngine.RULE_REAL_EXAM_FAIL_ONCE.equals(f.primaryRuleCode())
                    || CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK.equals(f.primaryRuleCode());
            BusinessDashboardView.ActionRoute actionRoute = examIssue
                    ? BusinessDashboardView.ActionRoute.safeOrNull("/app/exam-reg", Map.of(), "查看考场报考")
                    : BusinessDashboardView.ActionRoute.safeOrNull("/app/my-students", Map.of(), "查看学员档案");
            BusinessDashboardView.RemindTarget remindTarget = f.isUnqualified()
                    ? BusinessDashboardView.RemindTarget.safeOrNull(
                            "STUDENT", p.studentId(), p.displayName(),
                            f.primaryRuleCode(), f.defaultReminderTitle(), f.defaultReminderContent())
                    : null;
            highlights.add(new BusinessDashboardView.HighlightItem(
                    p.displayName() + "（" + p.stageLabel() + "）",
                    level,
                    levelLabel,
                    f.combinedReason(),
                    f.recommendedAction(),
                    actionRoute,
                    remindTarget));
        }

        BusinessDashboardView.StatusBadge badge;
        if (highCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    "有 " + highCount + " 名学员需重点提醒",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员中发现 " + highCount + " 名高风险学员（共 " + unqualified
                                    + " 名待跟进），建议优先复盘并发送练习提醒"));
        } else if (mediumCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "有 " + mediumCount + " 名学员需留意",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员整体可控，其中 " + mediumCount + " 名需加强模拟巩固或恢复练车节奏"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "名下学员进展良好",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员模拟成绩、真实考试与训练进度整体平稳，保持常规带教节奏即可"));
        }

        List<BusinessDashboardView.ActionRoute> quickActions = List.of(
                BusinessDashboardView.ActionRoute.safeOrNull("/app/my-students", Map.of(), "我的学员"),
                BusinessDashboardView.ActionRoute.safeOrNull("/app/exam-reg", Map.of(), "考场报考"),
                BusinessDashboardView.ActionRoute.safeOrNull("/app/mock-records", Map.of(), "考试记录"));

        List<String> fallbackActions = new ArrayList<>();
        if (!report.findings().isEmpty() && report.findings().get(0).isUnqualified()) {
            CoachStudentMonitorEngine.StudentFinding top = report.findings().get(0);
            fallbackActions.add("优先跟进「" + top.student().displayName() + "」：" + top.recommendedAction());
        }
        if (report.repeatExamBlockedCount() > 0) {
            fallbackActions.add("对 " + report.repeatExamBlockedCount() + " 名实考复考受阻学员逐一复盘失分环节后再约补考");
        }
        if (report.mockUnqualifiedCount() > 0) {
            fallbackActions.add("督促 " + report.mockUnqualifiedCount() + " 名理论未达标学员先清错题本再完成全真模拟");
        }
        if (fallbackActions.isEmpty()) {
            fallbackActions.add("按常规周期持续观察名下学员模考分数、约练出勤与报考状态变化");
        }

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions),
                quickActions);
    }

    private static String classifyCoachStudentRisk(RoleAgentFactRows.CoachStudentRiskRow row) {
        if (!row.coachAssigned()) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if (row.latestMockScore() != null && row.latestMockScore() < 60) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        String status = row.latestExamStatus() == null ? "" : row.latestExamStatus().trim().toUpperCase(Locale.ROOT);
        if ("FAILED".equals(status) || "REJECTED".equals(status)) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if (row.latestMockScore() != null && row.latestMockScore() < 90) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        if (row.lastAppointmentAt() == null || "PENDING".equals(status)) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        return BusinessDashboardView.HIGHLIGHT_LOW;
    }

    private static String classifyTheoryRisk(RoleAgentFactRows.TheoryPracticeRow row) {
        if ((row.latestScore() != null && row.latestScore() < 60)
                || (row.passRate() != null && row.passRate().compareTo(BigDecimal.valueOf(60)) < 0)) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if ((row.latestScore() != null && row.latestScore() < 90) || row.wrongQuestionCount() > 0) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        return BusinessDashboardView.HIGHLIGHT_LOW;
    }

    private static String coachStudentReason(RoleAgentFactRows.CoachStudentRiskRow row) {
        List<String> parts = new ArrayList<>();
        if (!row.coachAssigned()) {
            parts.add("尚未绑定带教教练");
        }
        if (row.latestMockScore() != null) {
            parts.add("最近模拟 " + row.latestMockScore() + " 分");
        }
        if (row.latestExamStatus() != null && !row.latestExamStatus().isBlank()) {
            parts.add("考试状态：" + AggregateLabelCatalog.displayStatusValue(row.latestExamStatus()));
        }
        if (parts.isEmpty()) {
            parts.add(row.learningStage() != null ? "当前处于科目" + row.learningStage() + "阶段" : "近期保持常规训练状态");
        }
        return String.join("，", parts);
    }

    private static String coachStudentAction(String level, String name) {
        return switch (level) {
            case BusinessDashboardView.HIGHLIGHT_HIGH -> "优先复核「" + name + "」薄弱项并安排针对性复练";
            case BusinessDashboardView.HIGHLIGHT_MEDIUM -> "核对「" + name + "」练习与模考进度并加强巩固";
            default -> "保持对「" + name + "」的常规观察与周期复核";
        };
    }

    private static String theoryReason(RoleAgentFactRows.TheoryPracticeRow row) {
        List<String> parts = new ArrayList<>();
        parts.add("模拟 " + row.attempts() + " 次");
        if (row.latestScore() != null) {
            parts.add("最近 " + row.latestScore() + " 分");
        }
        if (row.wrongQuestionCount() > 0) {
            parts.add("错题 " + row.wrongQuestionCount() + " 条");
        }
        return String.join("，", parts);
    }
}
