package com.jiakao.ydt.agent.graph.l2.projection;

import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Student fact projection (v1 and v2 portrait/diagnostic/budget).
 */
public final class StudentFactsProjector {

    public ToolResultProjector.DistilledFacts projectV1(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        StudentProfileTool.Result profile = snapshot.profile();
        if (profile != null) {
            if (!profile.displayName().isBlank()) {
                ProjectionSanitizer.TextSanitization name = ProjectionSanitizer.sanitizeText(
                        profile.displayName(), distillEnabled, ProjectionSanitizer.DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!name.text().isEmpty()) {
                    fields.put("displayName", name.text());
                }
                anyTruncated |= name.truncated();
            }
            if (!profile.content().isBlank()) {
                ProjectionSanitizer.TextSanitization content = ProjectionSanitizer.sanitizeText(
                        profile.content(), distillEnabled, ProjectionSanitizer.DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!content.text().isEmpty()) {
                    fields.put("profileSummary", content.text());
                }
                anyTruncated |= content.truncated();
            }
        }

        MockExamStatsTool.Stats stats = snapshot.examStats();
        if (stats.subject() != null) {
            fields.put("subject", String.valueOf(stats.subject()));
        }
        fields.put("examCount", String.valueOf(stats.examCount()));
        fields.put("averageScore", ProjectionSanitizer.verbatimDouble(stats.averageScore()));
        if (stats.latestScore() != null) {
            fields.put("latestScore", String.valueOf(stats.latestScore()));
        }
        fields.put("passRate", ProjectionSanitizer.verbatimDouble(stats.passRate()));
        if (stats.trend() != null && !stats.trend().isBlank()) {
            fields.put("trend", stats.trend().trim());
        }
        if (!stats.recentScores().isEmpty()) {
            fields.put("recentScores", stats.recentScores().stream().map(String::valueOf).toList());
        }
        if (!stats.weakChapters().isEmpty()) {
            fields.put("weakChapters", stats.weakChapters());
        }
        if (!stats.weakQuestionTypes().isEmpty()) {
            fields.put("weakQuestionTypes", stats.weakQuestionTypes());
        }
        // NOTE: stats.wrongQuestionIds() is internal DB primary keys -> intentionally omitted!

        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        if (wrongBook != null) {
            fields.put("wrongBookQuestionCount", String.valueOf(wrongBook.questionCount()));
            fields.put("wrongBookTotalWrongTimes", String.valueOf(wrongBook.totalWrongTimes()));
            if (!wrongBook.chapterCounts().isEmpty()) {
                Map<String, String> chapters = new LinkedHashMap<>();
                wrongBook.chapterCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        chapters.put(k, String.valueOf(v));
                    }
                });
                if (!chapters.isEmpty()) {
                    fields.put("wrongBookChapterCounts", Collections.unmodifiableMap(chapters));
                }
            }
            if (!wrongBook.typeCounts().isEmpty()) {
                Map<String, String> types = new LinkedHashMap<>();
                wrongBook.typeCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        types.put(k, String.valueOf(v));
                    }
                });
                if (!types.isEmpty()) {
                    fields.put("wrongBookTypeCounts", Collections.unmodifiableMap(types));
                }
            }
            if (!wrongBook.items().isEmpty()) {
                List<Map<String, Object>> projectedItems = new ArrayList<>();
                int limit = distillEnabled ? ProjectionSanitizer.DEFAULT_MAX_WRONG_ITEMS : wrongBook.items().size();
                int count = 0;
                for (WrongBookTool.Item item : wrongBook.items()) {
                    if (item == null || count >= limit) {
                        if (item != null && distillEnabled) {
                            anyTruncated = true;
                        }
                        break;
                    }
                    Map<String, Object> row = new LinkedHashMap<>();
                    if (item.title() != null && !item.title().isBlank()) {
                        ProjectionSanitizer.TextSanitization cleanTitle =
                                ProjectionSanitizer.sanitizeText(item.title(), distillEnabled, 90);
                        if (!cleanTitle.text().isEmpty()) {
                            row.put("title", cleanTitle.text());
                        }
                        anyTruncated |= cleanTitle.truncated();
                    }
                    if (item.chapter() != null && !item.chapter().isBlank()) {
                        row.put("chapter", item.chapter());
                    }
                    row.put("wrongTimes", String.valueOf(item.wrongTimes()));
                    // NOTE: item.questionId() is internal DB primary key -> intentionally omitted!
                    if (!row.isEmpty()) {
                        projectedItems.add(Collections.unmodifiableMap(row));
                        count++;
                    }
                }
                if (!projectedItems.isEmpty()) {
                    fields.put("topWrongQuestions", List.copyOf(projectedItems));
                }
            }
        }

        List<ToolResultProjector.DistilledSnippet> snippets =
                ProjectionSanitizer.projectRagSnippets(ragResult, distillEnabled);
        for (ToolResultProjector.DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = ProjectionSanitizer.sanitizeCaveats(snapshot.caveats(), distillEnabled);
        String promptText = ProjectionSanitizer.renderPromptText(
                "STUDENT", snapshot.factCutoffAt(), fields, snippets, caveats);

        return new ToolResultProjector.DistilledFacts(
                "STUDENT",
                distillEnabled,
                anyTruncated,
                snapshot.factCutoffAt(),
                fields,
                snippets,
                caveats,
                promptText);
    }

    public ToolResultProjector.DistilledFacts projectV2(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(diagnostic, "diagnostic");
        Objects.requireNonNull(budget, "budget");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        StudentProfileTool.Result profile = snapshot.profile();
        StudentProgressContextTool.Result progress = snapshot.progressContext();
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        StudentQuestionActionTool.Result actions = snapshot.questionActions();

        StringBuilder prompt = new StringBuilder();

        // 1. [学员基础与学车进度]
        prompt.append("[学员基础与学车进度]\n");
        if (snapshot.factCutoffAt() != null) {
            prompt.append("- 数据截止：").append(snapshot.factCutoffAt()).append('\n');
        }
        if (profile != null) {
            if (!profile.displayName().isBlank()) {
                ProjectionSanitizer.TextSanitization name = ProjectionSanitizer.sanitizeText(
                        profile.displayName(), distillEnabled, ProjectionSanitizer.DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!name.text().isEmpty()) {
                    fields.put("displayName", name.text());
                    prompt.append("- 学员称呼：").append(name.text()).append('\n');
                }
                anyTruncated |= name.truncated();
            }
            if (profile.learningStage() != null) {
                String stageLabel = learningStageLabel(profile.learningStage());
                fields.put("learningStage", stageLabel);
                prompt.append("- 当前学车阶段：").append(stageLabel).append('\n');
            }
            String enrollmentStatus = profile.enrolled()
                    ? (!profile.coachName().isBlank() ? "已报名驾校（已绑定教练）" : "已报名驾校（暂未绑定教练）")
                    : "暂未报名驾校";
            fields.put("enrollmentStatus", enrollmentStatus);
            prompt.append("- 驾校与教练状态：").append(enrollmentStatus).append('\n');
            if (!profile.schoolName().isBlank()) {
                ProjectionSanitizer.TextSanitization school =
                        ProjectionSanitizer.sanitizeText(profile.schoolName(), distillEnabled, 60);
                if (!school.text().isEmpty()) {
                    fields.put("schoolName", school.text());
                }
                anyTruncated |= school.truncated();
            }
            if (!profile.coachName().isBlank()) {
                ProjectionSanitizer.TextSanitization coach =
                        ProjectionSanitizer.sanitizeText(profile.coachName(), distillEnabled, 40);
                if (!coach.text().isEmpty()) {
                    fields.put("coachName", coach.text());
                }
                anyTruncated |= coach.truncated();
            }
        }
        if (diagnostic.effectiveExamDate() != null && diagnostic.daysToExam() != null) {
            fields.put("effectiveExamDate", diagnostic.effectiveExamDate().toString());
            fields.put("daysToExam", String.valueOf(diagnostic.daysToExam()));
            prompt.append("- 备考考期：").append(diagnostic.effectiveExamDate())
                    .append("（来源：").append(diagnostic.examDateSource())
                    .append("，距考 ").append(diagnostic.daysToExam()).append(" 天，时间紧迫度：")
                    .append(diagnostic.timePressure().label()).append("）\n");
        } else {
            prompt.append("- 备考考期：暂未设定或查到近期报考日期（时间紧迫度：")
                    .append(diagnostic.timePressure().label()).append("）\n");
        }
        if (progress != null) {
            if (!progress.upcomingExamStatus().isBlank()) {
                String statusCn = examRegistrationStatusLabel(progress.upcomingExamStatus());
                prompt.append("- 近期同科报考审核状态：").append(statusCn);
                if (!progress.upcomingExamVenueName().isBlank()) {
                    ProjectionSanitizer.TextSanitization venue =
                            ProjectionSanitizer.sanitizeText(progress.upcomingExamVenueName(), distillEnabled, 60);
                    if (!venue.text().isEmpty()) {
                        prompt.append("（考场：").append(venue.text()).append('）');
                    }
                    anyTruncated |= venue.truncated();
                }
                prompt.append('\n');
            }
            if (progress.pastRejectedRegistrationCount() > 0) {
                fields.put("pastRejectedRegistrationCount", String.valueOf(progress.pastRejectedRegistrationCount()));
                prompt.append("- 历史同科报考审核驳回次数：").append(progress.pastRejectedRegistrationCount())
                        .append(" 次（属于审核驳回，非考试未通过）\n");
            }
            if (!progress.passedSubjects().isEmpty()) {
                fields.put("passedSubjects", progress.passedSubjects());
                prompt.append("- 已通过科目：").append(String.join("、", progress.passedSubjects())).append('\n');
            }
            fields.put("upcomingAppointmentCount", String.valueOf(progress.upcomingAppointmentCount()));
            fields.put("recentTrainingCount", String.valueOf(progress.recentTrainingCount()));
            String trainingHours = ProjectionSanitizer.verbatimDecimal(progress.recentTrainingHours());
            fields.put("recentTrainingHours", trainingHours);
            prompt.append("- 实操进度：未来有效练车预约 ").append(progress.upcomingAppointmentCount())
                    .append(" 次；近期实操培训 ").append(progress.recentTrainingCount())
                    .append(" 次（合计 ").append(trainingHours).append(" 学时）\n");
        }

        // 2. [理论模考与错题事实]
        prompt.append("\n[理论模考与错题事实]\n");
        String subjectLabel = Integer.valueOf(4).equals(stats.subject()) ? "科目四" : "科目一";
        fields.put("subject", String.valueOf(stats.subject() == null ? 1 : stats.subject()));
        fields.put("readinessLevel", diagnostic.readinessLevel().label());
        fields.put("paceDiagnosis", diagnostic.paceDiagnosis().label());
        prompt.append("- 备考科目：").append(subjectLabel).append('\n');
        prompt.append("- 备考就绪度诊断：").append(diagnostic.readinessLevel().label()).append('\n');
        fields.put("examCount", String.valueOf(stats.examCount()));
        fields.put("averageScore", ProjectionSanitizer.verbatimDouble(stats.averageScore()));
        fields.put("passRate", ProjectionSanitizer.verbatimDouble(stats.passRate()));
        prompt.append("- 模拟考试次数：").append(stats.examCount()).append('\n');
        prompt.append("- 模拟平均分：").append(ProjectionSanitizer.verbatimDouble(stats.averageScore())).append('\n');
        if (stats.latestScore() != null) {
            fields.put("latestScore", String.valueOf(stats.latestScore()));
            prompt.append("- 最近一次模拟分：").append(stats.latestScore()).append('\n');
        }
        if (stats.highestScore() != null) {
            fields.put("highestScore", String.valueOf(stats.highestScore()));
            prompt.append("- 最高分：").append(stats.highestScore()).append('\n');
        }
        if (stats.lowestScore() != null) {
            fields.put("lowestScore", String.valueOf(stats.lowestScore()));
            prompt.append("- 最低分：").append(stats.lowestScore()).append('\n');
        }
        prompt.append("- 模拟通过率：").append(ProjectionSanitizer.verbatimDouble(stats.passRate())).append("%\n");
        if (stats.trend() != null && !stats.trend().isBlank()) {
            fields.put("trend", stats.trend().trim());
            prompt.append("- 成绩趋势：").append(stats.trend().trim()).append('\n');
        }
        if (stats.recentPassStreak() > 0) {
            fields.put("recentPassStreak", String.valueOf(stats.recentPassStreak()));
            prompt.append("- 近期连续及格次数：").append(stats.recentPassStreak()).append('\n');
        }
        prompt.append("- 答题节奏诊断：").append(diagnostic.paceDiagnosis().label()).append('\n');
        if (diagnostic.averageSecondsPerQuestion() != null) {
            fields.put("averageSecondsPerQuestion", String.valueOf(diagnostic.averageSecondsPerQuestion()));
            prompt.append("- 平均每题耗时：").append(diagnostic.averageSecondsPerQuestion()).append(" 秒\n");
        }
        if (diagnostic.fullExamAverageDurationMinutes() != null) {
            fields.put("fullExamAverageDurationMinutes", String.valueOf(diagnostic.fullExamAverageDurationMinutes()));
            prompt.append("- 大套模拟平均耗时：").append(diagnostic.fullExamAverageDurationMinutes()).append(" 分钟\n");
        }
        if (wrongBook != null) {
            fields.put("wrongBookQuestionCount", String.valueOf(wrongBook.questionCount()));
            fields.put("wrongBookTotalWrongTimes", String.valueOf(wrongBook.totalWrongTimes()));
            fields.put("stubbornWrongCount", String.valueOf(wrongBook.stubbornQuestionCount()));
            prompt.append("- 错题本去重题数：").append(wrongBook.questionCount()).append('\n');
            prompt.append("- 错题累计错次：").append(wrongBook.totalWrongTimes()).append('\n');
            prompt.append("- 顽固错题数（错两次及以上）：").append(wrongBook.stubbornQuestionCount()).append('\n');
            if (!wrongBook.chapterCounts().isEmpty()) {
                Map<String, String> chapters = new LinkedHashMap<>();
                wrongBook.chapterCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        chapters.put(k, String.valueOf(v));
                    }
                });
                if (!chapters.isEmpty()) {
                    fields.put("wrongBookChapterCounts", Collections.unmodifiableMap(chapters));
                    prompt.append("- 薄弱章节错题分布：");
                    ProjectionSanitizer.appendValue(prompt, chapters);
                    prompt.append('\n');
                }
            }
            if (!wrongBook.stubbornChapterCounts().isEmpty()) {
                Map<String, String> stubbornChapters = new LinkedHashMap<>();
                wrongBook.stubbornChapterCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        stubbornChapters.put(k, String.valueOf(v));
                    }
                });
                if (!stubbornChapters.isEmpty()) {
                    fields.put("stubbornChapterCounts", Collections.unmodifiableMap(stubbornChapters));
                    prompt.append("- 顽固错题章节分布：");
                    ProjectionSanitizer.appendValue(prompt, stubbornChapters);
                    prompt.append('\n');
                }
            }
            if (!wrongBook.typeCounts().isEmpty()) {
                Map<String, String> types = new LinkedHashMap<>();
                wrongBook.typeCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        types.put(k, String.valueOf(v));
                    }
                });
                if (!types.isEmpty()) {
                    fields.put("wrongBookTypeCounts", Collections.unmodifiableMap(types));
                    prompt.append("- 错题题型分布：");
                    ProjectionSanitizer.appendValue(prompt, types);
                    prompt.append('\n');
                }
            }
        }
        if (!stats.weakChapters().isEmpty()) {
            fields.put("weakChapters", stats.weakChapters());
            prompt.append("- 模考薄弱章节：").append(String.join("、", stats.weakChapters())).append('\n');
        }
        if (!stats.weakQuestionTypes().isEmpty()) {
            fields.put("weakQuestionTypes", stats.weakQuestionTypes());
            prompt.append("- 模考薄弱题型：").append(String.join("、", stats.weakQuestionTypes())).append('\n');
        }
        if (actions != null) {
            fields.put("favoriteCount", String.valueOf(actions.favoriteCount()));
            fields.put("markedCount", String.valueOf(actions.markedCount()));
            prompt.append("- 主动学习信号：收藏 ").append(actions.favoriteCount())
                    .append(" 题，自标重点 ").append(actions.markedCount()).append(" 题\n");
        }
        if (!diagnostic.highRiskOverlapChapters().isEmpty()) {
            fields.put("highRiskOverlapChapters", diagnostic.highRiskOverlapChapters());
            prompt.append("- 高危交集章节（既高频出错又自标重点/收藏）：")
                    .append(String.join("、", diagnostic.highRiskOverlapChapters())).append('\n');
        }

        // 3. [服务端已测算可执行计划预算]
        prompt.append("\n[服务端已测算可执行计划预算]\n");
        prompt.append("（以下计划预算数字仅可在规划与行动分节中逐字照抄，严禁写入薄弱环节深度拆解节）\n");
        fields.put("dailyMinutes", String.valueOf(budget.dailyMinutes()));
        fields.put("dailyTotalQuestions", String.valueOf(budget.dailyTotalQuestions()));
        fields.put("dailyWrongReviewQuota", String.valueOf(budget.dailyWrongReviewQuota()));
        fields.put("dailyTargetedPracticeQuota", String.valueOf(budget.dailyTargetedPracticeQuota()));
        fields.put("mockExamsPerWeek", String.valueOf(budget.mockExamsPerWeek()));
        prompt.append("- 每日学习时长：").append(budget.dailyMinutes()).append(" 分钟\n");
        prompt.append("- 有效备考节奏：").append(budget.paceChineseLabel()).append('\n');
        if (budget.daysToExam() != null) {
            prompt.append("- 距考倒计时：").append(budget.daysToExam()).append(" 天\n");
        } else {
            prompt.append("- 距考倒计时：未设定固定考期（按三阶段推进）\n");
        }
        prompt.append("- 每日总题量：").append(budget.dailyTotalQuestions()).append(" 题")
                .append("（其中错题复练 ").append(budget.dailyWrongReviewQuota())
                .append(" 题 + 专项练习 ").append(budget.dailyTargetedPracticeQuota()).append(" 题）\n");
        prompt.append("- 每周全真模拟频次：").append(budget.mockExamsPerWeek()).append(" 次\n");
        prompt.append("- 目标达标线：及格线 ").append(budget.targetPassScore())
                .append(" 分，稳妥目标线 ").append(budget.targetSafeScore()).append(" 分\n");
        if (!budget.stages().isEmpty()) {
            prompt.append("- 分阶段排期：\n");
            for (StudentPlanBudget.PlanStage stage : budget.stages()) {
                prompt.append("  * ").append(stage.phaseLabel())
                        .append("：重点：").append(stage.focus())
                        .append("；过关里程碑：").append(stage.milestone()).append('\n');
            }
        }
        if (prefs != null && !prefs.isEmpty()) {
            String prefSummary = prefs.toChineseSummary();
            if (!prefSummary.isBlank()) {
                fields.put("preferencesSummary", prefSummary);
            }
        }

        // 4. [条件知识证据]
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

        // 5. [数据说明]
        List<String> caveats = ProjectionSanitizer.sanitizeCaveats(snapshot.caveats(), distillEnabled);
        if (!caveats.isEmpty()) {
            prompt.append("\n[数据说明]\n");
            for (String caveat : caveats) {
                prompt.append("- ").append(caveat).append('\n');
            }
        }

        return new ToolResultProjector.DistilledFacts(
                "STUDENT",
                distillEnabled,
                anyTruncated,
                snapshot.factCutoffAt(),
                fields,
                snippets,
                caveats,
                prompt.toString().trim());
    }

    private static String learningStageLabel(int stage) {
        return switch (stage) {
            case 1 -> "科目一在学";
            case 2 -> "科目二在学";
            case 3 -> "科目三在学";
            case 4 -> "科目四在学";
            case 5 -> "已结业";
            default -> "在学中";
        };
    }

    private static String examRegistrationStatusLabel(String status) {
        return switch (status == null ? "" : status.trim().toUpperCase(Locale.ROOT)) {
            case "APPROVED" -> "已批准";
            case "SUBMITTED" -> "已提交待审核";
            case "REJECTED" -> "审核驳回";
            case "PASSED" -> "已通过";
            default -> status == null ? "" : status.trim();
        };
    }
}
