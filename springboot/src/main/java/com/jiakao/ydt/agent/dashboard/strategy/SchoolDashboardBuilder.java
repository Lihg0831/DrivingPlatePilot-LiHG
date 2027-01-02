package com.jiakao.ydt.agent.dashboard.strategy;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * School dashboard builder (v1 and v2).
 */
public final class SchoolDashboardBuilder {

    public BusinessDashboardView assembleV1(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        List<RoleAgentFactRows.CoachLoadRow> loads = facts.coachLoads();
        List<RoleAgentFactRows.CoachReviewRow> reviews = facts.coachReviews();
        List<RoleAgentFactRows.AggregateRow> aggregates = facts.aggregates();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        if (!loads.isEmpty()) {
            long highLoadCoaches = loads.stream()
                    .filter(r -> r.studentCount() >= 10 || r.upcomingAppointmentCount() >= 10)
                    .count();
            cards.add(new BusinessDashboardView.MetricCard(
                    "coach_count", "统计教练数", String.valueOf(loads.size()), "名",
                    BusinessDashboardView.TONE_INFO, "当前驾校在统计教练"));
            cards.add(new BusinessDashboardView.MetricCard(
                    "high_load_coaches", "高负荷教练", String.valueOf(highLoadCoaches), "名",
                    highLoadCoaches > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                    highLoadCoaches > 0 ? "带教学员或待办预约较多" : "教练负荷整体均衡"));
        }
        if (!reviews.isEmpty()) {
            long lowStarCoaches = reviews.stream()
                    .filter(r -> r.recentAverageCoachStars() != null
                            && r.recentAverageCoachStars().compareTo(BigDecimal.valueOf(4)) < 0)
                    .count();
            cards.add(new BusinessDashboardView.MetricCard(
                    "review_coaches", "有评价教练", String.valueOf(reviews.size()), "名",
                    lowStarCoaches > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD,
                    lowStarCoaches > 0 ? lowStarCoaches + " 名近期评分低于 4.0" : "近期评分整体稳定"));
        }
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (cards.size() >= 4) {
                break;
            }
            if (row == null || "stale_threshold_days".equalsIgnoreCase(row.category())) {
                continue;
            }
            cards.add(DashboardAssemblerSupport.metricCardFromAggregate(row, "agg_" + cards.size()));
        }
        while (cards.size() < 3 && !facts.theoryPractice().isEmpty()) {
            cards.add(new BusinessDashboardView.MetricCard(
                    "theory_rows", "学员理论记录", String.valueOf(facts.theoryPractice().size()), "条",
                    BusinessDashboardView.TONE_INFO, "模拟考与错题本覆盖记录"));
            break;
        }

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> statusAggs = aggregates.stream()
                .filter(Objects::nonNull)
                .filter(r -> !"stale_threshold_days".equalsIgnoreCase(r.category()))
                .filter(r -> !DashboardAssemblerSupport.isRateValue(r.value()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        if (!statusAggs.isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromAggregates("报名与业务状态分布", statusAggs));
        }
        if (!loads.isEmpty()) {
            List<RoleAgentFactRows.CoachLoadRow> topLoads = loads.stream()
                    .sorted(Comparator.comparingLong(RoleAgentFactRows.CoachLoadRow::studentCount).reversed())
                    .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                    .toList();
            long maxLoad = Math.max(1L, topLoads.stream().mapToLong(RoleAgentFactRows.CoachLoadRow::studentCount).max().orElse(1L));
            List<BusinessDashboardView.ChartItem> loadItems = new ArrayList<>();
            for (RoleAgentFactRows.CoachLoadRow row : topLoads) {
                String tone = row.studentCount() >= 12 ? BusinessDashboardView.TONE_DANGER
                        : (row.studentCount() >= 8 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                loadItems.add(new BusinessDashboardView.ChartItem(
                        DashboardAssemblerSupport.safeName(row.displayName()),
                        row.studentCount(),
                        "人",
                        DashboardAssemblerSupport.ratio(row.studentCount(), maxLoad),
                        tone));
            }
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练带教负载", loadItems));
        } else if (!reviews.isEmpty()) {
            List<BusinessDashboardView.ChartItem> reviewItems = new ArrayList<>();
            for (RoleAgentFactRows.CoachReviewRow row : reviews.stream().limit(DashboardAssemblerSupport.MAX_CHART_ITEMS).toList()) {
                BigDecimal stars = row.recentAverageCoachStars() != null
                        ? row.recentAverageCoachStars() : row.averageCoachStars();
                if (stars == null) {
                    continue;
                }
                String tone = stars.compareTo(BigDecimal.valueOf(4.0)) < 0
                        ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD;
                reviewItems.add(new BusinessDashboardView.ChartItem(
                        DashboardAssemblerSupport.safeName(row.displayName()),
                        stars,
                        "分",
                        Math.min(1.0, stars.doubleValue() / 5.0),
                        tone));
            }
            if (!reviewItems.isEmpty()) {
                charts.add(new BusinessDashboardView.ChartSeries(
                        BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练评价星级", reviewItems));
            }
        }

        List<BusinessDashboardView.HighlightItem> highlights = buildSchoolHighlights(facts, response);
        boolean hasHigh = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_HIGH.equals(h.level()));
        boolean hasMedium = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(h.level()));

        BusinessDashboardView.StatusBadge badge;
        if (hasHigh) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING, "存在高优先运营预警",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "驾校运营存在高负荷或异常积压项，建议优先核查排班与报名进度"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "运营有待关注事项",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "驾校整体运行平稳，部分教练负荷或评价需重点复核"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "驾校运营整体平稳",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "当前驾校报名、带教与评价指标整体平稳，保持周期观察即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add(highlights.get(0).action());
        }
        fallbackActions.add("定期复核教练带教负载与学员报名流转记录");
        if (!reviews.isEmpty()) {
            fallbackActions.add("持续关注学员近期评价变化并做好教学质量复盘");
        }

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    public BusinessDashboardView assembleV2(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(report, "report");

        if (snapshot.isEmpty() || report.totalCoaches() == 0) {
            BusinessDashboardView.StatusBadge emptyBadge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA,
                    "暂无在职教练",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "当前驾校尚未登记在职教练，完成教练入驻与学员分配后将自动开展教学质量监测"));
            List<BusinessDashboardView.MetricCard> emptyCards = List.of(
                    new BusinessDashboardView.MetricCard("coach_total", "在职教练", "0", "名",
                            BusinessDashboardView.TONE_NEUTRAL, "暂无在职教练"),
                    new BusinessDashboardView.MetricCard("active_students", "在训学员总数", "0", "人",
                            BusinessDashboardView.TONE_NEUTRAL, "待分配学员 " + snapshot.unassignedStudentCount() + " 人"));
            List<BusinessDashboardView.ActionRoute> emptyQuick = List.of(
                    BusinessDashboardView.ActionRoute.safeOrNull("/app/users", Map.of(), "账号与教练管理"));
            return new BusinessDashboardView(
                    emptyBadge, emptyCards, List.of(), List.of(),
                    DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions,
                            List.of("先在账号与教练管理中维护本校教练并分配在训学员")),
                    emptyQuick);
        }

        int totalCoaches = report.totalCoaches();
        int alertCoaches = report.alertCoachCount();
        int highCount = report.highCount();
        int mediumCount = report.mediumCount();
        int normalCount = report.normalCount();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(5);
        cards.add(new BusinessDashboardView.MetricCard(
                "coach_total", "在职教练", String.valueOf(totalCoaches), "名",
                BusinessDashboardView.TONE_INFO, "当前驾校在岗教练总数"));
        cards.add(new BusinessDashboardView.MetricCard(
                "alert_coaches", "异常预警教练", String.valueOf(alertCoaches), "名",
                highCount > 0 ? BusinessDashboardView.TONE_DANGER
                        : (mediumCount > 0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD),
                highCount > 0 ? "高危预警 " + highCount + " 名、需留意 " + mediumCount + " 名"
                        : (mediumCount > 0 ? "需留意 " + mediumCount + " 名" : "全部教练达标良好")));
        String avgStarsVal = report.schoolAverageStars() == null
                ? "暂无" : DashboardAssemblerSupport.formatDoubleVerbatim(report.schoolAverageStars());
        String avgStarsTone = report.schoolAverageStars() == null ? BusinessDashboardView.TONE_NEUTRAL
                : (report.schoolAverageStars() >= 4.2 ? BusinessDashboardView.TONE_GOOD
                : (report.schoolAverageStars() >= 3.8 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        cards.add(new BusinessDashboardView.MetricCard(
                "school_avg_stars", "全校教练均星", avgStarsVal,
                report.schoolAverageStars() == null ? "" : "分",
                avgStarsTone,
                report.lowRatingCoachCount() > 0 ? report.lowRatingCoachCount() + " 名教练评分偏低或有差评" : "近期学员口碑整体平稳"));
        cards.add(new BusinessDashboardView.MetricCard(
                "repeat_exam_students", "同科复考学员", String.valueOf(report.totalRepeatExamStudents()), "人",
                report.totalRepeatExamStudents() > 0 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_GOOD,
                report.repeatExamCoachCount() > 0 ? "涉及 " + report.repeatExamCoachCount() + " 名教练名下学员" : "暂无同科多次复考受阻"));
        cards.add(new BusinessDashboardView.MetricCard(
                "active_students", "在训学员总数", String.valueOf(report.totalActiveStudents()), "人",
                BusinessDashboardView.TONE_INFO,
                snapshot.unassignedStudentCount() > 0
                        ? "另有 " + snapshot.unassignedStudentCount() + " 名学员待分配教练"
                        : "全校在训学员均已分配教练"));

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>(3);
        charts.add(new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_RISK_SEGMENT,
                "教练综合达标分布",
                List.of(
                        new BusinessDashboardView.ChartItem("不合格预警", highCount, "名",
                                DashboardAssemblerSupport.ratio(highCount, totalCoaches), BusinessDashboardView.TONE_DANGER),
                        new BusinessDashboardView.ChartItem("需留意", mediumCount, "名",
                                DashboardAssemblerSupport.ratio(mediumCount, totalCoaches), BusinessDashboardView.TONE_WARNING),
                        new BusinessDashboardView.ChartItem("达标良好", normalCount, "名",
                                DashboardAssemblerSupport.ratio(normalCount, totalCoaches), BusinessDashboardView.TONE_GOOD))));

        List<SchoolCoachQualityFacts.CoachPortrait> loadSorted = snapshot.coaches().stream()
                .sorted(Comparator.comparingInt(SchoolCoachQualityFacts.CoachPortrait::activeStudentCount).reversed()
                        .thenComparing(SchoolCoachQualityFacts.CoachPortrait::displayName))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        int maxActive = Math.max(1, loadSorted.stream()
                .mapToInt(SchoolCoachQualityFacts.CoachPortrait::activeStudentCount).max().orElse(1));
        List<BusinessDashboardView.ChartItem> loadItems = new ArrayList<>();
        for (SchoolCoachQualityFacts.CoachPortrait c : loadSorted) {
            int active = c.activeStudentCount();
            String tone = active >= 18 ? BusinessDashboardView.TONE_DANGER
                    : (active >= 12 || active <= 2 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
            loadItems.add(new BusinessDashboardView.ChartItem(
                    c.displayName(), active, "人", DashboardAssemblerSupport.ratio(active, maxActive), tone));
        }
        if (!loadItems.isEmpty()) {
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练在训学员数量分布", loadItems));
        }

        List<SchoolCoachQualityFacts.CoachPortrait> ratedCoaches = snapshot.coaches().stream()
                .filter(c -> c.reviewCount() > 0 && c.effectiveStars() != null)
                .sorted(Comparator.comparingDouble(c -> c.effectiveStars()))
                .limit(DashboardAssemblerSupport.MAX_CHART_ITEMS)
                .toList();
        if (!ratedCoaches.isEmpty()) {
            List<BusinessDashboardView.ChartItem> starItems = new ArrayList<>();
            for (SchoolCoachQualityFacts.CoachPortrait c : ratedCoaches) {
                double stars = c.effectiveStars();
                String tone = stars < 3.5 ? BusinessDashboardView.TONE_DANGER
                        : (stars < 4.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD);
                starItems.add(new BusinessDashboardView.ChartItem(
                        c.displayName(), BigDecimal.valueOf(stars).setScale(1, RoundingMode.HALF_UP),
                        "分", Math.min(1.0, stars / 5.0), tone));
            }
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练学员评价星级排行", starItems));
        }

        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        for (SchoolCoachMonitorEngine.CoachFinding f : report.findings()) {
            if (highlights.size() >= DashboardAssemblerSupport.MAX_HIGHLIGHTS) {
                break;
            }
            SchoolCoachQualityFacts.CoachPortrait c = f.coach();
            String level = f.highestSeverity();
            String levelLabel = DashboardAssemblerSupport.highlightLabel(level, "重点预警", "需留意", "达标良好");
            BusinessDashboardView.ActionRoute actionRoute;
            if (SchoolCoachMonitorEngine.RULE_STUDENT_REPEAT_EXAM.equals(f.primaryRuleCode())) {
                actionRoute = BusinessDashboardView.ActionRoute.safeOrNull("/app/exam-reg", Map.of(), "查看考场报考");
            } else if (SchoolCoachMonitorEngine.RULE_INACTIVE_TRAINING.equals(f.primaryRuleCode())) {
                actionRoute = BusinessDashboardView.ActionRoute.safeOrNull("/app/trainings", Map.of(), "查看培训签到");
            } else {
                actionRoute = BusinessDashboardView.ActionRoute.safeOrNull("/app/users", Map.of(), "管理教练档案");
            }
            BusinessDashboardView.RemindTarget remindTarget = f.isUnqualified()
                    ? BusinessDashboardView.RemindTarget.safeOrNull(
                            "COACH", c.coachId(), c.displayName(),
                            f.primaryRuleCode(), f.defaultReminderTitle(), f.defaultReminderContent())
                    : null;
            highlights.add(new BusinessDashboardView.HighlightItem(
                    c.displayName(),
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
                    highCount + " 名教练触发重点预警",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名在职教练中有 " + highCount + " 名高风险预警（共 " + alertCoaches
                                    + " 名需督导），建议优先开展整改提醒"));
        } else if (mediumCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    mediumCount + " 名教练指标待关注",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名教练整体平稳，其中 " + mediumCount + " 名在评价、生源或带教节奏上需重点留意"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "全校带教与运营平稳",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名在职教练评价、学员负荷与学员考试进度均表现良好"));
        }

        List<BusinessDashboardView.ActionRoute> quickActions = List.of(
                BusinessDashboardView.ActionRoute.safeOrNull("/app/exam-reg", Map.of(), "考场报考"),
                BusinessDashboardView.ActionRoute.safeOrNull("/app/trainings", Map.of(), "培训签到"),
                BusinessDashboardView.ActionRoute.safeOrNull("/app/users", Map.of(), "账号与教练管理"));

        List<String> fallbackActions = new ArrayList<>();
        if (!report.findings().isEmpty() && report.findings().get(0).isUnqualified()) {
            SchoolCoachMonitorEngine.CoachFinding top = report.findings().get(0);
            fallbackActions.add("优先督导「" + top.coach().displayName() + "」：" + top.recommendedAction());
        }
        if (report.repeatExamCoachCount() > 0) {
            fallbackActions.add("复核 " + report.repeatExamCoachCount() + " 名教练名下同科复考学员的培训与报考把关");
        }
        if (report.lowRatingCoachCount() > 0) {
            fallbackActions.add("针对 " + report.lowRatingCoachCount() + " 名低星预警教练开展教学沟通复盘与整改跟进");
        }
        if (fallbackActions.isEmpty()) {
            fallbackActions.add("保持周期巡检教练评价、在训人数与学员实考通过率变化");
        }

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, fallbackActions),
                quickActions);
    }

    private List<BusinessDashboardView.HighlightItem> buildSchoolHighlights(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response) {
        List<DashboardAssemblerSupport.RankedHighlight> ranked = new ArrayList<>();
        int seq = 0;

        for (RoleAgentFactRows.CoachLoadRow row : facts.coachLoads()) {
            String level = (row.studentCount() >= 12 || row.upcomingAppointmentCount() >= 12)
                    ? BusinessDashboardView.HIGHLIGHT_HIGH
                    : (row.studentCount() >= 8 || row.upcomingAppointmentCount() >= 8
                    ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW);
            String name = DashboardAssemblerSupport.safeName(row.displayName());
            ranked.add(new DashboardAssemblerSupport.RankedHighlight(
                    seq++, level, new BusinessDashboardView.HighlightItem(
                    name, level, DashboardAssemblerSupport.highlightLabel(level, "高负荷", "需关注", "负荷平稳"),
                    "带教学员 " + row.studentCount() + " 名，待办预约 " + row.upcomingAppointmentCount() + " 项",
                    "复核「" + name + "」排班与学员负荷记录")));
        }

        for (RoleAgentFactRows.CoachReviewRow row : facts.coachReviews()) {
            BigDecimal stars = row.recentAverageCoachStars() != null
                    ? row.recentAverageCoachStars() : row.averageCoachStars();
            if (stars != null && stars.compareTo(BigDecimal.valueOf(4.0)) < 0) {
                String name = DashboardAssemblerSupport.safeName(row.displayName());
                ranked.add(new DashboardAssemblerSupport.RankedHighlight(
                        seq++, BusinessDashboardView.HIGHLIGHT_MEDIUM,
                        new BusinessDashboardView.HighlightItem(
                                name, BusinessDashboardView.HIGHLIGHT_MEDIUM, "评价待提升",
                                "近期评分 " + stars.stripTrailingZeros().toPlainString() + " 分（累计 " + row.reviewCount() + " 条）",
                                "复核「" + name + "」近期评价反馈并开展教学复盘")));
            }
        }

        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            if (row == null || row.count() <= 0 || "stale_threshold_days".equalsIgnoreCase(row.category())) {
                continue;
            }
            String level = DashboardAssemblerSupport.classifyAggregateSeverity(row);
            if (!BusinessDashboardView.HIGHLIGHT_LOW.equals(level)) {
                String title = DashboardAssemblerSupport.aggregateDisplayName(row);
                ranked.add(new DashboardAssemblerSupport.RankedHighlight(
                        seq++, level, new BusinessDashboardView.HighlightItem(
                        title, level, DashboardAssemblerSupport.highlightLabel(level, "重点处理", "需关注", "常规跟进"),
                        "当前统计 " + row.count() + " 条",
                        "人工复核「" + title + "」记录与处理进度")));
            }
        }

        if (ranked.isEmpty() && response != null && response.priorities() != null) {
            for (RoleAgentPriority p : response.priorities()) {
                if (p == null) {
                    continue;
                }
                String reason = p.evidence() == null || p.evidence().isEmpty() ? "常规跟进事项" : p.evidence().get(0);
                ranked.add(new DashboardAssemblerSupport.RankedHighlight(
                        seq++, p.priority(), new BusinessDashboardView.HighlightItem(
                        p.displayName(), p.priority(),
                        DashboardAssemblerSupport.highlightLabel(p.priority(), "重点处理", "需关注", "常规跟进"),
                        reason, p.recommendation())));
            }
        }

        return DashboardAssemblerSupport.sortAndLimitHighlights(ranked);
    }
}
