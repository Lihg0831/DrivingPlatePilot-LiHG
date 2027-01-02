package com.jiakao.ydt.agent.graph.l2.projection;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Coach v2 and School v2 panoramic facts projector (verbatim numbers, zero recalculation).
 */
public final class CoachSchoolV2FactsProjector {

    public ToolResultProjector.DistilledFacts projectCoachV2(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(report, "report");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;
        StringBuilder prompt = new StringBuilder();
        prompt.append("[教练名下学员总体概况]\n");
        if (snapshot.dataAsOf() != null) {
            prompt.append("- 数据截止：").append(snapshot.dataAsOf()).append('\n');
        }
        prompt.append("- 分析视角：").append(analysisType == null ? "STUDENT_RISK_REVIEW" : analysisType.name()).append('\n');
        prompt.append("- 名下在册学员总数：").append(report.totalStudents()).append(" 人\n");
        prompt.append("- 高风险待提醒学员：").append(report.highCount())
                .append(" 人；中风险需留意：").append(report.mediumCount())
                .append(" 人；进展良好：").append(report.normalCount()).append(" 人\n");
        prompt.append("- 专项预警统计：模考未达标 ").append(report.mockUnqualifiedCount())
                .append(" 人、实考复考受阻 ").append(report.repeatExamBlockedCount())
                .append(" 人、长期停滞 ").append(report.stalledCount()).append(" 人\n");
        if (!report.stageDistribution().isEmpty()) {
            List<String> stageParts = new ArrayList<>();
            report.stageDistribution().forEach((stage, cnt) -> {
                if (cnt != null && cnt > 0) {
                    stageParts.add(CoachStudentDetailFacts.stageChineseLabel(stage) + " " + cnt + " 人");
                }
            });
            if (!stageParts.isEmpty()) {
                prompt.append("- 训练阶段分布：").append(String.join("，", stageParts)).append('\n');
            }
        }
        fields.put("totalStudents", String.valueOf(report.totalStudents()));
        fields.put("highRiskCount", String.valueOf(report.highCount()));
        fields.put("mediumRiskCount", String.valueOf(report.mediumCount()));
        fields.put("normalCount", String.valueOf(report.normalCount()));
        fields.put("mockUnqualifiedCount", String.valueOf(report.mockUnqualifiedCount()));
        fields.put("repeatExamBlockedCount", String.valueOf(report.repeatExamBlockedCount()));
        fields.put("stalledCount", String.valueOf(report.stalledCount()));

        prompt.append("\n[学员逐人全景事实与监测命中]\n");
        int limit = distillEnabled ? 30 : report.findings().size();
        int idx = 0;
        for (CoachStudentMonitorEngine.StudentFinding f : report.findings()) {
            if (idx >= limit) {
                anyTruncated = true;
                break;
            }
            idx++;
            CoachStudentDetailFacts.StudentPortrait p = f.student();
            prompt.append("- ").append(p.displayName())
                    .append("（当前阶段：").append(p.stageLabel())
                    .append("，风险等级：").append(f.highestSeverity()).append("）：");
            List<String> parts = new ArrayList<>();
            if (p.subject1Mock().hasHistory() || p.subject1Mock().wrongQuestionCount() > 0) {
                parts.add("科目一模拟" + p.subject1Mock().attempts() + "次"
                        + (p.subject1Mock().averageScore() != null
                        ? "均分" + ProjectionSanitizer.verbatimDouble(p.subject1Mock().averageScore()) + "分" : "")
                        + (p.subject1Mock().latestScore() != null
                        ? "最近" + p.subject1Mock().latestScore() + "分" : "")
                        + (p.subject1Mock().wrongQuestionCount() > 0
                        ? "错题" + p.subject1Mock().wrongQuestionCount() + "题" : ""));
            }
            if (p.subject4Mock().hasHistory() || p.subject4Mock().wrongQuestionCount() > 0) {
                parts.add("科目四模拟" + p.subject4Mock().attempts() + "次"
                        + (p.subject4Mock().averageScore() != null
                        ? "均分" + ProjectionSanitizer.verbatimDouble(p.subject4Mock().averageScore()) + "分" : "")
                        + (p.subject4Mock().latestScore() != null
                        ? "最近" + p.subject4Mock().latestScore() + "分" : "")
                        + (p.subject4Mock().wrongQuestionCount() > 0
                        ? "错题" + p.subject4Mock().wrongQuestionCount() + "题" : ""));
            }
            for (CoachStudentDetailFacts.SubjectRealExamStats ex : p.realExams()) {
                parts.add(ex.subjectLabel() + "实考累计" + ex.attempts() + "次（未通过" + ex.failCount()
                        + "次、通过" + ex.passCount() + "次"
                        + (ex.latestScore() != null ? "、最近" + ex.latestScore() + "分" : "") + "）");
            }
            if (p.upcomingExamSubject() != null && p.upcomingExamDate() != null) {
                parts.add("待考" + CoachStudentDetailFacts.subjectChineseLabel(p.upcomingExamSubject())
                        + "（考期" + p.upcomingExamDate() + "）");
            }
            if (p.recent14dTrainingCount() > 0 || p.windowTrainingCount() > 0) {
                parts.add("近14天实操" + p.recent14dTrainingCount() + "次/"
                        + ProjectionSanitizer.verbatimDouble(p.recent14dTrainingHours()) + "学时，周期内共"
                        + p.windowTrainingCount() + "次/"
                        + ProjectionSanitizer.verbatimDouble(p.windowTrainingHours()) + "学时");
            }
            if (p.daysSinceLastActivity() != null) {
                parts.add("距最近活跃" + p.daysSinceLastActivity() + "天");
            }
            if (f.isUnqualified()) {
                parts.add("命中监测预警：" + f.combinedReason());
            } else {
                parts.add("当前阶段状态良好");
            }
            prompt.append(String.join("；", parts)).append('\n');
        }

        List<ToolResultProjector.DistilledSnippet> snippets =
                ProjectionSanitizer.projectRagSnippets(ragResult, distillEnabled);
        for (ToolResultProjector.DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        if (!snippets.isEmpty()) {
            prompt.append("\n[条件知识证据]\n");
            for (int i = 0; i < snippets.size(); i++) {
                ToolResultProjector.DistilledSnippet s = snippets.get(i);
                prompt.append(i + 1).append(". ");
                if (!s.chapter().isBlank()) {
                    prompt.append('[').append(s.chapter()).append("] ");
                }
                prompt.append(s.text());
                if (s.truncated()) {
                    prompt.append(" [truncated]");
                }
                prompt.append('\n');
            }
        }

        return new ToolResultProjector.DistilledFacts(
                "COACH",
                distillEnabled,
                anyTruncated,
                snapshot.dataAsOf(),
                fields,
                snippets,
                List.of(),
                prompt.toString().trim());
    }

    public ToolResultProjector.DistilledFacts projectSchoolV2(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(report, "report");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;
        StringBuilder prompt = new StringBuilder();
        prompt.append("[驾校运营与教练质量总览]\n");
        if (snapshot.dataAsOf() != null) {
            prompt.append("- 数据截止：").append(snapshot.dataAsOf()).append('\n');
        }
        prompt.append("- 分析视角：").append(analysisType == null ? "OPERATIONS_PULSE" : analysisType.name()).append('\n');
        prompt.append("- 本校在职教练总数：").append(report.totalCoaches()).append(" 名\n");
        prompt.append("- 教练达标分布：高风险预警 ").append(report.highCount())
                .append(" 名、需留意 ").append(report.mediumCount())
                .append(" 名、达标良好 ").append(report.normalCount()).append(" 名\n");
        prompt.append("- 全校在训学员总数：").append(report.totalActiveStudents())
                .append(" 人（未分配教练学员 ").append(snapshot.unassignedStudentCount()).append(" 人）\n");
        if (report.schoolAverageStars() != null) {
            prompt.append("- 全校教练加权平均星级：")
                    .append(ProjectionSanitizer.verbatimDouble(report.schoolAverageStars())).append(" 星\n");
        } else {
            prompt.append("- 全校教练评价星级：暂无评价记录\n");
        }
        prompt.append("- 全校同科复考受阻学员总数：").append(report.totalRepeatExamStudents()).append(" 人\n");
        prompt.append("- 预警维度统计：低评分教练 ").append(report.lowRatingCoachCount())
                .append(" 名、学员同科复考教练 ").append(report.repeatExamCoachCount())
                .append(" 名、生源不足教练 ").append(report.lowStudentCoachCount())
                .append(" 名、超负荷教练 ").append(report.overloadCoachCount()).append(" 名\n");

        fields.put("totalCoaches", String.valueOf(report.totalCoaches()));
        fields.put("alertCoachCount", String.valueOf(report.alertCoachCount()));
        fields.put("totalActiveStudents", String.valueOf(report.totalActiveStudents()));
        fields.put("totalRepeatExamStudents", String.valueOf(report.totalRepeatExamStudents()));
        if (report.schoolAverageStars() != null) {
            fields.put("schoolAverageStars", ProjectionSanitizer.verbatimDouble(report.schoolAverageStars()));
        }

        prompt.append("\n[教练逐人全景画像与监测命中]\n");
        int limit = distillEnabled ? 30 : report.findings().size();
        int idx = 0;
        for (SchoolCoachMonitorEngine.CoachFinding f : report.findings()) {
            if (idx >= limit) {
                anyTruncated = true;
                break;
            }
            idx++;
            SchoolCoachQualityFacts.CoachPortrait c = f.coach();
            prompt.append("- ").append(c.displayName())
                    .append("（预警等级：").append(f.highestSeverity()).append("）：");
            List<String> parts = new ArrayList<>();
            parts.add("在训学员" + c.activeStudentCount() + "人（总计" + c.totalStudentCount()
                    + "人、已结业" + c.graduatedStudentCount() + "人、停滞" + c.stalledStudentCount() + "人）");
            if (c.reviewCount() > 0) {
                parts.add("学员评价" + c.reviewCount() + "条，均星"
                        + (c.effectiveStars() == null ? "暂无" : ProjectionSanitizer.verbatimDouble(c.effectiveStars()) + "星")
                        + "，低星差评" + c.lowStarReviewCount() + "条");
                if (!c.recentLowStarSnippets().isEmpty()) {
                    parts.add("近期低星反馈摘要：" + String.join(" / ", c.recentLowStarSnippets()));
                }
            } else {
                parts.add("暂无学员评价");
            }
            parts.add("近14天培训" + c.recent14dTrainingCount() + "次/"
                    + ProjectionSanitizer.verbatimDouble(c.recent14dTrainingHours())
                    + "学时，待办预约" + c.upcomingAppointmentCount() + "次");
            if (c.repeatExamStudentCount() > 0) {
                String subj = c.repeatSubjectsText();
                parts.add("同科复考学员" + c.repeatExamStudentCount() + "人"
                        + (subj.isEmpty() ? "" : "（" + subj + "）"));
            }
            if (c.realExamPassRate() != null) {
                parts.add("实考通过率" + ProjectionSanitizer.verbatimDouble(c.realExamPassRate()) + "%（"
                        + c.realExamPassCount() + "/" + c.realExamTotalCount() + "）");
            }
            if (c.theoryAverageScore() != null) {
                parts.add("理论模考均分" + ProjectionSanitizer.verbatimDouble(c.theoryAverageScore()) + "分（通过率"
                        + ProjectionSanitizer.verbatimDouble(c.theoryPassRate() == null ? 0.0 : c.theoryPassRate()) + "%）");
            }
            if (f.isUnqualified()) {
                parts.add("命中监测预警：" + f.combinedReason());
            } else {
                parts.add("各项指标达标良好");
            }
            prompt.append(String.join("；", parts)).append('\n');
        }

        return new ToolResultProjector.DistilledFacts(
                "SCHOOL",
                distillEnabled,
                anyTruncated,
                snapshot.dataAsOf(),
                fields,
                List.of(),
                List.of(),
                prompt.toString().trim());
    }
}
