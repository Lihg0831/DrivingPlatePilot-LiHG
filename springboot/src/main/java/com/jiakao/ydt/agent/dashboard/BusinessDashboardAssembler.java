package com.jiakao.ydt.agent.dashboard;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

    private static final Map<String, String> CATEGORY_LABELS = Map.ofEntries(
            Map.entry("school_onboarding", "驾校入驻"),
            Map.entry("coach_onboarding", "教练入驻"),
            Map.entry("student_onboarding", "学员入驻"),
            Map.entry("student_enrollment", "学员报名"),
            Map.entry("school_count", "驾校数量"),
            Map.entry("coach_count", "教练数量"),
            Map.entry("user_count", "用户数量"),
            Map.entry("enrollment_status", "报名状态"),
            Map.entry("appointment_status", "预约状态"),
            Map.entry("exam_status", "考试状态"),
            Map.entry("training_subject", "培训科目"),
            Map.entry("question_count", "题目数量"),
            Map.entry("student_without_school", "未绑定驾校学员"),
            Map.entry("student_without_coach", "未绑定教练学员"),
            Map.entry("stale_enrollment", "长期未更新报名"),
            Map.entry("stale_enrollment_total", "长期未更新报名总数"),
            Map.entry("rag_index_status", "知识库索引状态"),
            Map.entry("ai_degraded", "AI 降级"),
            Map.entry("ai_request_status", "AI 请求状态"),
            Map.entry("enrollment_total", "报名总数"),
            Map.entry("ai_request_total", "AI 调用总量"),
            Map.entry("ai_failure_total", "AI 失败总量"),
            Map.entry("ai_degraded_total", "AI 降级总量"),
            Map.entry("ai_failure_rate", "AI 失败率"),
            Map.entry("ai_degraded_rate", "AI 降级率"),
            Map.entry("enrollment_approval_rate", "报名通过率"),
            Map.entry("enrollment_non_approved_rate", "报名未通过率"),
            Map.entry("enrollment_non_approved_total", "报名未通过数"),
            Map.entry("enrollment_pending_rate", "待审核占比"),
            Map.entry("enrollment_rejected_rate", "驳回占比"));

    private static final Map<String, String> VALUE_LABELS = Map.ofEntries(
            Map.entry("ACTIVE", "正常"),
            Map.entry("NORMAL", "正常"),
            Map.entry("INACTIVE", "停用"),
            Map.entry("DISABLED", "已停用"),
            Map.entry("CLOSED", "关闭"),
            Map.entry("OPEN", "开放"),
            Map.entry("ENABLED", "已启用"),
            Map.entry("PENDING", "待审核"),
            Map.entry("RUNNING", "运行中"),
            Map.entry("SUBMITTED", "已提交"),
            Map.entry("APPROVED", "已通过"),
            Map.entry("CANCELLED", "已取消"),
            Map.entry("COMPLETED", "已完成"),
            Map.entry("SUCCESS", "成功"),
            Map.entry("SUCCEEDED", "成功"),
            Map.entry("PASSED", "已通过"),
            Map.entry("FAILED", "失败"),
            Map.entry("REJECTED", "已驳回"),
            Map.entry("ERROR", "异常"),
            Map.entry("TIMEOUT", "超时"),
            Map.entry("DEGRADED", "已降级"),
            Map.entry("MISSING", "缺失"),
            Map.entry("PARTIAL", "部分完成"),
            Map.entry("READY", "就绪"),
            Map.entry("INDEXED", "已索引"),
            Map.entry("ALL", "合计"),
            Map.entry("STUDENT", "学员"),
            Map.entry("COACH", "教练"),
            Map.entry("SCHOOL", "驾校"),
            Map.entry("ADMIN", "管理员"),
            Map.entry("SUBJECT1", "科目一"),
            Map.entry("SUBJECT2", "科目二"),
            Map.entry("SUBJECT3", "科目三"),
            Map.entry("SUBJECT4", "科目四"),
            Map.entry("失败", "失败"));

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
        boolean noData = !hasHistory && wrongCount == 0;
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
                            subjectName + "暂无模拟考试与错题记录，建议先完成1次全真模拟了解薄弱项"));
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

        // 5. Plain actions (<= 3)
        List<String> actions = resolvePlainActions(verifiedPlainActions,
                deterministicStudentActions(subjectName, noData, examStats, wrongBook, degraded));

        return new BusinessDashboardView(badge, cards, charts, highlights, actions);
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

        boolean noData = facts == null
                || (agentType == RoleAgentType.ADMIN_GOVERNANCE ? facts.aggregates().isEmpty() : facts.isEmpty())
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
            ranked.add(new RankedHighlight(seq++, level, new BusinessDashboardView.HighlightItem(
                    title,
                    level,
                    highlightLabel(level, "高风险", "需复核", "常规观察"),
                    "当前统计数量 " + row.count() + " 条",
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
        String defaultHeadline = switch (agentType) {
            case COACH_TEACHING -> "当前名下暂无可分析的学员记录，待学员产生练习或约练记录后再查看";
            case SCHOOL_OPERATION -> "当前驾校范围内暂无可分析的运营数据，待业务记录产生后再查看";
            case ADMIN_GOVERNANCE -> "当前平台范围内暂无可分析的聚合数据";
        };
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

        for (String preferred : preferredCategories) {
            for (RoleAgentFactRows.AggregateRow row : rows) {
                if (used.contains(row)) {
                    continue;
                }
                if (preferred.equalsIgnoreCase(row.category())) {
                    selected.add(row);
                    used.add(row);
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
        String valLabel = valueLabel(row.value());
        boolean isRate = isRateValue(row.value());
        String displayValue = isRate ? row.value().replace("%", "") : String.valueOf(row.count());
        String unit = isRate ? "%" : "条";
        String label = isRate || "ALL".equalsIgnoreCase(row.value())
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
            items.add(new BusinessDashboardView.ChartItem(
                    label, row.count(), "条", ratio(row.count(), denom), tone));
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
            actions.add("先完成1次" + subjectName + "全真模拟考试，定位薄弱章节");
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
            parts.add("考试状态：" + valueLabel(row.latestExamStatus()));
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
                || "ai_degraded".equals(cat) || "ai_degraded_total".equals(cat)) {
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
                || "COMPLETED".equals(upper) || "READY".equals(upper) || "INDEXED".equals(upper);
    }

    private static String aggregateDisplayName(RoleAgentFactRows.AggregateRow row) {
        String cat = categoryLabel(row.category());
        String val = valueLabel(row.value());
        if (val.isEmpty() || "合计".equals(val)) {
            return cat;
        }
        return cat + "：" + val;
    }

    private static String categoryLabel(String category) {
        if (category == null || category.isBlank()) {
            return "聚合指标";
        }
        return CATEGORY_LABELS.getOrDefault(normalizeLower(category), category.trim());
    }

    private static String valueLabel(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String trimmed = value.trim();
        return VALUE_LABELS.getOrDefault(trimmed.toUpperCase(Locale.ROOT), trimmed);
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
        BigDecimal bd = BigDecimal.valueOf(value).stripTrailingZeros();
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
