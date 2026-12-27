package com.jiakao.ydt.agent.dashboard;

import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.assembly.RolePresentationProfile;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * SPEC-04 FR-04-10 / §13.3 / AC-04-12：服务端确定性业务看板装配器。
 *
 * <p>严格保证：</p>
 * <ul>
 *   <li>{@code metricCards} 与 {@code chartSeries} 中的全部数字 100% 逐字来源于服务端事实，绝不由模型计算或编造；</li>
 *   <li>管理员（{@code ADMIN_GOVERNANCE}）严格只消费聚合行（{@code facts.aggregates()}），零个人 PII；</li>
 *   <li>无数据（{@code NO_DATA}）与部分降级均产出清晰、通俗、非空的中文看板。</li>
 * </ul>
 */
@Component
public class BusinessDashboardAssembler {

    private static final int MAX_CHART_ITEMS = 6;
    private static final int MAX_HIGHLIGHTS = 8;

    private static final Map<String, Integer> LEVEL_RANK = Map.of(
            BusinessDashboardView.HIGHLIGHT_HIGH, 0,
            BusinessDashboardView.HIGHLIGHT_MEDIUM, 1,
            BusinessDashboardView.HIGHLIGHT_LOW, 2);

    private static final Set<String> DATA_QUALITY_CATEGORIES = Set.of(
            "student_without_school", "student_without_coach",
            "stale_enrollment", "stale_enrollment_total", "rag_index_status");

    private static final Set<String> AI_GOV_CATEGORIES = Set.of(
            "ai_request_status", "ai_degraded",
            "ai_request_total", "ai_failure_total", "ai_degraded_total");

    // ------------------------------------------------------------------
    // STUDENT dashboard
    // ------------------------------------------------------------------

    public BusinessDashboardView assembleStudent(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(snapshot, "snapshot");
        return assembleStudent(
                snapshot.examStats(),
                snapshot.wrongBook(),
                snapshot.degraded(),
                subject,
                verifiedHeadline,
                verifiedPlainActions);
    }

    public BusinessDashboardView assembleStudent(
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            boolean degraded,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        boolean hasHistory = examStats != null && examStats.hasHistory();
        int examCount = examStats == null ? 0 : examStats.examCount();
        int wrongCount = wrongBook == null ? 0 : wrongBook.questionCount();
        int totalWrongTimes = wrongBook == null ? 0 : wrongBook.totalWrongTimes();
        boolean noData = FactGate.hasNoUsableFacts(examStats, wrongBook);
        String subjectName = subject == 4 ? "科目四" : "科目一";

        // 1. 4 verbatim metric cards
        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        String trendHint = hasHistory
                ? (examStats.trend() != null && !examStats.trend().isBlank() && !"数据不足".equals(examStats.trend())
                ? "近期趋势：" + examStats.trend() : "模拟考试统计")
                : "暂无模拟考试记录";
        cards.add(new BusinessDashboardView.MetricCard(
                "exam_count", "模拟次数", String.valueOf(examCount), "次",
                hasHistory ? BusinessDashboardView.TONE_INFO : BusinessDashboardView.TONE_NEUTRAL,
                trendHint));

        String avgVal = hasHistory ? formatDoubleVerbatim(examStats.averageScore()) : "暂无";
        String avgTone = !hasHistory ? BusinessDashboardView.TONE_NEUTRAL
                : (examStats.averageScore() >= 90.0 ? BusinessDashboardView.TONE_GOOD
                : (examStats.averageScore() >= 80.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        String avgHint = !hasHistory ? "完成模拟考后展示"
                : (examStats.latestScore() != null ? "最近一次 " + examStats.latestScore() + " 分" : "及格线 90 分");
        cards.add(new BusinessDashboardView.MetricCard(
                "average_score", "平均分", avgVal, hasHistory ? "分" : "", avgTone, avgHint));

        String passVal = hasHistory ? formatDoubleVerbatim(examStats.passRate()) : "暂无";
        String passTone = !hasHistory ? BusinessDashboardView.TONE_NEUTRAL
                : (examStats.passRate() >= 80.0 ? BusinessDashboardView.TONE_GOOD
                : (examStats.passRate() >= 60.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        cards.add(new BusinessDashboardView.MetricCard(
                "pass_rate", "通过率", passVal, hasHistory ? "%" : "", passTone,
                hasHistory ? "模拟考试及格比例" : "完成模拟考后展示"));

        String wrongTone = wrongBook == null ? BusinessDashboardView.TONE_NEUTRAL
                : (wrongCount == 0 ? BusinessDashboardView.TONE_GOOD
                : (wrongCount >= 15 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_WARNING));
        String wrongHint = wrongBook == null ? "错题本暂未读取"
                : (wrongCount == 0 ? "当前无积压错题" : "累计错答 " + totalWrongTimes + " 次");
        cards.add(new BusinessDashboardView.MetricCard(
                "wrong_count", "错题数", String.valueOf(wrongCount), "题", wrongTone, wrongHint));

        // 2. Charts (strictly verbatim counts)
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            charts.add(horizontalBarFromCountMap("薄弱章节错题分布", wrongBook.chapterCounts(), "题"));
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            charts.add(horizontalBarFromCountMap("错题题型分布", wrongBook.typeCounts(), "题"));
        }

        // 3. Highlights (deterministic descending order by count, then chapter name)
        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            int added = 0;
            for (Map.Entry<String, Integer> entry : sortedCountEntries(wrongBook.chapterCounts())) {
                int count = entry.getValue();
                String level = count >= 10 ? BusinessDashboardView.HIGHLIGHT_HIGH
                        : (count >= 4 ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW);
                String levelLabel = highlightLabel(level, "重点攻克", "优先巩固", "日常复习");
                highlights.add(new BusinessDashboardView.HighlightItem(
                        entry.getKey(), level, levelLabel,
                        "错题本累计 " + count + " 道错题",
                        "优先复练「" + entry.getKey() + "」错题并核对错因"));
                if (++added >= 5) {
                    break;
                }
            }
        } else if (examStats != null && !examStats.weakChapters().isEmpty()) {
            for (String chapter : examStats.weakChapters().stream().limit(4).toList()) {
                highlights.add(new BusinessDashboardView.HighlightItem(
                        chapter, BusinessDashboardView.HIGHLIGHT_MEDIUM, "优先巩固",
                        "模拟考试中出现错题的薄弱章节",
                        "专项复习「" + chapter + "」核心考点并复练"));
            }
        }

        // 4. Status badge
        BusinessDashboardView.StatusBadge badge;
        if (noData) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA,
                    "暂无练习记录",
                    pickHeadline(verifiedHeadline,
                            subjectName + "暂无模拟考试与错题记录，建议先完成一次全真模拟了解薄弱项"));
        } else if (hasHistory && (examStats.averageScore() < 80.0 || examStats.passRate() < 60.0)) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    "需要重点补强",
                    pickHeadline(verifiedHeadline,
                            subjectName + "模拟平均分" + avgVal + "分、通过率" + passVal + "%，建议先攻克薄弱章节错题"));
        } else if ((hasHistory && examStats.averageScore() < 90.0) || wrongCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "需要巩固薄弱项",
                    pickHeadline(verifiedHeadline,
                            subjectName + (hasHistory ? "模拟平均分" + avgVal + "分，" : "")
                                    + "建议按错题集中度逐章复练巩固"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "备考状态良好",
                    pickHeadline(verifiedHeadline,
                            subjectName + "模拟成绩稳定达标，保持常规复习节奏即可"));
        }

        // 5. Plain actions (<= 3, padded from deterministic fallback for student checklist consistency)
        List<String> actions = resolveStudentPlainActions(verifiedPlainActions,
                deterministicStudentActions(subjectName, noData, examStats, wrongBook, degraded));

        return new BusinessDashboardView(badge, cards, charts, highlights, actions);
    }

    /**
     * 学员端 v2 个性化看板装配器（保留 {@link #assembleStudent} v1 行为逐字节不变）。
     *
     * <p>全部指标卡与图表数值 100% 来源于服务端事实与服务端 {@link StudentPlanBudget}，
     * 所有跳转路由均经 {@link BusinessDashboardView.ActionRoute#safeOrNull} 严格白名单过滤。</p>
     */
    public BusinessDashboardView assembleStudentV2(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(diagnostic, "diagnostic");
        Objects.requireNonNull(budget, "budget");

        MockExamStatsTool.Stats examStats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        StudentProfileTool.Result profile = snapshot.profile();
        StudentQuestionActionTool.Result questionActions = snapshot.questionActions();
        StudentProgressContextTool.Result progressContext = snapshot.progressContext();

        boolean hasHistory = examStats != null && examStats.hasHistory();
        int examCount = examStats == null ? 0 : examStats.examCount();
        int wrongCount = wrongBook == null ? 0 : wrongBook.questionCount();
        int stubbornCount = diagnostic.stubbornWrongCount();
        int markedCount = questionActions == null ? 0 : questionActions.markedCount();
        int favoriteCount = questionActions == null ? 0 : questionActions.favoriteCount();
        Integer daysToExam = diagnostic.daysToExam() != null ? diagnostic.daysToExam() : budget.daysToExam();
        String subjectName = subject == 4 ? "科目四" : "科目一";
        String avgVal = hasHistory ? formatDoubleVerbatim(examStats.averageScore()) : "暂无";
        String passVal = hasHistory ? formatDoubleVerbatim(examStats.passRate()) : "暂无";

        // 1. 5 deterministic metric cards
        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(5);
        StudentDiagnosticSummary.ReadinessLevel readiness = diagnostic.readinessLevel();
        String readinessTone = switch (readiness) {
            case EXAM_READY -> BusinessDashboardView.TONE_GOOD;
            case CONSOLIDATING -> BusinessDashboardView.TONE_WARNING;
            case NEEDS_FOUNDATION -> BusinessDashboardView.TONE_DANGER;
            case NOT_STARTED -> BusinessDashboardView.TONE_NEUTRAL;
        };
        String readinessHint = buildReadinessHint(hasHistory, examStats, profile, subjectName);
        cards.add(new BusinessDashboardView.MetricCard(
                "readiness", "备考就绪度", readiness.label(), "", readinessTone, readinessHint));

        String avgTone = !hasHistory ? BusinessDashboardView.TONE_NEUTRAL
                : (examStats.averageScore() >= 90.0 ? BusinessDashboardView.TONE_GOOD
                : (examStats.averageScore() >= 80.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        String avgHint = buildAverageScoreHint(hasHistory, examStats, diagnostic);
        cards.add(new BusinessDashboardView.MetricCard(
                "average_score", "模拟平均分", avgVal, hasHistory ? "分" : "", avgTone, avgHint));

        String passTone = !hasHistory ? BusinessDashboardView.TONE_NEUTRAL
                : (examStats.passRate() >= 80.0 ? BusinessDashboardView.TONE_GOOD
                : (examStats.passRate() >= 60.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        cards.add(new BusinessDashboardView.MetricCard(
                "pass_rate", "模拟通过率", passVal, hasHistory ? "%" : "", passTone,
                hasHistory ? "累计模拟 " + examCount + " 次" : "完成模拟考后展示"));

        String wrongTone = wrongBook == null ? BusinessDashboardView.TONE_NEUTRAL
                : (wrongCount == 0 ? BusinessDashboardView.TONE_GOOD
                : (wrongCount >= 15 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_WARNING));
        String wrongHint = buildWrongCountHint(wrongBook, wrongCount, stubbornCount, markedCount, favoriteCount);
        cards.add(new BusinessDashboardView.MetricCard(
                "wrong_count", "积压错题", String.valueOf(wrongCount), "题", wrongTone, wrongHint));

        String dailyHint = "约 " + budget.dailyMinutes() + " 分钟"
                + (daysToExam != null
                ? " · 距考 " + daysToExam + " 天"
                : " · 错题 " + budget.dailyWrongReviewQuota() + " + 专项 " + budget.dailyTargetedPracticeQuota());
        cards.add(new BusinessDashboardView.MetricCard(
                "daily_plan", "今日计划", String.valueOf(budget.dailyTotalQuestions()), "题",
                BusinessDashboardView.TONE_INFO, dailyHint));

        // 2. Charts: line-trend FIRST (when >= 2 points), then chapter & type horizontal bars
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        if (examStats != null && examStats.recentExamPoints().size() >= 2) {
            charts.add(buildScoreTrendSeries(examStats.recentExamPoints()));
        }
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            charts.add(horizontalBarFromCountMap("薄弱章节错题分布", wrongBook.chapterCounts(), "题"));
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            charts.add(horizontalBarFromCountMap("错题题型分布", wrongBook.typeCounts(), "题"));
        }

        // 3. Prioritized highlights (high-risk overlap > stubborn count > total wrong count > chapter asc)
        Set<String> overlapChapters = new LinkedHashSet<>(diagnostic.highRiskOverlapChapters());
        List<BusinessDashboardView.HighlightItem> highlights =
                buildStudentV2Highlights(subject, wrongBook, examStats, overlapChapters);

        // 4. Status badge
        BusinessDashboardView.StatusBadge badge = buildStudentV2StatusBadge(
                subjectName, readiness, daysToExam, budget, verifiedHeadline);

        // 5. Allowlisted read-only quick actions (<= 3)
        List<BusinessDashboardView.ActionRoute> quickActions = new ArrayList<>(3);
        if (wrongCount > 0) {
            int drillCount = Math.max(10, Math.min(30, budget.dailyTotalQuestions()));
            Map<String, String> drillQuery = new LinkedHashMap<>();
            drillQuery.put("subject", String.valueOf(subject));
            drillQuery.put("mode", "smart-drill");
            drillQuery.put("count", String.valueOf(drillCount));
            if (!highlights.isEmpty() && highlights.get(0).title() != null && !highlights.get(0).title().isBlank()) {
                drillQuery.put("chapter", highlights.get(0).title());
            }
            quickActions.add(BusinessDashboardView.ActionRoute.safeOrNull(
                    "/app/mock-exam",
                    drillQuery,
                    "按今日方案 AI 靶向开练"));
        }
        quickActions.add(BusinessDashboardView.ActionRoute.safeOrNull(
                "/app/mock-exam",
                Map.of("subject", String.valueOf(subject), "mode", "simulation"),
                "开始全真模拟"));
        if (progressContext != null && progressContext.upcomingExamDate() != null) {
            quickActions.add(BusinessDashboardView.ActionRoute.safeOrNull(
                    "/app/exam-reg", Map.of(), "查看考场报考"));
        }

        // 6. Plain actions (<= 3, padded from deterministic fallback for student checklist consistency)
        List<String> actions = resolveStudentPlainActions(verifiedPlainActions,
                deterministicStudentV2Actions(subjectName, readiness, budget, wrongBook, overlapChapters, snapshot.degraded()));

        return new BusinessDashboardView(badge, cards, charts, highlights, actions, quickActions);
    }

    private static BusinessDashboardView.StatusBadge buildStudentV2StatusBadge(
            String subjectName,
            StudentDiagnosticSummary.ReadinessLevel readiness,
            Integer daysToExam,
            StudentPlanBudget budget,
            String verifiedHeadline) {
        boolean sprint = daysToExam != null && daysToExam <= 7;
        String planSummary = subjectName + " · 每日 " + budget.dailyMinutes() + " 分钟"
                + budget.paceChineseLabel() + "方案"
                + (daysToExam != null ? " · 距考 " + daysToExam + " 天" : "");
        return switch (readiness) {
            case NOT_STARTED -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA,
                    "待开始模拟",
                    pickHeadline(verifiedHeadline,
                            subjectName + "暂无模拟与错题记录，建议先完成 1 套全真模拟并按每日 "
                                    + budget.dailyTotalQuestions() + " 题起步"
                                    + (daysToExam != null ? "（距考 " + daysToExam + " 天）" : "")));
            case NEEDS_FOUNDATION -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    sprint ? "冲刺补强" : "基础筑牢",
                    pickHeadline(verifiedHeadline, planSummary + "，优先攻克薄弱章节与高频错题"));
            case CONSOLIDATING -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    sprint ? "冲刺查漏" : "查漏补缺",
                    pickHeadline(verifiedHeadline, planSummary + "，聚焦顽固错题与稳定达标"));
            case EXAM_READY -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "备考稳态",
                    pickHeadline(verifiedHeadline, planSummary + "，保持模拟手感与错题复盘即可"));
        };
    }

    private static String buildReadinessHint(
            boolean hasHistory,
            MockExamStatsTool.Stats examStats,
            StudentProfileTool.Result profile,
            String subjectName) {
        if (hasHistory && examStats.latestScore() != null) {
            String trend = examStats.trend();
            if (trend != null && !trend.isBlank() && !"数据不足".equals(trend)) {
                return "最近 " + examStats.latestScore() + " 分 · 趋势" + trend;
            }
            return "最近 " + examStats.latestScore() + " 分";
        }
        if (profile != null && profile.learningStage() != null) {
            String stageText = switch (profile.learningStage()) {
                case 1 -> "当前科目一阶段";
                case 2 -> "当前科目二阶段";
                case 3 -> "当前科目三阶段";
                case 4 -> "当前科目四阶段";
                case 5 -> "当前已结业阶段";
                default -> "当前" + subjectName + "阶段";
            };
            return stageText;
        }
        return "当前" + subjectName + "阶段";
    }

    private static String buildAverageScoreHint(
            boolean hasHistory,
            MockExamStatsTool.Stats examStats,
            StudentDiagnosticSummary diagnostic) {
        if (!hasHistory) {
            return "完成模拟考后展示";
        }
        List<String> parts = new ArrayList<>(2);
        Integer avgSec = diagnostic.averageSecondsPerQuestion() != null
                ? diagnostic.averageSecondsPerQuestion()
                : examStats.averageSecondsPerQuestion();
        if (avgSec != null) {
            parts.add("平均每题 " + avgSec + " 秒");
        }
        if (examStats.highestScore() != null) {
            parts.add("最高 " + examStats.highestScore() + " 分");
        }
        if (!parts.isEmpty()) {
            return String.join(" · ", parts);
        }
        return examStats.latestScore() != null ? "最近一次 " + examStats.latestScore() + " 分" : "及格线 90 分";
    }

    private static String buildWrongCountHint(
            WrongBookTool.Result wrongBook,
            int wrongCount,
            int stubbornCount,
            int markedCount,
            int favoriteCount) {
        if (wrongBook == null) {
            return "错题本暂未读取";
        }
        if (wrongCount == 0) {
            return "当前无积压错题";
        }
        List<String> parts = new ArrayList<>(2);
        parts.add("顽固错题 " + stubbornCount + " 题");
        if (markedCount > 0) {
            parts.add("自标重点 " + markedCount + " 题");
        } else if (favoriteCount > 0) {
            parts.add("已收藏 " + favoriteCount + " 题");
        }
        return String.join(" · ", parts);
    }

    private static BusinessDashboardView.ChartSeries buildScoreTrendSeries(
            List<MockExamStatsTool.ExamPoint> points) {
        int from = Math.max(0, points.size() - 10);
        List<MockExamStatsTool.ExamPoint> recent = points.subList(from, points.size());
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM-dd");
        List<BusinessDashboardView.ChartItem> items = new ArrayList<>(recent.size());
        for (int i = 0; i < recent.size(); i++) {
            MockExamStatsTool.ExamPoint pt = recent.get(i);
            String label = pt.date() != null ? pt.date().format(fmt) : "第" + (i + 1) + "次";
            int score = pt.score();
            double ratio = Math.min(1.0, Math.max(0.0, score / 100.0));
            String tone = score >= 90 ? BusinessDashboardView.TONE_GOOD
                    : (score >= 80 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER);
            items.add(new BusinessDashboardView.ChartItem(label, score, "分", ratio, tone));
        }
        return new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_LINE_TREND,
                "近期模拟成绩走势",
                items,
                90.0,
                "及格线 90 分");
    }

    private static List<BusinessDashboardView.HighlightItem> buildStudentV2Highlights(
            int subject,
            WrongBookTool.Result wrongBook,
            MockExamStatsTool.Stats examStats,
            Set<String> overlapChapters) {
        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            Map<String, Integer> stubbornByChapter = wrongBook.stubbornChapterCounts();
            List<Map.Entry<String, Integer>> sorted = sortedV2ChapterEntries(
                    wrongBook.chapterCounts(), stubbornByChapter, overlapChapters);
            int added = 0;
            for (Map.Entry<String, Integer> entry : sorted) {
                String chapter = entry.getKey();
                int count = entry.getValue();
                int chStubborn = stubbornByChapter.getOrDefault(chapter, 0);
                boolean overlap = overlapChapters.contains(chapter);
                String level = (overlap || chStubborn >= 3 || count >= 10)
                        ? BusinessDashboardView.HIGHLIGHT_HIGH
                        : ((chStubborn > 0 || count >= 4)
                        ? BusinessDashboardView.HIGHLIGHT_MEDIUM
                        : BusinessDashboardView.HIGHLIGHT_LOW);
                String levelLabel = highlightLabel(level, "重点攻克", "优先巩固", "日常复习");
                StringBuilder reason = new StringBuilder("错题 ").append(count).append(" 题");
                if (chStubborn > 0) {
                    reason.append("，顽固错题 ").append(chStubborn).append(" 题");
                }
                if (overlap) {
                    reason.append("，你已标记重点");
                }
                String action = overlap
                        ? "优先复练「" + chapter + "」错题与自标重点"
                        : "优先复练「" + chapter + "」错题并核对错因";
                BusinessDashboardView.ActionRoute route = BusinessDashboardView.ActionRoute.safeOrNull(
                        "/app/wrong-book",
                        Map.of("subject", String.valueOf(subject), "chapter", chapter),
                        "去练该章错题");
                highlights.add(new BusinessDashboardView.HighlightItem(
                        chapter, level, levelLabel, reason.toString(), action, route));
                if (++added >= 5) {
                    break;
                }
            }
        } else if (examStats != null && !examStats.weakChapters().isEmpty()) {
            List<String> fallbackChapters = examStats.weakChapters().stream()
                    .filter(ch -> ch != null && !ch.isBlank())
                    .sorted(Comparator.comparingInt((String ch) -> overlapChapters.contains(ch) ? 0 : 1))
                    .limit(4)
                    .toList();
            for (String chapter : fallbackChapters) {
                boolean overlap = overlapChapters.contains(chapter);
                String level = overlap ? BusinessDashboardView.HIGHLIGHT_HIGH : BusinessDashboardView.HIGHLIGHT_MEDIUM;
                String levelLabel = overlap ? "重点攻克" : "优先巩固";
                String reason = overlap ? "模拟考试薄弱章节，你已标记重点" : "模拟考试中出现错题的薄弱章节";
                BusinessDashboardView.ActionRoute route = BusinessDashboardView.ActionRoute.safeOrNull(
                        "/app/wrong-book",
                        Map.of("subject", String.valueOf(subject), "chapter", chapter),
                        "去练该章错题");
                highlights.add(new BusinessDashboardView.HighlightItem(
                        chapter, level, levelLabel, reason,
                        "专项复习「" + chapter + "」核心考点并复练", route));
            }
        }
        return highlights;
    }

    private static List<Map.Entry<String, Integer>> sortedV2ChapterEntries(
            Map<String, Integer> chapterCounts,
            Map<String, Integer> stubbornByChapter,
            Set<String> overlapChapters) {
        return chapterCounts.entrySet().stream()
                .filter(e -> e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null)
                .sorted(Comparator
                        .comparingInt((Map.Entry<String, Integer> e) -> overlapChapters.contains(e.getKey()) ? 0 : 1)
                        .thenComparing(Comparator.comparingInt(
                                (Map.Entry<String, Integer> e) -> stubbornByChapter.getOrDefault(e.getKey(), 0))
                                .reversed())
                        .thenComparing(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList();
    }

    private static List<String> deterministicStudentV2Actions(
            String subjectName,
            StudentDiagnosticSummary.ReadinessLevel readiness,
            StudentPlanBudget budget,
            WrongBookTool.Result wrongBook,
            Set<String> overlapChapters,
            boolean degraded) {
        List<String> actions = new ArrayList<>(3);
        if (readiness == StudentDiagnosticSummary.ReadinessLevel.NOT_STARTED) {
            actions.add("先完成 1 套" + subjectName + "全真模拟，建立当前基础分");
            actions.add("按每日 " + budget.dailyTotalQuestions() + " 题（约 " + budget.dailyMinutes() + " 分钟）起步积累错题本");
            if (degraded) {
                actions.add("部分统计数据读取不完整，稍后可重新生成以获取最新分析");
            }
            return actions;
        }
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            List<Map.Entry<String, Integer>> sorted = sortedV2ChapterEntries(
                    wrongBook.chapterCounts(), wrongBook.stubbornChapterCounts(), overlapChapters);
            if (!sorted.isEmpty()) {
                actions.add("先复练「" + sorted.get(0).getKey() + "」错题，每日错题复练 "
                        + budget.dailyWrongReviewQuota() + " 题");
            }
        } else if (budget.dailyWrongReviewQuota() > 0) {
            actions.add("每日安排 " + budget.dailyWrongReviewQuota() + " 道错题复练，优先清理顽固错题");
        }
        actions.add("每日总计划 " + budget.dailyTotalQuestions() + " 题（约 " + budget.dailyMinutes()
                + " 分钟），专项巩固 " + budget.dailyTargetedPracticeQuota() + " 题");
        actions.add("每周保持 " + budget.mockExamsPerWeek() + " 次" + subjectName
                + "全真模拟，稳步冲击 " + budget.targetPassScore() + " 分以上");
        if (degraded && actions.size() < BusinessDashboardView.MAX_PLAIN_ACTIONS) {
            actions.add("部分统计数据读取不完整，稍后可重新生成以获取最新分析");
        }
        return actions;
    }

    // ------------------------------------------------------------------
    // ROLE dashboards (COACH / SCHOOL / ADMIN)
    // ------------------------------------------------------------------

    public BusinessDashboardView assembleRole(
            RoleAgentType agentType,
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(agentType, "agentType");

        boolean noData = FactGate.hasNoUsableFacts(agentType, facts)
                || (response != null && "NO_DATA".equals(response.resultState()));
        if (noData) {
            return noDataRoleDashboard(agentType, verifiedHeadline, verifiedPlainActions);
        }

        return switch (agentType) {
            case COACH_TEACHING -> assembleCoach(facts, response, verifiedHeadline, verifiedPlainActions);
            case SCHOOL_OPERATION -> assembleSchool(facts, response, verifiedHeadline, verifiedPlainActions);
            case ADMIN_GOVERNANCE -> assembleAdmin(facts, response, verifiedHeadline, verifiedPlainActions);
        };
    }

    private BusinessDashboardView assembleCoach(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        List<RoleAgentFactRows.CoachStudentRiskRow> risks = facts.studentRisks();
        List<RoleAgentFactRows.TheoryPracticeRow> theory = facts.theoryPractice();

        int highCount = 0;
        int mediumCount = 0;
        int lowCount = 0;
        List<RankedHighlight> rankedHighlights = new ArrayList<>();
        int seq = 0;

        for (RoleAgentFactRows.CoachStudentRiskRow row : risks) {
            String level = classifyCoachStudentRisk(row);
            switch (level) {
                case BusinessDashboardView.HIGHLIGHT_HIGH -> highCount++;
                case BusinessDashboardView.HIGHLIGHT_MEDIUM -> mediumCount++;
                default -> lowCount++;
            }
            rankedHighlights.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                    safeName(row.displayName()),
                    level,
                    highlightLabel(level, "重点关注", "需留意", "状态良好"),
                    coachStudentReason(row),
                    coachStudentAction(level, safeName(row.displayName())))));
        }

        long theoryWeakCount = theory.stream()
                .filter(row -> (row.latestScore() != null && row.latestScore() < 90)
                        || (row.averageScore() != null && row.averageScore().compareTo(BigDecimal.valueOf(90)) < 0)
                        || row.wrongQuestionCount() > 0)
                .count();

        if (rankedHighlights.isEmpty() && !theory.isEmpty()) {
            for (RoleAgentFactRows.TheoryPracticeRow row : theory) {
                String level = classifyTheoryRisk(row);
                rankedHighlights.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                        safeName(row.displayName()),
                        level,
                        highlightLabel(level, "重点关注", "需留意", "状态良好"),
                        theoryReason(row),
                        "复核该学员理论错题记录并安排专项复练")));
            }
        }

        List<BusinessDashboardView.HighlightItem> highlights = sortAndLimitHighlights(rankedHighlights);

        int totalStudents = !risks.isEmpty() ? risks.size()
                : (int) theory.stream().map(r -> safeName(r.displayName())).distinct().count();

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
                                    ratio(highCount, total), BusinessDashboardView.TONE_DANGER),
                            new BusinessDashboardView.ChartItem("需留意", mediumCount, "人",
                                    ratio(mediumCount, total), BusinessDashboardView.TONE_WARNING),
                            new BusinessDashboardView.ChartItem("状态良好", lowCount, "人",
                                    ratio(lowCount, total), BusinessDashboardView.TONE_GOOD))));
        }

        if (!theory.isEmpty()) {
            List<RoleAgentFactRows.TheoryPracticeRow> withWrong = theory.stream()
                    .filter(r -> r.wrongQuestionCount() > 0)
                    .sorted(Comparator.comparingLong(RoleAgentFactRows.TheoryPracticeRow::wrongQuestionCount).reversed())
                    .limit(MAX_CHART_ITEMS)
                    .toList();
            if (!withWrong.isEmpty()) {
                long sum = withWrong.stream().mapToLong(RoleAgentFactRows.TheoryPracticeRow::wrongQuestionCount).sum();
                List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
                for (RoleAgentFactRows.TheoryPracticeRow row : withWrong) {
                    String tone = row.wrongQuestionCount() >= 15 ? BusinessDashboardView.TONE_DANGER
                            : (row.wrongQuestionCount() >= 5 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                    items.add(new BusinessDashboardView.ChartItem(
                            safeName(row.displayName()),
                            row.wrongQuestionCount(),
                            "题",
                            ratio(row.wrongQuestionCount(), sum),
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
                    pickHeadline(verifiedHeadline,
                            "名下" + totalStudents + "名学员中有" + highCount + "名需重点关注，建议优先复核跟进"));
        } else if (mediumCount > 0 || theoryWeakCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "部分学员需加强跟进",
                    pickHeadline(verifiedHeadline,
                            "名下" + totalStudents + "名学员整体可控，建议重点巩固薄弱学员理论与练习节奏"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "带教状态整体良好",
                    pickHeadline(verifiedHeadline,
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
                resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    /**
     * 教练端 Agent v2 确定性全景看板装配器（100% 服务端事实数值 + 一键提醒目标）。
     */
    public BusinessDashboardView assembleCoachV2(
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
                    pickHeadline(verifiedHeadline, "当前尚未分配名下学员，待驾校绑定学员后即可自动开展学情监测与带教诊断"));
            List<BusinessDashboardView.MetricCard> emptyCards = List.of(
                    new BusinessDashboardView.MetricCard("student_total", "名下学员", "0", "人",
                            BusinessDashboardView.TONE_NEUTRAL, "暂无在册学员"),
                    new BusinessDashboardView.MetricCard("unqualified_total", "待提醒学员", "0", "人",
                            BusinessDashboardView.TONE_GOOD, "暂无预警对象"));
            List<BusinessDashboardView.ActionRoute> emptyQuick = List.of(
                    BusinessDashboardView.ActionRoute.safeOrNull("/app/my-students", Map.of(), "查看我的学员"));
            return new BusinessDashboardView(
                    emptyBadge, emptyCards, List.of(), List.of(),
                    resolvePlainActions(verifiedPlainActions, List.of("核对驾校学员分配情况，完成绑定后再次发起学情分析")),
                    emptyQuick);
        }

        int total = report.totalStudents();
        int unqualified = report.unqualifiedCount();
        int highCount = report.highCount();
        int mediumCount = report.mediumCount();
        int normalCount = report.normalCount();

        // 1. 5 deterministic KPI metric cards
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

        // 2. Charts (pure SVG/CSS)
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>(3);
        charts.add(new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_RISK_SEGMENT,
                "名下学员达标分布",
                List.of(
                        new BusinessDashboardView.ChartItem("高危待提醒", highCount, "人",
                                ratio(highCount, total), BusinessDashboardView.TONE_DANGER),
                        new BusinessDashboardView.ChartItem("需留意", mediumCount, "人",
                                ratio(mediumCount, total), BusinessDashboardView.TONE_WARNING),
                        new BusinessDashboardView.ChartItem("进展良好", normalCount, "人",
                                ratio(normalCount, total), BusinessDashboardView.TONE_GOOD))));

        List<BusinessDashboardView.ChartItem> stageItems = new ArrayList<>();
        int maxStage = report.stageDistribution().values().stream().mapToInt(Integer::intValue).max().orElse(1);
        for (int s = 1; s <= 5; s++) {
            int cnt = report.stageDistribution().getOrDefault(s, 0);
            if (cnt > 0) {
                stageItems.add(new BusinessDashboardView.ChartItem(
                        CoachStudentDetailFacts.stageChineseLabel(s), cnt, "人",
                        ratio(cnt, Math.max(1, maxStage)),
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
                .limit(MAX_CHART_ITEMS)
                .toList();
        if (!focusStudents.isEmpty()) {
            boolean useRepeatChart = focusStudents.stream().anyMatch(f -> f.student().worstRepeatAttempts() >= 2);
            if (useRepeatChart) {
                List<CoachStudentMonitorEngine.StudentFinding> repeatRows = focusStudents.stream()
                        .filter(f -> f.student().worstRepeatAttempts() > 0)
                        .limit(MAX_CHART_ITEMS)
                        .toList();
                int maxAttempts = Math.max(1, repeatRows.stream()
                        .mapToInt(f -> f.student().worstRepeatAttempts()).max().orElse(1));
                List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
                for (CoachStudentMonitorEngine.StudentFinding f : repeatRows) {
                    int att = f.student().worstRepeatAttempts();
                    items.add(new BusinessDashboardView.ChartItem(
                            f.student().displayName(), att, "次",
                            ratio(att, maxAttempts),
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
                            ratio(wc, maxWrong),
                            wc >= 15 ? BusinessDashboardView.TONE_DANGER : BusinessDashboardView.TONE_WARNING));
                }
                charts.add(new BusinessDashboardView.ChartSeries(
                        BusinessDashboardView.CHART_HORIZONTAL_BAR, "学员积压错题排行", items));
            }
        }

        // 3. Highlight cards (unqualified students first, each with one-click RemindTarget)
        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        for (CoachStudentMonitorEngine.StudentFinding f : report.findings()) {
            if (highlights.size() >= MAX_HIGHLIGHTS) {
                break;
            }
            CoachStudentDetailFacts.StudentPortrait p = f.student();
            String level = f.highestSeverity();
            String levelLabel = highlightLabel(level, "重点提醒", "需留意", "进展良好");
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

        // 4. Status badge
        BusinessDashboardView.StatusBadge badge;
        if (highCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    "有 " + highCount + " 名学员需重点提醒",
                    pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员中发现 " + highCount + " 名高风险学员（共 " + unqualified
                                    + " 名待跟进），建议优先复盘并发送练习提醒"));
        } else if (mediumCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "有 " + mediumCount + " 名学员需留意",
                    pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员整体可控，其中 " + mediumCount + " 名需加强模拟巩固或恢复练车节奏"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "名下学员进展良好",
                    pickHeadline(verifiedHeadline,
                            "名下 " + total + " 名学员模拟成绩、真实考试与训练进度整体平稳，保持常规带教节奏即可"));
        }

        // 5. Quick actions & plain actions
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
                resolvePlainActions(verifiedPlainActions, fallbackActions),
                quickActions);
    }

    private BusinessDashboardView assembleSchool(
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
            cards.add(metricCardFromAggregate(row, "agg_" + cards.size()));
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
                .filter(r -> !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();
        if (!statusAggs.isEmpty()) {
            charts.add(horizontalBarFromAggregates("报名与业务状态分布", statusAggs));
        }
        if (!loads.isEmpty()) {
            List<RoleAgentFactRows.CoachLoadRow> topLoads = loads.stream()
                    .sorted(Comparator.comparingLong(RoleAgentFactRows.CoachLoadRow::studentCount).reversed())
                    .limit(MAX_CHART_ITEMS)
                    .toList();
            long maxLoad = Math.max(1L, topLoads.stream().mapToLong(RoleAgentFactRows.CoachLoadRow::studentCount).max().orElse(1L));
            List<BusinessDashboardView.ChartItem> loadItems = new ArrayList<>();
            for (RoleAgentFactRows.CoachLoadRow row : topLoads) {
                String tone = row.studentCount() >= 12 ? BusinessDashboardView.TONE_DANGER
                        : (row.studentCount() >= 8 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                loadItems.add(new BusinessDashboardView.ChartItem(
                        safeName(row.displayName()),
                        row.studentCount(),
                        "人",
                        ratio(row.studentCount(), maxLoad),
                        tone));
            }
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练带教负载", loadItems));
        } else if (!reviews.isEmpty()) {
            List<BusinessDashboardView.ChartItem> reviewItems = new ArrayList<>();
            for (RoleAgentFactRows.CoachReviewRow row : reviews.stream().limit(MAX_CHART_ITEMS).toList()) {
                BigDecimal stars = row.recentAverageCoachStars() != null
                        ? row.recentAverageCoachStars() : row.averageCoachStars();
                if (stars == null) {
                    continue;
                }
                String tone = stars.compareTo(BigDecimal.valueOf(4.0)) < 0
                        ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_GOOD;
                reviewItems.add(new BusinessDashboardView.ChartItem(
                        safeName(row.displayName()),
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
                    pickHeadline(verifiedHeadline, "驾校运营存在高负荷或异常积压项，建议优先核查排班与报名进度"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "运营有待关注事项",
                    pickHeadline(verifiedHeadline, "驾校整体运行平稳，部分教练负荷或评价需重点复核"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "驾校运营整体平稳",
                    pickHeadline(verifiedHeadline, "当前驾校报名、带教与评价指标整体平稳，保持周期观察即可"));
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
                resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    /**
     * 驾校端 Agent v2 确定性全景教练监测看板装配器（5 卡 + 3 图 + 带「提醒教练整改」高亮卡）。
     */
    public BusinessDashboardView assembleSchoolV2(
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
                    pickHeadline(verifiedHeadline, "当前驾校尚未登记在职教练，完成教练入驻与学员分配后将自动开展教学质量监测"));
            List<BusinessDashboardView.MetricCard> emptyCards = List.of(
                    new BusinessDashboardView.MetricCard("coach_total", "在职教练", "0", "名",
                            BusinessDashboardView.TONE_NEUTRAL, "暂无在职教练"),
                    new BusinessDashboardView.MetricCard("active_students", "在训学员总数", "0", "人",
                            BusinessDashboardView.TONE_NEUTRAL, "待分配学员 " + snapshot.unassignedStudentCount() + " 人"));
            List<BusinessDashboardView.ActionRoute> emptyQuick = List.of(
                    BusinessDashboardView.ActionRoute.safeOrNull("/app/users", Map.of(), "账号与教练管理"));
            return new BusinessDashboardView(
                    emptyBadge, emptyCards, List.of(), List.of(),
                    resolvePlainActions(verifiedPlainActions, List.of("先在账号与教练管理中维护本校教练并分配在训学员")),
                    emptyQuick);
        }

        int totalCoaches = report.totalCoaches();
        int alertCoaches = report.alertCoachCount();
        int highCount = report.highCount();
        int mediumCount = report.mediumCount();
        int normalCount = report.normalCount();

        // 1. 5 deterministic KPI metric cards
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
        String avgStarsVal = report.schoolAverageStars() == null ? "暂无" : formatDoubleVerbatim(report.schoolAverageStars());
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

        // 2. 3 pure SVG charts
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>(3);
        charts.add(new BusinessDashboardView.ChartSeries(
                BusinessDashboardView.CHART_RISK_SEGMENT,
                "教练综合达标分布",
                List.of(
                        new BusinessDashboardView.ChartItem("不合格预警", highCount, "名",
                                ratio(highCount, totalCoaches), BusinessDashboardView.TONE_DANGER),
                        new BusinessDashboardView.ChartItem("需留意", mediumCount, "名",
                                ratio(mediumCount, totalCoaches), BusinessDashboardView.TONE_WARNING),
                        new BusinessDashboardView.ChartItem("达标良好", normalCount, "名",
                                ratio(normalCount, totalCoaches), BusinessDashboardView.TONE_GOOD))));

        List<SchoolCoachQualityFacts.CoachPortrait> loadSorted = snapshot.coaches().stream()
                .sorted(Comparator.comparingInt(SchoolCoachQualityFacts.CoachPortrait::activeStudentCount).reversed()
                        .thenComparing(SchoolCoachQualityFacts.CoachPortrait::displayName))
                .limit(MAX_CHART_ITEMS)
                .toList();
        int maxActive = Math.max(1, loadSorted.stream()
                .mapToInt(SchoolCoachQualityFacts.CoachPortrait::activeStudentCount).max().orElse(1));
        List<BusinessDashboardView.ChartItem> loadItems = new ArrayList<>();
        for (SchoolCoachQualityFacts.CoachPortrait c : loadSorted) {
            int active = c.activeStudentCount();
            String tone = active >= 18 ? BusinessDashboardView.TONE_DANGER
                    : (active >= 12 || active <= 2 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
            loadItems.add(new BusinessDashboardView.ChartItem(
                    c.displayName(), active, "人", ratio(active, maxActive), tone));
        }
        if (!loadItems.isEmpty()) {
            charts.add(new BusinessDashboardView.ChartSeries(
                    BusinessDashboardView.CHART_HORIZONTAL_BAR, "教练在训学员数量分布", loadItems));
        }

        List<SchoolCoachQualityFacts.CoachPortrait> ratedCoaches = snapshot.coaches().stream()
                .filter(c -> c.reviewCount() > 0 && c.effectiveStars() != null)
                .sorted(Comparator.comparingDouble(c -> c.effectiveStars()))
                .limit(MAX_CHART_ITEMS)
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

        // 3. Highlight cards (unqualified coaches first, each with one-click RemindTarget(COACH))
        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        for (SchoolCoachMonitorEngine.CoachFinding f : report.findings()) {
            if (highlights.size() >= MAX_HIGHLIGHTS) {
                break;
            }
            SchoolCoachQualityFacts.CoachPortrait c = f.coach();
            String level = f.highestSeverity();
            String levelLabel = highlightLabel(level, "重点预警", "需留意", "达标良好");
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

        // 4. Status badge
        BusinessDashboardView.StatusBadge badge;
        if (highCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    highCount + " 名教练触发重点预警",
                    pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名在职教练中有 " + highCount + " 名高风险预警（共 " + alertCoaches
                                    + " 名需督导），建议优先开展整改提醒"));
        } else if (mediumCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    mediumCount + " 名教练指标待关注",
                    pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名教练整体平稳，其中 " + mediumCount + " 名在评价、生源或带教节奏上需重点留意"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "全校带教与运营平稳",
                    pickHeadline(verifiedHeadline,
                            "本校 " + totalCoaches + " 名在职教练评价、学员负荷与学员考试进度均表现良好"));
        }

        // 5. Quick actions & plain actions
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
                resolvePlainActions(verifiedPlainActions, fallbackActions),
                quickActions);
    }

    /**
     * 管理员端 v2 自适应看板装配器（AC-FG-01）：严格按当前分析类型（平台运营总览 / 数据质量检查 /
     * AI 治理检查）动态选择 KPI 卡、分布图与风险高亮项，绝不在专项检查中展示空白无关域，且 100% 零 PII。
     */
    public BusinessDashboardView assembleAdminV2(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            AdminGovernanceReport report,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        RoleAgentAnalysisType effectiveType = analysisType == null
                ? RoleAgentAnalysisType.PLATFORM_PULSE : analysisType;
        List<RoleAgentFactRows.AggregateRow> aggregates = (facts == null || facts.aggregates() == null)
                ? List.of()
                : facts.aggregates().stream()
                .filter(Objects::nonNull)
                .filter(r -> !"stale_threshold_days".equalsIgnoreCase(r.category()))
                .toList();

        List<BusinessDashboardView.MetricCard> cards = selectAdminV2HeadlineCards(effectiveType, aggregates, report);
        List<BusinessDashboardView.ChartSeries> charts = buildAdminV2Charts(effectiveType, aggregates);

        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        if (report != null) {
            for (AdminGovernanceReport.AdminFinding f : report.findings()) {
                if (highlights.size() >= MAX_HIGHLIGHTS) {
                    break;
                }
                String levelLabel = highlightLabel(f.severity(), "高风险", "需复核", "常规观察");
                highlights.add(new BusinessDashboardView.HighlightItem(
                        f.title(),
                        f.severity(),
                        levelLabel,
                        f.reason(),
                        f.recommendedAction()));
            }
        }

        boolean hasHigh = report != null && report.hasHighRisk();
        boolean hasMedium = report != null && report.hasMediumRisk();
        BusinessDashboardView.StatusBadge badge;
        if (aggregates.isEmpty() && highlights.isEmpty()) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA, "暂无分析数据",
                    pickHeadline(verifiedHeadline, "当前统计周期内暂无可分析的平台聚合数据"));
        } else if (hasHigh) {
            String badgeLabel = switch (effectiveType) {
                case DATA_QUALITY_REVIEW -> "存在数据质量高危项";
                case AI_GOVERNANCE_REVIEW -> "存在 AI 服务异常项";
                default -> "存在平台高优先治理项";
            };
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    badgeLabel,
                    pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "检出 " + report.highCount() + " 项高优先治理事项，建议优先人工复核"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "平台有待复核事项",
                    pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "整体运行可控，存在 " + report.mediumCount() + " 项待复核事项需定期跟进"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "平台运行整体平稳",
                    pickHeadline(verifiedHeadline,
                            report.analysisLabel() + "各项核心聚合指标运行平稳，保持周期巡检即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add(highlights.get(0).action());
        }
        if (highlights.size() > 1 && !highlights.get(1).action().equals(fallbackActions.get(0))) {
            fallbackActions.add(highlights.get(1).action());
        }
        if (fallbackActions.size() < 2) {
            fallbackActions.add("定期巡检" + (report == null ? "平台聚合指标" : report.analysisLabel() + "核心指标"));
        }

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    private List<BusinessDashboardView.MetricCard> selectAdminV2HeadlineCards(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.AggregateRow> aggregates,
            AdminGovernanceReport report) {
        List<String> preferred = switch (analysisType) {
            case DATA_QUALITY_REVIEW -> List.of(
                    "student_without_school", "student_without_coach",
                    "stale_enrollment_total", "stale_enrollment");
            case AI_GOVERNANCE_REVIEW -> List.of(
                    "ai_request_total", "ai_failure_total",
                    "ai_degraded_total", "ai_degraded_rate",
                    "rag_index_status", "question_count");
            default -> List.of(
                    "enrollment_total", "school_count",
                    "ai_request_total", "ai_failure_total",
                    "stale_enrollment_total", "student_without_school", "student_without_coach");
        };
        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        Set<RoleAgentFactRows.AggregateRow> used = new LinkedHashSet<>();

        for (String category : preferred) {
            for (RoleAgentFactRows.AggregateRow row : aggregates) {
                if (used.contains(row)) {
                    continue;
                }
                if (category.equalsIgnoreCase(row.category())) {
                    cards.add(metricCardFromAggregate(row, "admin_v2_kpi_" + cards.size()));
                    used.add(row);
                    break;
                }
            }
            if (cards.size() >= 4) {
                return cards;
            }
        }
        if (report != null && cards.size() < 4 && analysisType == RoleAgentAnalysisType.DATA_QUALITY_REVIEW
                && report.staleThresholdDays() != null) {
            cards.add(new BusinessDashboardView.MetricCard(
                    "admin_v2_kpi_threshold", "滞留判定阈值",
                    String.valueOf(report.staleThresholdDays()), "天",
                    BusinessDashboardView.TONE_INFO, "长期未更新报名判定标准"));
        }
        if (report != null && cards.size() < 4) {
            for (AdminGovernanceReport.DerivedMetric dm : report.derivedMetrics()) {
                if (cards.size() >= 4) {
                    break;
                }
                boolean alreadyShown = cards.stream().anyMatch(c -> c.label().equals(dm.label()));
                if (alreadyShown) {
                    continue;
                }
                String displayVal = dm.valueText().endsWith("%")
                        ? dm.valueText().substring(0, dm.valueText().length() - 1)
                        : dm.valueText();
                String tone = BusinessDashboardView.HIGHLIGHT_HIGH.equals(dm.severity())
                        ? BusinessDashboardView.TONE_DANGER
                        : (BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(dm.severity())
                        ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
                cards.add(new BusinessDashboardView.MetricCard(
                        "admin_v2_derived_" + dm.code(), dm.label(), displayVal, dm.unit(),
                        tone, "服务端实时派生统计"));
            }
        }
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (cards.size() >= 4) {
                break;
            }
            if (used.add(row)) {
                cards.add(metricCardFromAggregate(row, "admin_v2_kpi_" + cards.size()));
            }
        }
        return cards;
    }

    private List<BusinessDashboardView.ChartSeries> buildAdminV2Charts(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.AggregateRow> aggregates) {
        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> qualityAggs = aggregates.stream()
                .filter(r -> DATA_QUALITY_CATEGORIES.contains(normalizeLower(r.category())) && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> aiAggs = aggregates.stream()
                .filter(r -> AI_GOV_CATEGORIES.contains(normalizeLower(r.category())) && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> coreAggs = aggregates.stream()
                .filter(r -> !DATA_QUALITY_CATEGORIES.contains(normalizeLower(r.category()))
                        && !AI_GOV_CATEGORIES.contains(normalizeLower(r.category()))
                        && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();

        if (analysisType == RoleAgentAnalysisType.DATA_QUALITY_REVIEW) {
            if (!qualityAggs.isEmpty()) {
                charts.add(horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
            }
            if (!coreAggs.isEmpty() && charts.size() < 2) {
                charts.add(horizontalBarFromAggregates("关联业务分布", coreAggs));
            }
            return charts;
        }
        if (analysisType == RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW) {
            if (!aiAggs.isEmpty()) {
                charts.add(horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
            }
            if (!qualityAggs.isEmpty() && charts.size() < 2) {
                charts.add(horizontalBarFromAggregates("知识库与质量状态", qualityAggs));
            }
            return charts;
        }
        if (!coreAggs.isEmpty()) {
            charts.add(horizontalBarFromAggregates("平台核心指标分布", coreAggs));
        }
        if (!qualityAggs.isEmpty()) {
            charts.add(horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
        }
        if (!aiAggs.isEmpty() && charts.size() < 3) {
            charts.add(horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
        }
        return charts;
    }

    private BusinessDashboardView assembleAdmin(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        // Strictly platform aggregates ONLY — ZERO PII!
        List<RoleAgentFactRows.AggregateRow> aggregates = facts.aggregates().stream()
                .filter(Objects::nonNull)
                .filter(r -> !"stale_threshold_days".equalsIgnoreCase(r.category()))
                .toList();

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        for (RoleAgentFactRows.AggregateRow row : selectAdminHeadlineMetrics(aggregates)) {
            cards.add(metricCardFromAggregate(row, "admin_kpi_" + cards.size()));
            if (cards.size() >= 4) {
                break;
            }
        }

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> qualityAggs = aggregates.stream()
                .filter(r -> DATA_QUALITY_CATEGORIES.contains(normalizeLower(r.category())) && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> aiAggs = aggregates.stream()
                .filter(r -> AI_GOV_CATEGORIES.contains(normalizeLower(r.category())) && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();
        List<RoleAgentFactRows.AggregateRow> otherAggs = aggregates.stream()
                .filter(r -> !DATA_QUALITY_CATEGORIES.contains(normalizeLower(r.category()))
                        && !AI_GOV_CATEGORIES.contains(normalizeLower(r.category()))
                        && !isRateValue(r.value()))
                .limit(MAX_CHART_ITEMS)
                .toList();

        if (!otherAggs.isEmpty()) {
            charts.add(horizontalBarFromAggregates("平台核心指标分布", otherAggs));
        }
        if (!qualityAggs.isEmpty() && charts.size() < 2) {
            charts.add(horizontalBarFromAggregates("数据质量预警分布", qualityAggs));
        }
        if (!aiAggs.isEmpty() && charts.size() < 2) {
            charts.add(horizontalBarFromAggregates("AI 运行状态分布", aiAggs));
        }

        List<RankedHighlight> ranked = new ArrayList<>();
        int seq = 0;
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (row.count() <= 0) {
                continue;
            }
            String level = classifyAggregateSeverity(row);
            String title = aggregateDisplayName(row);
            String unit = AggregateLabelCatalog.unitForCategory(row.category());
            ranked.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                    title,
                    level,
                    highlightLabel(level, "高风险", "需复核", "常规观察"),
                    "当前统计数量 " + row.count() + " " + unit,
                    BusinessDashboardView.HIGHLIGHT_LOW.equals(level)
                            ? "按常规周期复核「" + title + "」聚合指标"
                            : "人工复核「" + title + "」对应异常规模与处理进度")));
        }
        List<BusinessDashboardView.HighlightItem> highlights = sortAndLimitHighlights(ranked);

        boolean hasHigh = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_HIGH.equals(h.level()));
        boolean hasMedium = highlights.stream().anyMatch(h -> BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(h.level()));

        BusinessDashboardView.StatusBadge badge;
        if (hasHigh) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING, "存在平台高优先治理项",
                    pickHeadline(verifiedHeadline, "平台聚合指标发现异常项，建议优先人工复核"));
        } else if (hasMedium) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION, "平台有待复核事项",
                    pickHeadline(verifiedHeadline, "平台整体运行可控，存在待处理或异常聚合项需定期复核"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD, "平台运行整体平稳",
                    pickHeadline(verifiedHeadline, "平台核心聚合指标运行平稳，保持周期巡检即可"));
        }

        List<String> fallbackActions = new ArrayList<>();
        if (!highlights.isEmpty()) {
            fallbackActions.add(highlights.get(0).action());
        }
        fallbackActions.add("定期巡检平台报名、数据质量与 AI 运行状态聚合指标");

        return new BusinessDashboardView(
                badge, cards, charts, highlights,
                resolvePlainActions(verifiedPlainActions, fallbackActions));
    }

    private BusinessDashboardView noDataRoleDashboard(
            RoleAgentType agentType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        String defaultHeadline = RolePresentationProfile.forAgentType(agentType).noDataHeadline();
        List<String> defaultActions = List.of("待业务数据产生后重新发起分析");
        return new BusinessDashboardView(
                new BusinessDashboardView.StatusBadge(
                        BusinessDashboardView.LEVEL_NO_DATA, "暂无分析数据",
                        pickHeadline(verifiedHeadline, defaultHeadline)),
                List.of(),
                List.of(),
                List.of(),
                resolvePlainActions(verifiedPlainActions, defaultActions));
    }

    // ------------------------------------------------------------------
    // Helpers (strictly deterministic)
    // ------------------------------------------------------------------

    private List<BusinessDashboardView.HighlightItem> buildSchoolHighlights(
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response) {
        List<RankedHighlight> ranked = new ArrayList<>();
        int seq = 0;

        for (RoleAgentFactRows.CoachLoadRow row : facts.coachLoads()) {
            String level = (row.studentCount() >= 12 || row.upcomingAppointmentCount() >= 12)
                    ? BusinessDashboardView.HIGHLIGHT_HIGH
                    : (row.studentCount() >= 8 || row.upcomingAppointmentCount() >= 8
                    ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW);
            String name = safeName(row.displayName());
            ranked.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                    name, level, highlightLabel(level, "高负荷", "需关注", "负荷平稳"),
                    "带教学员 " + row.studentCount() + " 名，待办预约 " + row.upcomingAppointmentCount() + " 项",
                    "复核「" + name + "」排班与学员负荷记录")));
        }

        for (RoleAgentFactRows.CoachReviewRow row : facts.coachReviews()) {
            BigDecimal stars = row.recentAverageCoachStars() != null
                    ? row.recentAverageCoachStars() : row.averageCoachStars();
            if (stars != null && stars.compareTo(BigDecimal.valueOf(4.0)) < 0) {
                String name = safeName(row.displayName());
                ranked.add(new RankedHighlight(seq++, BusinessDashboardView.HIGHLIGHT_MEDIUM,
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
            String level = classifyAggregateSeverity(row);
            if (!BusinessDashboardView.HIGHLIGHT_LOW.equals(level)) {
                String title = aggregateDisplayName(row);
                ranked.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                        title, level, highlightLabel(level, "重点处理", "需关注", "常规跟进"),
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
                ranked.add(new RankedHighlight(seq++, p.priority(), new BusinessDashboardView.HighlightItem(
                        p.displayName(), p.priority(),
                        highlightLabel(p.priority(), "重点处理", "需关注", "常规跟进"),
                        reason, p.recommendation())));
            }
        }

        return sortAndLimitHighlights(ranked);
    }

    private List<RoleAgentFactRows.AggregateRow> selectAdminHeadlineMetrics(List<RoleAgentFactRows.AggregateRow> rows) {
        List<String> preferredCategories = List.of(
                "enrollment_total", "school_count", "school_onboarding",
                "coach_count", "coach_onboarding", "ai_request_total",
                "ai_failure_total", "ai_degraded_total",
                "stale_enrollment_total", "student_without_school", "student_without_coach");
        List<RoleAgentFactRows.AggregateRow> selected = new ArrayList<>();
        Set<RoleAgentFactRows.AggregateRow> used = new LinkedHashSet<>();

        Set<String> coveredDomains = new LinkedHashSet<>();
        for (String preferred : preferredCategories) {
            if ("school_onboarding".equals(preferred) && coveredDomains.contains("school_count")) {
                continue;
            }
            if ("coach_onboarding".equals(preferred) && coveredDomains.contains("coach_count")) {
                continue;
            }
            for (RoleAgentFactRows.AggregateRow row : rows) {
                if (used.contains(row)) {
                    continue;
                }
                if (preferred.equalsIgnoreCase(row.category())) {
                    selected.add(row);
                    used.add(row);
                    coveredDomains.add(preferred);
                    break;
                }
            }
            if (selected.size() >= 4) {
                return selected;
            }
        }
        for (RoleAgentFactRows.AggregateRow row : rows) {
            if (used.add(row)) {
                selected.add(row);
                if (selected.size() >= 4) {
                    break;
                }
            }
        }
        return selected;
    }

    private BusinessDashboardView.MetricCard metricCardFromAggregate(RoleAgentFactRows.AggregateRow row, String key) {
        String catLabel = categoryLabel(row.category());
        String valLabel = valueLabel(row.category(), row.value());
        boolean isRate = isRateValue(row.value());
        String displayValue = isRate ? row.value().replace("%", "") : String.valueOf(row.count());
        String unit = isRate ? "%" : AggregateLabelCatalog.unitForCategory(row.category());
        String normCat = normalizeLower(row.category());
        boolean totalLike = normCat.endsWith("_total") || normCat.endsWith("_count");
        String label = isRate || AggregateLabelCatalog.isAllBucketValue(row.value())
                || valLabel.isBlank() || totalLike || catLabel.contains(valLabel)
                ? catLabel
                : catLabel + "·" + valLabel;
        String severity = classifyAggregateSeverity(row);
        String tone = switch (severity) {
            case BusinessDashboardView.HIGHLIGHT_HIGH -> BusinessDashboardView.TONE_DANGER;
            case BusinessDashboardView.HIGHLIGHT_MEDIUM -> BusinessDashboardView.TONE_WARNING;
            default -> BusinessDashboardView.TONE_INFO;
        };
        return new BusinessDashboardView.MetricCard(key, label, displayValue, unit, tone, "服务端实时聚合统计");
    }

    private BusinessDashboardView.ChartSeries horizontalBarFromCountMap(
            String title, Map<String, Integer> counts, String unit) {
        List<Map.Entry<String, Integer>> sorted = sortedCountEntries(counts);
        long total = sorted.stream().mapToLong(e -> e.getValue().longValue()).sum();
        List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<String, Integer> entry : sorted) {
            int v = entry.getValue();
            String tone = v >= 10 ? BusinessDashboardView.TONE_DANGER
                    : (v >= 5 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_INFO);
            items.add(new BusinessDashboardView.ChartItem(
                    entry.getKey(), v, unit, ratio(v, total), tone));
            if (++idx >= MAX_CHART_ITEMS) {
                break;
            }
        }
        return new BusinessDashboardView.ChartSeries(BusinessDashboardView.CHART_HORIZONTAL_BAR, title, items);
    }

    private static List<Map.Entry<String, Integer>> sortedCountEntries(Map<String, Integer> counts) {
        if (counts == null || counts.isEmpty()) {
            return List.of();
        }
        return counts.entrySet().stream()
                .filter(e -> e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList();
    }

    private BusinessDashboardView.ChartSeries horizontalBarFromAggregates(
            String title, List<RoleAgentFactRows.AggregateRow> rows) {
        long total = rows.stream().mapToLong(r -> Math.max(0L, r.count())).sum();
        long denom = Math.max(1L, total);
        List<BusinessDashboardView.ChartItem> items = new ArrayList<>();
        for (RoleAgentFactRows.AggregateRow row : rows) {
            String label = aggregateDisplayName(row);
            String severity = classifyAggregateSeverity(row);
            String tone = switch (severity) {
                case BusinessDashboardView.HIGHLIGHT_HIGH -> BusinessDashboardView.TONE_DANGER;
                case BusinessDashboardView.HIGHLIGHT_MEDIUM -> BusinessDashboardView.TONE_WARNING;
                default -> isPositiveValue(row.value()) ? BusinessDashboardView.TONE_GOOD : BusinessDashboardView.TONE_INFO;
            };
            String unit = AggregateLabelCatalog.unitForCategory(row.category());
            items.add(new BusinessDashboardView.ChartItem(
                    label, row.count(), unit, ratio(row.count(), denom), tone));
        }
        return new BusinessDashboardView.ChartSeries(BusinessDashboardView.CHART_HORIZONTAL_BAR, title, items);
    }

    private static List<String> deterministicStudentActions(
            String subjectName,
            boolean noData,
            MockExamStatsTool.Stats stats,
            WrongBookTool.Result wrongBook,
            boolean degraded) {
        List<String> actions = new ArrayList<>();
        if (noData) {
            actions.add("先完成一次" + subjectName + "全真模拟考试，定位薄弱章节");
            actions.add("练习过程中将易错题加入错题本，便于后续针对性复练");
            return actions;
        }
        List<Map.Entry<String, Integer>> sortedChapters = wrongBook == null
                ? List.of() : sortedCountEntries(wrongBook.chapterCounts());
        if (!sortedChapters.isEmpty()) {
            Map.Entry<String, Integer> top = sortedChapters.get(0);
            actions.add("先复练「" + top.getKey() + "」" + top.getValue() + "道错题并核对错因");
        } else if (stats != null && !stats.weakChapters().isEmpty()) {
            actions.add("先复习「" + stats.weakChapters().get(0) + "」薄弱章节的核心考点");
        }
        List<Map.Entry<String, Integer>> sortedTypes = wrongBook == null
                ? List.of() : sortedCountEntries(wrongBook.typeCounts());
        if (!sortedTypes.isEmpty()) {
            Map.Entry<String, Integer> topType = sortedTypes.get(0);
            actions.add("针对「" + topType.getKey() + "」（" + topType.getValue() + "题）集中做专项复练");
        }
        actions.add("完成错题复练后进行1次" + subjectName + "全真模拟，观察成绩变化");
        if (degraded && actions.size() < 3) {
            actions.add("部分统计数据读取不完整，稍后可重新生成以获取最新分析");
        }
        return actions;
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

    private static String classifyAggregateSeverity(RoleAgentFactRows.AggregateRow row) {
        String cat = normalizeLower(row.category());
        String val = row.value() == null ? "" : row.value().trim().toUpperCase(Locale.ROOT);
        if (row.count() <= 0) {
            return BusinessDashboardView.HIGHLIGHT_LOW;
        }
        if ("student_without_school".equals(cat) || "student_without_coach".equals(cat)
                || "stale_enrollment".equals(cat) || "stale_enrollment_total".equals(cat)
                || "ai_failure_total".equals(cat)
                || "FAILED".equals(val) || "ERROR".equals(val) || "MISSING".equals(val) || "TIMEOUT".equals(val)) {
            return BusinessDashboardView.HIGHLIGHT_HIGH;
        }
        if ("PENDING".equals(val) || "DEGRADED".equals(val) || "REJECTED".equals(val)
                || ("ai_degraded".equals(cat) && !"NORMAL".equals(val) && !"0".equals(val) && !"NONE".equals(val))
                || "ai_degraded_total".equals(cat)) {
            return BusinessDashboardView.HIGHLIGHT_MEDIUM;
        }
        return BusinessDashboardView.HIGHLIGHT_LOW;
    }

    private static boolean isPositiveValue(String value) {
        if (value == null) {
            return false;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        return "ACTIVE".equals(upper) || "APPROVED".equals(upper) || "PASSED".equals(upper)
                || "SUCCEEDED".equals(upper) || "SUCCESS".equals(upper) || "NORMAL".equals(upper)
                || "COMPLETED".equals(upper) || "READY".equals(upper) || "INDEXED".equals(upper)
                || "ENABLED".equals(upper) || "1".equals(upper);
    }

    private static String aggregateDisplayName(RoleAgentFactRows.AggregateRow row) {
        return AggregateLabelCatalog.displayAggregateNameForDashboard(row);
    }

    private static String categoryLabel(String category) {
        return AggregateLabelCatalog.displayCategory(category);
    }

    private static String valueLabel(String category, String value) {
        return AggregateLabelCatalog.displayValue(category, value);
    }

    private static boolean isRateValue(String value) {
        return value != null && value.trim().endsWith("%");
    }

    private static String highlightLabel(String level, String high, String medium, String low) {
        return switch (level) {
            case BusinessDashboardView.HIGHLIGHT_HIGH -> high;
            case BusinessDashboardView.HIGHLIGHT_MEDIUM -> medium;
            default -> low;
        };
    }

    private static List<BusinessDashboardView.HighlightItem> sortAndLimitHighlights(List<RankedHighlight> ranked) {
        return ranked.stream()
                .sorted(Comparator.comparingInt((RankedHighlight h) -> LEVEL_RANK.getOrDefault(h.level(), 2))
                        .thenComparingInt(RankedHighlight::sequence))
                .limit(MAX_HIGHLIGHTS)
                .map(RankedHighlight::item)
                .toList();
    }

    private static String pickHeadline(String verifiedHeadline, String deterministicFallback) {
        if (verifiedHeadline != null && !verifiedHeadline.isBlank()) {
            return RoleAgentSensitiveDataPolicy.redactModelText(verifiedHeadline).trim();
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(deterministicFallback).trim();
    }

    private static List<String> resolveStudentPlainActions(List<String> verified, List<String> fallback) {
        List<String> chosen = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (verified != null) {
            for (String item : verified) {
                if (item != null && !item.isBlank()) {
                    String clean = RoleAgentSensitiveDataPolicy.redactModelText(item).trim();
                    if (seen.add(clean)) {
                        chosen.add(clean);
                    }
                    if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                        return List.copyOf(chosen);
                    }
                }
            }
        }
        if (fallback != null) {
            for (String item : fallback) {
                if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                    break;
                }
                if (item != null && !item.isBlank()) {
                    String clean = RoleAgentSensitiveDataPolicy.redactModelText(item).trim();
                    if (seen.add(clean)) {
                        chosen.add(clean);
                    }
                }
            }
        }
        return List.copyOf(chosen);
    }

    private static List<String> resolvePlainActions(List<String> verified, List<String> fallback) {
        List<String> chosen = new ArrayList<>();
        if (verified != null) {
            for (String item : verified) {
                if (item != null && !item.isBlank()) {
                    chosen.add(RoleAgentSensitiveDataPolicy.redactModelText(item).trim());
                    if (chosen.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                        return List.copyOf(chosen);
                    }
                }
            }
        }
        if (!chosen.isEmpty()) {
            return List.copyOf(chosen);
        }
        return fallback == null ? List.of() : fallback.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> RoleAgentSensitiveDataPolicy.redactModelText(s).trim())
                .limit(BusinessDashboardView.MAX_PLAIN_ACTIONS)
                .toList();
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank()) {
            return "未命名对象";
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(name).trim();
    }

    private static String normalizeLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String formatDoubleVerbatim(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        BigDecimal bd = BigDecimal.valueOf(value)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        if (bd.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return bd.toPlainString();
    }

    private static double ratio(long part, long total) {
        if (part <= 0 || total <= 0) {
            return 0.0;
        }
        return BigDecimal.valueOf((double) part / (double) total)
                .setScale(4, RoundingMode.HALF_UP)
                .doubleValue();
    }

    private record RankedHighlight(int sequence, String level, BusinessDashboardView.HighlightItem item) {
    }
}
