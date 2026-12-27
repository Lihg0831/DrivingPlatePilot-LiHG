package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 全四角色确定性 {@link FactCatalog} 构建器集合（AC-FG-01 / AC-FG-02）。
 *
 * <p>将各角色真实服务端事实与监测引擎结论转换为统一、纯中文、无英文表名与无 {@code Map.toString()} 倾倒的
 * {@code F1..Fn} 权威目录。</p>
 */
public final class FactCatalogBuilders {

    private static final Set<String> STUDENT_SAFE_CONSTANTS = Set.of("90", "95", "100", "45", "2");
    private static final Set<String> COACH_SAFE_CONSTANTS = Set.of("7", "14", "30", "85", "90", "100");
    private static final Set<String> SCHOOL_SAFE_CONSTANTS = Set.of("3.5", "4", "12", "14", "18", "30", "40", "90", "100");
    private static final Set<String> ADMIN_SAFE_CONSTANTS = Set.of("7", "14", "30", "60", "90");

    private FactCatalogBuilders() {
    }

    // ------------------------------------------------------------------
    // 1. ADMIN
    // ------------------------------------------------------------------

    public static FactCatalog forAdmin(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle bundle,
            AdminGovernanceReport report,
            String focus) {
        List<FactEntry> entries = new ArrayList<>();
        Set<String> seenLabels = new LinkedHashSet<>();

        // 1) High & Medium risk findings first
        if (report != null) {
            for (AdminGovernanceReport.AdminFinding f : report.findings()) {
                if (BusinessDashboardView.HIGHLIGHT_HIGH.equals(f.severity())
                        || BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(f.severity())) {
                    if (seenLabels.add(f.title())) {
                        entries.add(new FactEntry("", f.domain(), null, f.title(), f.metricText(),
                                f.severity(), f.reason()));
                    }
                }
            }
            // 2) Derived authoritative totals & rates (appointment_total, cancel_rate, exam_total, user_total, ...)
            for (AdminGovernanceReport.DerivedMetric dm : report.derivedMetrics()) {
                if (seenLabels.add(dm.label())) {
                    entries.add(new FactEntry("", dm.domain(), null, dm.label(),
                            dm.formattedValueWithUnit(), dm.severity(), "服务端实时派生统计"));
                }
            }
        }

        // 3) Remaining raw aggregate facts with clean Chinese display labels
        List<RoleAgentFactRows.AggregateRow> aggRows = (bundle == null || bundle.aggregates() == null)
                ? List.of() : bundle.aggregates();
        for (RoleAgentFactRows.AggregateRow row : aggRows) {
            if (row == null) {
                continue;
            }
            String cat = row.category() == null ? "" : row.category().trim().toLowerCase(Locale.ROOT);
            if ("stale_threshold_days".equals(cat)) {
                continue;
            }
            boolean isRate = AggregateLabelCatalog.isRateValue(row.value());
            String label = isRate
                    ? AggregateLabelCatalog.displayCategory(cat)
                    : AdminGovernanceMonitorEngine.distinctTitle(cat, row);
            if (!seenLabels.add(label)) {
                continue;
            }
            String metric = isRate
                    ? row.value().trim()
                    : row.count() + " " + AggregateLabelCatalog.unitForCategory(cat);
            String sev = AdminGovernanceMonitorEngine.classifySeverity(
                    cat, row.value() == null ? "" : row.value().trim().toUpperCase(Locale.ROOT), row.count());
            entries.add(new FactEntry("", AdminGovernanceMonitorEngine.domainOf(cat), null,
                    label, metric, sev, ""));
        }

        Set<String> extraNumbers = new LinkedHashSet<>(ADMIN_SAFE_CONSTANTS);
        if (report != null && report.staleThresholdDays() != null) {
            extraNumbers.add(String.valueOf(report.staleThresholdDays()));
        }
        FactCatalog.extractNumbersInto(focus, extraNumbers);

        return FactCatalog.of(
                "ADMIN",
                report == null ? "平台运营总览" : report.analysisLabel(),
                report == null ? 90 : report.periodDays(),
                bundle == null ? null : bundle.dataAsOf(),
                entries,
                Set.of(),
                extraNumbers);
    }

    // ------------------------------------------------------------------
    // 2. STUDENT v2
    // ------------------------------------------------------------------

    public static FactCatalog forStudent(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal,
            ConditionalKnowledgeSearchNode.Result rag) {
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        List<FactEntry> entries = new ArrayList<>();
        Set<String> knownEntities = new LinkedHashSet<>();

        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        StudentProfileTool.Result profile = snapshot.profile();
        StudentQuestionActionTool.Result actions = snapshot.questionActions();
        StudentProgressContextTool.Result progress = snapshot.progressContext();

        if (profile != null && !profile.displayName().isBlank()) {
            knownEntities.add(profile.displayName().trim());
        }

        // Core readiness & mock stats
        String readinessSev = switch (diagnostic.readinessLevel()) {
            case NEEDS_FOUNDATION -> BusinessDashboardView.HIGHLIGHT_HIGH;
            case CONSOLIDATING -> BusinessDashboardView.HIGHLIGHT_MEDIUM;
            default -> "INFO";
        };
        if (stats.hasHistory()) {
            StringBuilder metric = new StringBuilder();
            metric.append("累计模拟 ").append(stats.examCount()).append(" 次，平均分 ")
                    .append(formatNum(stats.averageScore())).append(" 分，通过率 ")
                    .append(formatNum(stats.passRate())).append("%");
            if (stats.latestScore() != null) {
                metric.append("，最近一次 ").append(stats.latestScore()).append(" 分");
            }
            entries.add(new FactEntry("", "模考成绩", null,
                    subjectLabel + "备考就绪度（" + diagnostic.readinessLevel().label() + "）",
                    metric.toString(), readinessSev,
                    stats.trend() != null && !stats.trend().isBlank() ? "成绩趋势：" + stats.trend() : ""));
        } else {
            entries.add(new FactEntry("", "模考成绩", null,
                    subjectLabel + "模拟考试记录", "0 次（暂无历史模考）", "INFO", "建议先完成首次全真模拟建立基线"));
        }

        // Pace & exam countdown
        if (diagnostic.averageSecondsPerQuestion() != null) {
            entries.add(new FactEntry("", "答题节奏", null,
                    "答题节奏（" + diagnostic.paceDiagnosis().label() + "）",
                    "平均每题 " + diagnostic.averageSecondsPerQuestion() + " 秒",
                    "INFO",
                    diagnostic.fullExamAverageDurationMinutes() != null
                            ? "大套模拟均时 " + diagnostic.fullExamAverageDurationMinutes() + " 分钟" : ""));
        }
        if (diagnostic.daysToExam() != null) {
            String timeSev = diagnostic.daysToExam() <= 7
                    ? BusinessDashboardView.HIGHLIGHT_HIGH
                    : (diagnostic.daysToExam() <= 14 ? BusinessDashboardView.HIGHLIGHT_MEDIUM : "INFO");
            entries.add(new FactEntry("", "考期进度", null,
                    "距目标考期倒计时", diagnostic.daysToExam() + " 天（" + diagnostic.timePressure().label() + "）",
                    timeSev, diagnostic.effectiveExamDate() != null ? "目标日期 " + diagnostic.effectiveExamDate() : ""));
        }

        // Wrong book summary & high-risk overlap chapters
        if (wrongBook != null && wrongBook.questionCount() > 0) {
            entries.add(new FactEntry("", "错题汇总", null,
                    "错题本积压情况",
                    "去重 " + wrongBook.questionCount() + " 题，累计错答 " + wrongBook.totalWrongTimes()
                            + " 次，顽固错题 " + wrongBook.stubbornQuestionCount() + " 题",
                    wrongBook.stubbornQuestionCount() >= 5 || wrongBook.questionCount() >= 15
                            ? BusinessDashboardView.HIGHLIGHT_HIGH : BusinessDashboardView.HIGHLIGHT_MEDIUM,
                    "错两次及以上记为顽固错题"));
            Set<String> overlapSet = new LinkedHashSet<>(diagnostic.highRiskOverlapChapters());
            List<Map.Entry<String, Integer>> sortedChapters = wrongBook.chapterCounts().entrySet().stream()
                    .filter(e -> e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null)
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .limit(6)
                    .toList();
            for (Map.Entry<String, Integer> ch : sortedChapters) {
                knownEntities.add(ch.getKey());
                boolean overlap = overlapSet.contains(ch.getKey());
                Integer stubborn = wrongBook.stubbornChapterCounts().get(ch.getKey());
                String sev = overlap || ch.getValue() >= 8
                        ? BusinessDashboardView.HIGHLIGHT_HIGH : BusinessDashboardView.HIGHLIGHT_MEDIUM;
                String hint = overlap ? "高危交集（既高频出错又自标重点/收藏）"
                        : (stubborn != null && stubborn > 0 ? "含顽固错题 " + stubborn + " 题" : "");
                entries.add(new FactEntry("", "薄弱章节", ch.getKey(), "错题集中章节",
                        ch.getValue() + " 道错题", sev, hint));
            }
            if (!wrongBook.typeCounts().isEmpty()) {
                List<String> typeParts = new ArrayList<>();
                wrongBook.typeCounts().entrySet().stream()
                        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .limit(4)
                        .forEach(t -> typeParts.add(t.getKey() + " " + t.getValue() + " 题"));
                entries.add(new FactEntry("", "题型分布", null, "错题题型分布",
                        String.join("、", typeParts), "INFO", ""));
            }
        }

        // Question actions & practical progress
        if (actions != null && (actions.favoriteCount() > 0 || actions.markedCount() > 0)) {
            entries.add(new FactEntry("", "主动学习", null, "收藏与重点标记",
                    "收藏 " + actions.favoriteCount() + " 题，自标重点 " + actions.markedCount() + " 题",
                    "INFO", ""));
        }
        if (progress != null && (progress.upcomingAppointmentCount() > 0 || progress.recentTrainingCount() > 0)) {
            entries.add(new FactEntry("", "实操进度", null, "练车预约与培训",
                    "待赴预约 " + progress.upcomingAppointmentCount() + " 次，近期培训 "
                            + progress.recentTrainingCount() + " 次（" + formatDecimal(progress.recentTrainingHours()) + " 学时）",
                    "INFO", ""));
        }

        // Plan budget (authoritative numbers for scheduling)
        entries.add(new FactEntry("", "计划预算", null, "每日量化备考预算",
                "每日 " + budget.dailyMinutes() + " 分钟 / " + budget.dailyTotalQuestions() + " 题（错题复练 "
                        + budget.dailyWrongReviewQuota() + " 题 + 专项练习 " + budget.dailyTargetedPracticeQuota()
                        + " 题），每周模拟 " + budget.mockExamsPerWeek() + " 次",
                "INFO",
                "达标线 " + budget.targetPassScore() + " 分及格 / " + budget.targetSafeScore() + " 分稳妥"));

        Set<String> extraNumbers = new LinkedHashSet<>(STUDENT_SAFE_CONSTANTS);
        extraNumbers.addAll(diagnostic.diagnosticTimingNumbers());
        extraNumbers.addAll(budget.allowedBudgetNumbers());
        FactCatalog.extractNumbersInto(sanitizedGoal, extraNumbers);
        if (rag != null && rag.snippets() != null) {
            rag.snippets().forEach(s -> FactCatalog.extractNumbersInto(s, extraNumbers));
        }

        return FactCatalog.of("STUDENT", subjectLabel + "备考建议", 365,
                snapshot.factCutoffAt(), entries, knownEntities, extraNumbers);
    }

    // ------------------------------------------------------------------
    // 3. COACH v2
    // ------------------------------------------------------------------

    public static FactCatalog forCoach(
            RoleAgentAnalysisType analysisType,
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            String focus,
            ConditionalKnowledgeSearchNode.Result rag) {
        List<FactEntry> entries = new ArrayList<>();
        Set<String> knownEntities = new LinkedHashSet<>();

        // Roster summary
        entries.add(new FactEntry("", "整体画像", null, "名下在册学员分布",
                "共 " + report.totalStudents() + " 人（高风险 " + report.highCount()
                        + " 人、需留意 " + report.mediumCount() + " 人、良好 " + report.normalCount() + " 人）",
                report.highCount() > 0 ? BusinessDashboardView.HIGHLIGHT_HIGH : "INFO",
                "模考未达标 " + report.mockUnqualifiedCount() + " 人、复考受阻 "
                        + report.repeatExamBlockedCount() + " 人、停滞 " + report.stalledCount() + " 人"));

        // Per-student facts (findings are already severity-sorted by CoachStudentMonitorEngine)
        for (CoachStudentMonitorEngine.StudentFinding f : report.findings()) {
            CoachStudentDetailFacts.StudentPortrait p = f.student();
            knownEntities.add(p.displayName());
            StringBuilder metric = new StringBuilder();
            metric.append(p.stageLabel());
            if (p.subject1Mock().hasHistory()) {
                metric.append("，科一模拟 ").append(p.subject1Mock().attempts()).append(" 次");
                if (p.subject1Mock().averageScore() != null) {
                    metric.append("/均分 ").append(formatNum(p.subject1Mock().averageScore())).append(" 分");
                }
            }
            if (p.subject4Mock().hasHistory()) {
                metric.append("，科四模拟 ").append(p.subject4Mock().attempts()).append(" 次");
                if (p.subject4Mock().averageScore() != null) {
                    metric.append("/均分 ").append(formatNum(p.subject4Mock().averageScore())).append(" 分");
                }
            }
            for (CoachStudentDetailFacts.SubjectRealExamStats ex : p.realExams()) {
                metric.append("，").append(ex.subjectLabel()).append("实考 ").append(ex.attempts())
                        .append(" 次（未通过 ").append(ex.failCount()).append(" 次）");
            }
            if (p.recent14dTrainingCount() > 0) {
                metric.append("，近14天培训 ").append(p.recent14dTrainingCount()).append(" 次/")
                        .append(formatNum(p.recent14dTrainingHours())).append(" 学时");
            }
            if (p.daysSinceLastActivity() != null && p.daysSinceLastActivity() >= 7) {
                metric.append("，停滞 ").append(p.daysSinceLastActivity()).append(" 天");
            }
            entries.add(new FactEntry("", "学员诊断", p.displayName(),
                    f.isUnqualified() ? "重点关注学员" : "常规进展学员",
                    metric.toString(),
                    f.highestSeverity(),
                    f.isUnqualified() ? f.combinedReason() : "当前进展平稳"));
        }

        Set<String> extraNumbers = new LinkedHashSet<>(COACH_SAFE_CONSTANTS);
        FactCatalog.extractNumbersInto(focus, extraNumbers);
        if (rag != null && rag.snippets() != null) {
            rag.snippets().forEach(s -> FactCatalog.extractNumbersInto(s, extraNumbers));
        }

        String label = analysisType == null ? "学员风险盘点" : analysisType.title();
        return FactCatalog.of("COACH", label, snapshot.periodDays(),
                snapshot.dataAsOf(), entries, knownEntities, extraNumbers);
    }

    // ------------------------------------------------------------------
    // 4. SCHOOL v2
    // ------------------------------------------------------------------

    public static FactCatalog forSchool(
            RoleAgentAnalysisType analysisType,
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            String focus) {
        List<FactEntry> entries = new ArrayList<>();
        Set<String> knownEntities = new LinkedHashSet<>();

        String avgStars = report.schoolAverageStars() == null
                ? "暂无评价"
                : formatStars(report.schoolAverageStars()) + " 星";
        entries.add(new FactEntry("", "本校总览", null, "师资与在训规模",
                "在职教练 " + report.totalCoaches() + " 名（高风险 " + report.highCount()
                        + " 名、需留意 " + report.mediumCount() + " 名），在训学员 "
                        + report.totalActiveStudents() + " 人（待分配 " + snapshot.unassignedStudentCount()
                        + " 人），全校均星 " + avgStars,
                report.highCount() > 0 ? BusinessDashboardView.HIGHLIGHT_HIGH : "INFO",
                "同科复考受阻学员 " + report.totalRepeatExamStudents() + " 人（涉及 "
                        + report.repeatExamCoachCount() + " 名教练）"));

        for (SchoolCoachMonitorEngine.CoachFinding f : report.findings()) {
            SchoolCoachQualityFacts.CoachPortrait c = f.coach();
            knownEntities.add(c.displayName());
            StringBuilder metric = new StringBuilder();
            metric.append("在训 ").append(c.activeStudentCount()).append(" 人");
            if (c.stalledStudentCount() > 0) {
                metric.append("（停滞 ").append(c.stalledStudentCount()).append(" 人）");
            }
            if (c.reviewCount() > 0 && c.effectiveStars() != null) {
                metric.append("，均星 ").append(formatStars(c.effectiveStars())).append(" 星（")
                        .append(c.reviewCount()).append(" 条评价/差评 ").append(c.lowStarReviewCount()).append(" 条）");
            }
            if (c.repeatExamStudentCount() > 0) {
                metric.append("，同科复考 ").append(c.repeatExamStudentCount()).append(" 人");
            }
            if (c.realExamPassRate() != null) {
                metric.append("，实考通过率 ").append(formatNum(c.realExamPassRate())).append("%");
            }
            metric.append("，近14天培训 ").append(c.recent14dTrainingCount()).append(" 次");

            StringBuilder hint = new StringBuilder();
            if (f.isUnqualified()) {
                hint.append(f.combinedReason());
            } else {
                hint.append("各项指标达标良好");
            }
            if (!c.recentLowStarSnippets().isEmpty()) {
                hint.append("；低星反馈：").append(String.join(" / ", c.recentLowStarSnippets()));
            }
            entries.add(new FactEntry("", "教练质量", c.displayName(),
                    f.isUnqualified() ? "预警教练" : "达标教练",
                    metric.toString(),
                    f.highestSeverity(),
                    hint.toString()));
        }

        Set<String> extraNumbers = new LinkedHashSet<>(SCHOOL_SAFE_CONSTANTS);
        FactCatalog.extractNumbersInto(focus, extraNumbers);

        String label = analysisType == null ? "运营健康盘点" : analysisType.title();
        return FactCatalog.of("SCHOOL", label, snapshot.periodDays(),
                snapshot.dataAsOf(), entries, knownEntities, extraNumbers);
    }

    private static String formatNum(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        BigDecimal bd = BigDecimal.valueOf(value)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.toPlainString();
    }

    private static String formatStars(double stars) {
        if (!Double.isFinite(stars)) {
            return "0.0";
        }
        return BigDecimal.valueOf(stars).setScale(1, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatDecimal(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        BigDecimal bd = value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.toPlainString();
    }
}
