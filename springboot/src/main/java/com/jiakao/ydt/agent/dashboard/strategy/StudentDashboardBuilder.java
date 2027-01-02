package com.jiakao.ydt.agent.dashboard.strategy;

import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Student dashboard builder (v1 and v2).
 */
public final class StudentDashboardBuilder {

    public BusinessDashboardView assembleV1(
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

        List<BusinessDashboardView.MetricCard> cards = new ArrayList<>(4);
        String trendHint = hasHistory
                ? (examStats.trend() != null && !examStats.trend().isBlank() && !"数据不足".equals(examStats.trend())
                ? "近期趋势：" + examStats.trend() : "模拟考试统计")
                : "暂无模拟考试记录";
        cards.add(new BusinessDashboardView.MetricCard(
                "exam_count", "模拟次数", String.valueOf(examCount), "次",
                hasHistory ? BusinessDashboardView.TONE_INFO : BusinessDashboardView.TONE_NEUTRAL,
                trendHint));

        String avgVal = hasHistory ? DashboardAssemblerSupport.formatDoubleVerbatim(examStats.averageScore()) : "暂无";
        String avgTone = !hasHistory ? BusinessDashboardView.TONE_NEUTRAL
                : (examStats.averageScore() >= 90.0 ? BusinessDashboardView.TONE_GOOD
                : (examStats.averageScore() >= 80.0 ? BusinessDashboardView.TONE_WARNING : BusinessDashboardView.TONE_DANGER));
        String avgHint = !hasHistory ? "完成模拟考后展示"
                : (examStats.latestScore() != null ? "最近一次 " + examStats.latestScore() + " 分" : "及格线 90 分");
        cards.add(new BusinessDashboardView.MetricCard(
                "average_score", "平均分", avgVal, hasHistory ? "分" : "", avgTone, avgHint));

        String passVal = hasHistory ? DashboardAssemblerSupport.formatDoubleVerbatim(examStats.passRate()) : "暂无";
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

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromCountMap("薄弱章节错题分布", wrongBook.chapterCounts(), "题"));
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromCountMap("错题题型分布", wrongBook.typeCounts(), "题"));
        }

        List<BusinessDashboardView.HighlightItem> highlights = new ArrayList<>();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            int added = 0;
            for (Map.Entry<String, Integer> entry : DashboardAssemblerSupport.sortedCountEntries(wrongBook.chapterCounts())) {
                int count = entry.getValue();
                String level = count >= 10 ? BusinessDashboardView.HIGHLIGHT_HIGH
                        : (count >= 4 ? BusinessDashboardView.HIGHLIGHT_MEDIUM : BusinessDashboardView.HIGHLIGHT_LOW);
                String levelLabel = DashboardAssemblerSupport.highlightLabel(level, "重点攻克", "优先巩固", "日常复习");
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

        BusinessDashboardView.StatusBadge badge;
        if (noData) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_NO_DATA,
                    "暂无练习记录",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            subjectName + "暂无模拟考试与错题记录，建议先完成一次全真模拟了解薄弱项"));
        } else if (hasHistory && (examStats.averageScore() < 80.0 || examStats.passRate() < 60.0)) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    "需要重点补强",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            subjectName + "模拟平均分" + avgVal + "分、通过率" + passVal + "%，建议先攻克薄弱章节错题"));
        } else if ((hasHistory && examStats.averageScore() < 90.0) || wrongCount > 0) {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    "需要巩固薄弱项",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            subjectName + (hasHistory ? "模拟平均分" + avgVal + "分，" : "")
                                    + "建议按错题集中度逐章复练巩固"));
        } else {
            badge = new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "备考状态良好",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            subjectName + "模拟成绩稳定达标，保持常规复习节奏即可"));
        }

        List<String> actions = DashboardAssemblerSupport.resolveStudentPlainActions(verifiedPlainActions,
                deterministicStudentActions(subjectName, noData, examStats, wrongBook, degraded));

        return new BusinessDashboardView(badge, cards, charts, highlights, actions);
    }

    public BusinessDashboardView assembleV2(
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
        String avgVal = hasHistory ? DashboardAssemblerSupport.formatDoubleVerbatim(examStats.averageScore()) : "暂无";
        String passVal = hasHistory ? DashboardAssemblerSupport.formatDoubleVerbatim(examStats.passRate()) : "暂无";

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

        List<BusinessDashboardView.ChartSeries> charts = new ArrayList<>();
        if (examStats != null && examStats.recentExamPoints().size() >= 2) {
            charts.add(buildScoreTrendSeries(examStats.recentExamPoints()));
        }
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromCountMap("薄弱章节错题分布", wrongBook.chapterCounts(), "题"));
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            charts.add(DashboardAssemblerSupport.horizontalBarFromCountMap("错题题型分布", wrongBook.typeCounts(), "题"));
        }

        Set<String> overlapChapters = new LinkedHashSet<>(diagnostic.highRiskOverlapChapters());
        List<BusinessDashboardView.HighlightItem> highlights =
                buildStudentV2Highlights(subject, wrongBook, examStats, overlapChapters);

        BusinessDashboardView.StatusBadge badge = buildStudentV2StatusBadge(
                subjectName, readiness, daysToExam, budget, verifiedHeadline);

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

        List<String> actions = DashboardAssemblerSupport.resolveStudentPlainActions(verifiedPlainActions,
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
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline,
                            subjectName + "暂无模拟与错题记录，建议先完成 1 套全真模拟并按每日 "
                                    + budget.dailyTotalQuestions() + " 题起步"
                                    + (daysToExam != null ? "（距考 " + daysToExam + " 天）" : "")));
            case NEEDS_FOUNDATION -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_WARNING,
                    sprint ? "冲刺补强" : "基础筑牢",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, planSummary + "，优先攻克薄弱章节与高频错题"));
            case CONSOLIDATING -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_ATTENTION,
                    sprint ? "冲刺查漏" : "查漏补缺",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, planSummary + "，聚焦顽固错题与稳定达标"));
            case EXAM_READY -> new BusinessDashboardView.StatusBadge(
                    BusinessDashboardView.LEVEL_GOOD,
                    "备考稳态",
                    DashboardAssemblerSupport.pickHeadline(verifiedHeadline, planSummary + "，保持模拟手感与错题复盘即可"));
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
            return switch (profile.learningStage()) {
                case 1 -> "当前科目一阶段";
                case 2 -> "当前科目二阶段";
                case 3 -> "当前科目三阶段";
                case 4 -> "当前科目四阶段";
                case 5 -> "当前已结业阶段";
                default -> "当前" + subjectName + "阶段";
            };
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
                String levelLabel = DashboardAssemblerSupport.highlightLabel(level, "重点攻克", "优先巩固", "日常复习");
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
                ? List.of() : DashboardAssemblerSupport.sortedCountEntries(wrongBook.chapterCounts());
        if (!sortedChapters.isEmpty()) {
            Map.Entry<String, Integer> top = sortedChapters.get(0);
            actions.add("先复练「" + top.getKey() + "」" + top.getValue() + "道错题并核对错因");
        } else if (stats != null && !stats.weakChapters().isEmpty()) {
            actions.add("先复习「" + stats.weakChapters().get(0) + "」薄弱章节的核心考点");
        }
        List<Map.Entry<String, Integer>> sortedTypes = wrongBook == null
                ? List.of() : DashboardAssemblerSupport.sortedCountEntries(wrongBook.typeCounts());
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
}
