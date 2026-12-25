package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.ChapterSanitizer;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 全四角色确定性骨架 + Fact-ID 权威数值回填渲染器（AC-FG-02 / AC-FG-04）。
 *
 * <p>严格沿用 {@code StructuredAuthorContract} 的权威二级标题与顺序，
 * 所有关键统计数值均由服务端确定性回填（含 {@code [依据：...]} 徽章），
 * LLM 仅负责业务归因解读与可执行建议，彻底根除数值误差引起的假降级。</p>
 */
@Component
public class FactGroundedReportComposer {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // ------------------------------------------------------------------
    // ADMIN (6 canonical headings)
    // ------------------------------------------------------------------

    public String composeAdmin(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle bundle,
            AdminGovernanceReport report,
            FactCatalog catalog,
            InsightSafetyGate.SanitizedInsights insights) {
        RoleAgentAnalysisType effectiveType = analysisType == null ? RoleAgentAnalysisType.PLATFORM_PULSE : analysisType;
        InsightSafetyGate.SanitizedInsights safe = insights == null ? InsightSafetyGate.SanitizedInsights.empty("") : insights;
        int periodDays = report != null ? report.periodDays() : (catalog != null ? catalog.periodDays() : 90);

        StringBuilder sb = new StringBuilder();

        // 1. 治理结论
        sb.append("## 治理结论\n\n");
        if (!safe.headline().isBlank()) {
            sb.append("**").append(ensurePeriod(safe.headline())).append("**\n\n");
        } else {
            sb.append("**").append(defaultAdminConclusion(effectiveType, report)).append("**\n\n");
        }
        if (!safe.focusAnswer().isBlank()) {
            sb.append("针对本次关注重点：").append(ensurePeriod(safe.focusAnswer())).append("\n\n");
        }
        sb.append(buildAdminMetricSummaryLine(effectiveType, report, catalog)).append("\n\n");

        // 2. 风险分级
        sb.append("## 风险分级\n\n");
        if (report != null && !report.findings().isEmpty()) {
            for (AdminGovernanceReport.AdminFinding f : report.findings()) {
                sb.append("- **[").append(severityLabel(f.severity())).append("] ")
                        .append(f.title()).append("**（").append(f.metricText()).append("）：")
                        .append(ensurePeriod(f.reason())).append("\n");
            }
        } else {
            sb.append("- **[正常观察]** 当前统计窗口内未监测到超阈值平台异常项，各核心指标运转平稳。\n");
        }
        if (!safe.insights().isEmpty()) {
            sb.append("\n**深度归因解读**：\n");
            for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
                sb.append("- **").append(item.title()).append("**");
                String cite = formatCitations(item.citedFacts());
                if (!cite.isEmpty()) {
                    sb.append(" ").append(cite);
                }
                sb.append("：").append(ensurePeriod(item.analysis())).append("\n");
            }
        }
        sb.append("\n");

        // 3. 证据来源
        sb.append("## 证据来源\n\n");
        if (catalog != null && !catalog.entries().isEmpty()) {
            for (FactEntry e : catalog.entries().stream().limit(14).toList()) {
                sb.append("- [").append(e.factId()).append("] ").append(e.domain())
                        .append("：").append(e.citationText()).append("\n");
            }
        } else {
            sb.append("- 本次分析基于平台聚合事实快照生成，不包含个人明细记录。\n");
        }
        sb.append("\n");

        // 4. 建议处置
        sb.append("## 建议处置\n\n");
        List<String> actionSteps = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
            if (!item.action().isBlank()) {
                String cite = formatCitations(item.citedFacts());
                String line = "**" + item.title() + "**" + (cite.isEmpty() ? "" : " " + cite)
                        + "：" + ensurePeriod(item.action());
                if (dedup.add(line)) {
                    actionSteps.add(line);
                }
            }
        }
        for (String pa : safe.plainActions()) {
            String clean = ensurePeriod(pa);
            if (dedup.add(clean)) {
                actionSteps.add(clean);
            }
        }
        if (actionSteps.isEmpty() && report != null) {
            for (AdminGovernanceReport.AdminFinding f : report.findings().stream().limit(4).toList()) {
                String line = "**" + f.title() + "**：" + ensurePeriod(f.recommendedAction());
                if (dedup.add(line)) {
                    actionSteps.add(line);
                }
            }
        }
        if (actionSteps.isEmpty()) {
            actionSteps.add("保持常规周期巡检，持续跟踪驾校报名审批、实操预约与 AI 运行指标波动。");
            actionSteps.add("定期复核数据完整性与知识库索引状态，确保各项业务统计口径一致。");
        }
        for (int i = 0; i < actionSteps.size(); i++) {
            sb.append(i + 1).append(". ").append(actionSteps.get(i)).append("\n");
        }
        sb.append("\n");

        // 5. 数据覆盖范围
        sb.append("## 数据覆盖范围\n\n");
        String asOfText = (report != null && report.dataAsOf() != null)
                ? report.dataAsOf().format(TS_FMT)
                : (catalog != null && catalog.dataAsOf() != null ? catalog.dataAsOf().format(TS_FMT) : "当前实时快照");
        int rawCount = report != null ? report.rawAggregateCount()
                : (bundle == null ? 0 : bundle.aggregates().size());
        sb.append("- **分析类型与周期**：").append(adminTypeLabel(effectiveType))
                .append("，统计窗口近 ").append(periodDays).append(" 天，数据截止 ").append(asOfText).append("。\n");
        sb.append("- **覆盖粒度**：平台汇总级聚合指标（共 ").append(rawCount)
                .append(" 条聚合统计项，不含任何学员或教练个人明细）。\n");
        if (report != null && report.staleThresholdDays() != null) {
            sb.append("- **滞留判定口径**：长期未更新报名按固定 ").append(report.staleThresholdDays()).append(" 天阈值判定。\n");
        }
        sb.append("\n");

        // 6. AI 治理检查中与本次编排自身相关的观察
        sb.append("## AI 治理检查中与本次编排自身相关的观察\n\n");
        sb.append("- 本次报告采用只读聚合事实采集与权威数值确定性回填机制，关键数量、比率与阈值均由服务端实时核定，仅做只读治理建议，不执行任何写库或状态变更操作。\n");
        if (report != null && report.metric("ai_request_total").isPresent()) {
            sb.append("- 同期平台 AI 治理快照：AI 调用总量 ")
                    .append(formatDerivedMetric(report.metric("ai_request_total").get()));
            if (report.metric("ai_failure_total").isPresent()) {
                sb.append("，AI 失败总量 ").append(formatDerivedMetric(report.metric("ai_failure_total").get()));
            }
            if (report.metric("ai_degraded_total").isPresent()) {
                sb.append("，AI 降级总量 ").append(formatDerivedMetric(report.metric("ai_degraded_total").get()));
            }
            sb.append("。\n");
        } else {
            sb.append("- 管理员可通过上方「运行诊断可视化」页签查看本次任务的逐节点耗时、模型配置来源与 Token 账本。");
        }

        return finalizeMarkdown(sb.toString());
    }

    // ------------------------------------------------------------------
    // STUDENT v2 (6 canonical headings)
    // ------------------------------------------------------------------

    public String composeStudentV2(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal,
            FactCatalog catalog,
            InsightSafetyGate.SanitizedInsights insights) {
        InsightSafetyGate.SanitizedInsights safe = insights == null ? InsightSafetyGate.SanitizedInsights.empty("") : insights;
        String subjectName = subject == 4 ? "科目四" : "科目一";
        StringBuilder sb = new StringBuilder();

        // 1. 学情诊断与现状定位
        sb.append("## 学情诊断与现状定位\n\n");
        if (!safe.headline().isBlank()) {
            sb.append("**").append(ensurePeriod(safe.headline())).append("**\n\n");
        }
        sb.append("- **当前定位**：").append(subjectName)
                .append("处于「").append(diagnostic.readinessLevel().label()).append("」阶段，时间紧迫度为「")
                .append(diagnostic.timePressure().label()).append("」");
        if (diagnostic.daysToExam() != null) {
            sb.append("（距目标考试约 ").append(diagnostic.daysToExam()).append(" 天）");
        }
        sb.append("。\n");
        if (snapshot.examStats() != null && snapshot.examStats().hasHistory()) {
            sb.append("- **模拟成绩表现**：已完成模拟考试 ").append(snapshot.examStats().examCount())
                    .append(" 次，平均分 ").append(formatDecimal(snapshot.examStats().averageScore()))
                    .append(" 分，最近一次 ").append(snapshot.examStats().latestScore())
                    .append(" 分，及格率 ").append(formatDecimal(snapshot.examStats().passRate()))
                    .append("%，趋势「").append(snapshot.examStats().trend()).append("」。\n");
        } else {
            sb.append("- **模拟成绩表现**：当前尚未完成全真模拟记录，建议先完成 1 次诊断模考建立基线。\n");
        }
        sb.append("- **答题节奏判断**：").append(diagnostic.paceDiagnosis().label());
        if (diagnostic.averageSecondsPerQuestion() != null) {
            sb.append("（平均约 ").append(diagnostic.averageSecondsPerQuestion()).append(" 秒/题）");
        }
        sb.append("。\n\n");

        // 2. 针对你的备考要求
        sb.append("## 针对你的备考要求\n\n");
        if (!safe.focusAnswer().isBlank()) {
            sb.append(ensurePeriod(safe.focusAnswer())).append("\n\n");
        } else {
            sb.append("结合你的备考目标与可用时间，已为你测算每日 ")
                    .append(budget.dailyMinutes()).append(" 分钟、").append(budget.dailyTotalQuestions())
                    .append(" 题（").append(budget.paceChineseLabel()).append("节奏）的可执行学习方案。\n\n");
        }
        if (sanitizedGoal != null && !sanitizedGoal.isBlank()) {
            sb.append("- **本次诉求**：").append(sanitizedGoal).append("\n");
        }
        sb.append("- **日均投入配额**：每日 ").append(budget.dailyMinutes()).append(" 分钟，总题量 ")
                .append(budget.dailyTotalQuestions()).append(" 题（错题复练 ")
                .append(budget.dailyWrongReviewQuota()).append(" 题 + 专项巩固 ")
                .append(budget.dailyTargetedPracticeQuota()).append(" 题），每周全真模拟 ")
                .append(budget.mockExamsPerWeek()).append(" 次，及格线 ")
                .append(budget.targetPassScore()).append(" 分、稳妥线 ")
                .append(budget.targetSafeScore()).append(" 分。\n\n");

        // 3. 薄弱环节深度拆解
        sb.append("## 薄弱环节深度拆解\n\n");
        if (snapshot.wrongBook() != null) {
            sb.append("- **错题总体概况**：累计错题 ").append(snapshot.wrongBook().questionCount())
                    .append(" 道（累计出错 ").append(snapshot.wrongBook().totalWrongTimes())
                    .append(" 次），顽固错题 ").append(diagnostic.stubbornWrongCount()).append(" 道。\n");
            if (!snapshot.wrongBook().chapterCounts().isEmpty()) {
                String chapterDist = snapshot.wrongBook().chapterCounts().entrySet().stream()
                        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .limit(5)
                        .map(e -> e.getKey() + "（" + e.getValue() + " 道）")
                        .collect(Collectors.joining("、"));
                sb.append("- **高频薄弱章节**：").append(chapterDist).append("。\n");
            }
            if (!diagnostic.highRiskOverlapChapters().isEmpty()) {
                sb.append("- **高危交集章节**：").append(String.join("、", diagnostic.highRiskOverlapChapters()))
                        .append("（同时命中错题与收藏/笔记标记）。\n");
            }
        }
        for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
            sb.append("- **").append(item.title()).append("**");
            String cite = formatCitations(item.citedFacts());
            if (!cite.isEmpty()) {
                sb.append(" ").append(cite);
            }
            sb.append("：").append(ensurePeriod(item.analysis())).append("\n");
        }
        sb.append("\n");

        // 4. 分阶段量化备考排期
        sb.append("## 分阶段量化备考排期\n\n");
        for (StudentPlanBudget.PlanStage stage : budget.stages()) {
            sb.append("- **").append(stage.phaseLabel()).append("**");
            if (stage.startDay() != null && stage.endDay() != null) {
                sb.append("（第 ").append(stage.startDay()).append("-").append(stage.endDay()).append(" 天）");
            }
            sb.append("：重点").append(stage.focus()).append("；里程碑：").append(ensurePeriod(stage.milestone())).append("\n");
        }
        sb.append("\n");

        // 5. 专项练习与防丢分技巧
        sb.append("## 专项练习与防丢分技巧\n\n");
        boolean wroteTip = false;
        for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
            if (!item.action().isBlank()) {
                sb.append("- **").append(item.title()).append("**：").append(ensurePeriod(item.action())).append("\n");
                wroteTip = true;
            }
        }
        if (!wroteTip) {
            sb.append("- 优先按薄弱章节逐章清零错题本，每做完一组即核对易混关键词（如限速、让行、记分分值）。\n");
            sb.append("- 全真模拟时控制审题节奏，避免快答漏看“错误/不得/禁止”等反向题干关键词。\n");
        }
        sb.append("\n");

        // 6. 下一步行动
        sb.append("## 下一步行动\n\n");
        List<String> steps = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        for (String pa : safe.plainActions()) {
            String clean = ensurePeriod(pa);
            if (dedup.add(clean)) {
                steps.add(clean);
            }
        }
        if (steps.isEmpty()) {
            steps.add("立即前往错题本，按每日 " + budget.dailyWrongReviewQuota() + " 题配额优先复练高频薄弱章节。");
            steps.add("结合每日 " + budget.dailyTargetedPracticeQuota() + " 题专项练习，巩固易错题型并记录易混考点。");
            steps.add("按每周 " + budget.mockExamsPerWeek() + " 次节奏完成全真模拟，稳步冲击 " + budget.targetSafeScore() + " 分以上。");
        }
        for (int i = 0; i < steps.size(); i++) {
            sb.append(i + 1).append(". ").append(steps.get(i)).append("\n");
        }

        return finalizeMarkdown(sb.toString());
    }

    // ------------------------------------------------------------------
    // COACH v2 (4 canonical headings)
    // ------------------------------------------------------------------

    public String composeCoachV2(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            FactCatalog catalog,
            InsightSafetyGate.SanitizedInsights insights) {
        InsightSafetyGate.SanitizedInsights safe = insights == null ? InsightSafetyGate.SanitizedInsights.empty("") : insights;
        StringBuilder sb = new StringBuilder();

        // 1. 名下学员整体画像
        sb.append("## 名下学员整体画像\n\n");
        if (!safe.headline().isBlank()) {
            sb.append("**").append(ensurePeriod(safe.headline())).append("**\n\n");
        }
        if (!safe.focusAnswer().isBlank()) {
            sb.append("针对本次关注重点：").append(ensurePeriod(safe.focusAnswer())).append("\n\n");
        }
        StringBuilder stageText = new StringBuilder();
        report.stageDistribution().forEach((stage, cnt) -> {
            if (cnt != null && cnt > 0) {
                if (!stageText.isEmpty()) stageText.append("、");
                stageText.append(CoachStudentDetailFacts.stageChineseLabel(stage)).append(cnt).append("人");
            }
        });
        sb.append("本次统计覆盖名下在册学员 ").append(report.totalStudents()).append(" 人")
                .append(stageText.isEmpty() ? "" : "（" + stageText + "）")
                .append("，其中高风险待提醒 ").append(report.highCount())
                .append(" 人、需留意 ").append(report.mediumCount())
                .append(" 人、进展良好 ").append(report.normalCount())
                .append(" 人；模考未达标 ").append(report.mockUnqualifiedCount())
                .append(" 人、实考复考受阻 ").append(report.repeatExamBlockedCount())
                .append(" 人、长期停滞 ").append(report.stalledCount()).append(" 人。\n\n");

        // 2. 不合格与高风险学员诊断
        sb.append("## 不合格与高风险学员诊断\n\n");
        List<CoachStudentMonitorEngine.StudentFinding> badList = report.findings().stream()
                .filter(CoachStudentMonitorEngine.StudentFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            sb.append("- 当前名下全部 ").append(report.totalStudents())
                    .append(" 名学员均未触发复考受阻、模考未达标或长期停滞预警，整体学习推进稳定。\n");
        } else {
            for (CoachStudentMonitorEngine.StudentFinding f : badList) {
                sb.append("- **").append(f.student().displayName())
                        .append("（").append(f.student().stageLabel()).append(" · ")
                        .append(severityLabel(f.highestSeverity())).append("）**：")
                        .append(ensurePeriod(f.combinedReason())).append("\n");
            }
        }
        if (!safe.insights().isEmpty()) {
            sb.append("\n**带教归因观察**：\n");
            for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
                sb.append("- **").append(item.title()).append("**");
                String cite = formatCitations(item.citedFacts());
                if (!cite.isEmpty()) {
                    sb.append(" ").append(cite);
                }
                sb.append("：").append(ensurePeriod(item.analysis())).append("\n");
            }
        }
        sb.append("\n");

        // 3. 理论与实操分类带教方案
        sb.append("## 理论与实操分类带教方案\n\n");
        boolean wroteGuidance = false;
        for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
            if (!item.action().isBlank()) {
                String cite = formatCitations(item.citedFacts());
                sb.append("- **").append(item.title()).append("**")
                        .append(cite.isEmpty() ? "" : " " + cite)
                        .append("：").append(ensurePeriod(item.action())).append("\n");
                wroteGuidance = true;
            }
        }
        if (!wroteGuidance) {
            sb.append("- **理论备考学员（科目一/科目四）**：督促先清理错题本，再连续完成全真模拟稳过 90 分。\n");
            sb.append("- **实操及复考学员（科目二/科目三）**：先复盘失分环节并安排针对性练车，再评估约考时机。\n");
            sb.append("- **长期停滞学员**：主动沟通学习阻碍，协助恢复规律刷题与练车出勤节奏。\n");
        }
        sb.append("\n");

        // 4. 下一步跟进与提醒计划
        sb.append("## 下一步跟进与提醒计划\n\n");
        List<String> steps = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        for (String pa : safe.plainActions()) {
            String clean = ensurePeriod(pa);
            if (dedup.add(clean)) {
                steps.add(clean);
            }
        }
        if (steps.isEmpty()) {
            steps.add("在上方重点学员名单中点击「发送提醒」，第一时间督促高风险学员开展针对性复练或复盘。");
            steps.add("核对临考学员近 14 天练车记录与模拟成绩，及时补充考前强化指导。");
            steps.add("持续观察顶栏实时预警动态与后续成绩变化，动态调整分层带教重点。");
        }
        for (int i = 0; i < steps.size(); i++) {
            sb.append(i + 1).append(". ").append(steps.get(i)).append("\n");
        }

        return finalizeMarkdown(sb.toString());
    }

    // ------------------------------------------------------------------
    // SCHOOL v2 (4 canonical headings)
    // ------------------------------------------------------------------

    public String composeSchoolV2(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            FactCatalog catalog,
            InsightSafetyGate.SanitizedInsights insights) {
        InsightSafetyGate.SanitizedInsights safe = insights == null ? InsightSafetyGate.SanitizedInsights.empty("") : insights;
        StringBuilder sb = new StringBuilder();

        // 1. 本校运营与教学总览
        sb.append("## 本校运营与教学总览\n\n");
        if (!safe.headline().isBlank()) {
            sb.append("**").append(ensurePeriod(safe.headline())).append("**\n\n");
        }
        if (!safe.focusAnswer().isBlank()) {
            sb.append("针对本次关注重点：").append(ensurePeriod(safe.focusAnswer())).append("\n\n");
        }
        String avgStarsText = report.schoolAverageStars() == null
                ? "暂无评价记录"
                : formatDecimal(report.schoolAverageStars()) + " 星";
        sb.append("本校当前共有在职教练 ").append(report.totalCoaches())
                .append(" 名、在训学员 ").append(report.totalActiveStudents())
                .append(" 人（待分配教练 ").append(snapshot.unassignedStudentCount())
                .append(" 人），全校教练平均评价 ").append(avgStarsText)
                .append("；其中高风险预警教练 ").append(report.highCount())
                .append(" 名、需留意 ").append(report.mediumCount())
                .append(" 名、达标良好 ").append(report.normalCount()).append(" 名。\n\n");

        // 2. 预警教练多维诊断
        sb.append("## 预警教练多维诊断\n\n");
        List<SchoolCoachMonitorEngine.CoachFinding> badList = report.findings().stream()
                .filter(SchoolCoachMonitorEngine.CoachFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            sb.append("- 当前本校全部 ").append(report.totalCoaches())
                    .append(" 名在职教练在学员评价、在训规模与带教推进方面均表现达标。\n");
        } else {
            for (SchoolCoachMonitorEngine.CoachFinding f : badList) {
                sb.append("- **").append(f.coach().displayName())
                        .append("（").append(severityLabel(f.highestSeverity())).append("）**：")
                        .append(ensurePeriod(f.combinedReason())).append("\n");
            }
        }
        if (!safe.insights().isEmpty()) {
            sb.append("\n**深度归因分析**：\n");
            for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
                sb.append("- **").append(item.title()).append("**");
                String cite = formatCitations(item.citedFacts());
                if (!cite.isEmpty()) {
                    sb.append(" ").append(cite);
                }
                sb.append("：").append(ensurePeriod(item.analysis())).append("\n");
            }
        }
        sb.append("\n");

        // 3. 学员进度与同科复考分析
        sb.append("## 学员进度与同科复考分析\n\n");
        sb.append("- 全校目前共有 ").append(report.totalRepeatExamStudents())
                .append(" 名学员存在同一科目多次实考未通过情况（涉及 ").append(report.repeatExamCoachCount())
                .append(" 名教练），同时监测到低评分预警教练 ").append(report.lowRatingCoachCount())
                .append(" 名、生源不足教练 ").append(report.lowStudentCoachCount())
                .append(" 名、高负荷教练 ").append(report.overloadCoachCount()).append(" 名。\n");
        if (snapshot.unassignedStudentCount() > 0) {
            sb.append("- 当前尚有 ").append(snapshot.unassignedStudentCount())
                    .append(" 名在册学员待分配教练，建议结合低负荷、高评价教练容量统筹均衡分班。\n");
        }
        sb.append("\n");

        // 4. 近期督导与整改行动
        sb.append("## 近期督导与整改行动\n\n");
        List<String> steps = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        for (InsightSafetyGate.VerifiedInsight item : safe.insights()) {
            if (!item.action().isBlank()) {
                String cite = formatCitations(item.citedFacts());
                String line = "**" + item.title() + "**" + (cite.isEmpty() ? "" : " " + cite)
                        + "：" + ensurePeriod(item.action());
                if (dedup.add(line)) {
                    steps.add(line);
                }
            }
        }
        for (String pa : safe.plainActions()) {
            String clean = ensurePeriod(pa);
            if (dedup.add(clean)) {
                steps.add(clean);
            }
        }
        if (steps.isEmpty()) {
            steps.add("在上方预警教练名单中点击「提醒教练整改」，向重点教练发送站内督导通知。");
            steps.add("针对同科复考集中教练，核查对应科目的培训排课质量与考前把关流程。");
            steps.add("结合各教练当前在训规模与评价星级，统筹优化新学员分班并持续跟踪口碑改善。");
        }
        for (int i = 0; i < steps.size(); i++) {
            sb.append(i + 1).append(". ").append(steps.get(i)).append("\n");
        }

        return finalizeMarkdown(sb.toString());
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static String defaultAdminConclusion(RoleAgentAnalysisType type, AdminGovernanceReport report) {
        if (report == null) {
            return "已完成当前统计周期内的平台聚合指标核查。";
        }
        if (report.highCount() > 0) {
            return adminTypeLabel(type) + "监测到 " + report.highCount() + " 项高优先治理事项，建议优先人工复核。";
        }
        if (report.mediumCount() > 0) {
            return adminTypeLabel(type) + "监测到 " + report.mediumCount() + " 项需关注治理事项，建议按期跟进核查。";
        }
        return adminTypeLabel(type) + "各项核心聚合指标运转平稳，未发现高优先异常项。";
    }

    private static String buildAdminMetricSummaryLine(
            RoleAgentAnalysisType type,
            AdminGovernanceReport report,
            FactCatalog catalog) {
        List<String> parts = new ArrayList<>();
        if (report != null) {
            for (AdminGovernanceReport.DerivedMetric m : report.derivedMetrics().stream().limit(6).toList()) {
                parts.add(m.label() + " " + formatDerivedMetric(m));
            }
        }
        if (parts.isEmpty() && catalog != null) {
            for (FactEntry e : catalog.entries().stream().limit(5).toList()) {
                parts.add(e.citationText());
            }
        }
        if (parts.isEmpty()) {
            return "本次" + adminTypeLabel(type) + "已完成服务端只读聚合核对。";
        }
        return "核心指标快照：" + String.join("；", parts) + "。";
    }

    private static String formatDerivedMetric(AdminGovernanceReport.DerivedMetric m) {
        if (m == null) {
            return "";
        }
        String value = m.valueText();
        String unit = m.unit();
        if (unit.isEmpty() || value.endsWith(unit)) {
            return value;
        }
        return (value + unit).trim();
    }

    private static String formatCitations(List<FactEntry> citedFacts) {
        if (citedFacts == null || citedFacts.isEmpty()) {
            return "";
        }
        String joined = citedFacts.stream()
                .map(FactEntry::citationText)
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .limit(4)
                .collect(Collectors.joining("；"));
        return joined.isEmpty() ? "" : "[依据：" + joined + "]";
    }

    private static String severityLabel(String severity) {
        if (BusinessDashboardView.HIGHLIGHT_HIGH.equalsIgnoreCase(severity)) {
            return "高优先";
        }
        if (BusinessDashboardView.HIGHLIGHT_MEDIUM.equalsIgnoreCase(severity)) {
            return "需关注";
        }
        return "常规观察";
    }

    private static String adminTypeLabel(RoleAgentAnalysisType type) {
        if (type == RoleAgentAnalysisType.DATA_QUALITY_REVIEW) {
            return "数据质量检查";
        }
        if (type == RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW) {
            return "AI 治理检查";
        }
        return "平台运营总览";
    }

    private static String formatDecimal(double value) {
        return BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    private static String ensurePeriod(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String trimmed = text.trim();
        if (ChapterSanitizer.endsWithSentenceFinalPunctuation(trimmed)) {
            return trimmed;
        }
        return trimmed + "。";
    }

    private static String finalizeMarkdown(String raw) {
        String cleaned = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw == null ? "" : raw)).trim();
        if (!cleaned.isEmpty() && !ChapterSanitizer.endsWithSentenceFinalPunctuation(cleaned)) {
            return cleaned + "。";
        }
        return cleaned;
    }
}
