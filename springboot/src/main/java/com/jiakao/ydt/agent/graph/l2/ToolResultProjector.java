package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * SPEC-04 FR-04-04 / §11 / T4-2：工具结果蒸馏与 Schema 绑定投影器。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>去除 {@code null} 字段、HTML 标签、内部表名/列名（{@code biz_*}/{@code sys_*}/{@code *_id}）与调试元数据；</li>
 *   <li>对自由文本（档案简介、题干、RAG 片段等）按码点安全截断，并显式标记 {@code truncated=true}；</li>
 *   <li><strong>严禁对任何数字（分数、通过率、人数、次数、星级、比率）做四舍五入或二次计算</strong>，
 *       保持事实原值逐字输出，确保 {@code RoleAgentNarrativeVerifier} 与 {@code FactPair} 100% 对齐；</li>
 *   <li>支持 {@code ai.agent.graph.tool-distillation-enabled} 开关；关闭时保留完整字段与文本，
 *       但依然强制执行敏感信息与 SQL 脱敏。</li>
 * </ul>
 */
@Component
public class ToolResultProjector {

    public static final int DEFAULT_MAX_TEXT_CODE_POINTS = 180;
    public static final int DEFAULT_MAX_SNIPPET_CODE_POINTS = 220;
    public static final int DEFAULT_MAX_WRONG_ITEMS = 12;

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern HTML_ENTITY_SPACE = Pattern.compile("(?i)&nbsp;");
    private static final Pattern INTERNAL_ID_ASSIGNMENT = Pattern.compile(
            "(?i)\\b[a-z][a-z0-9_]*_id\\s*[=:]\\s*[^\\s,;，；。\\])}]*");
    private static final Pattern INTERNAL_COLUMN_ID = Pattern.compile(
            "(?i)\\b[a-z][a-z0-9_]*_id\\b");
    private static final Pattern INTERNAL_TABLE_NAME = Pattern.compile(
            "(?i)`?\\b(?:biz|sys)_[a-z0-9_]+\\b`?");
    private static final Pattern STRIPPED_KEY_PATTERN = Pattern.compile(
            "(?i)^(?:debug.*|trace.*|raw_?sql|sql|query_?sql|stack_?trace|internal_?.*|table_?name|"
                    + "column_?name|class_?name|heap_?.*|thread_?.*|(?:biz|sys)_.*|.*_id|"
                    + "studentid|coachid|schoolid|userid|questionid|wrongquestionids)$");

    private final AiAgentProperties properties;

    @Autowired
    public ToolResultProjector(AiAgentProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public ToolResultProjector() {
        this(new AiAgentProperties());
    }

    public boolean isDistillationEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null || graph.isToolDistillationEnabled();
    }

    // ------------------------------------------------------------------
    // Output DTOs
    // ------------------------------------------------------------------

    public record DistilledSnippet(
            String sourceId,
            String chapter,
            String text,
            boolean truncated) {
        public DistilledSnippet {
            sourceId = sourceId == null ? "" : sourceId;
            chapter = chapter == null ? "" : chapter;
            text = text == null ? "" : text;
        }
    }

    public record DistilledFacts(
            String roleCode,
            boolean distilled,
            boolean truncated,
            LocalDateTime factCutoffAt,
            Map<String, Object> fields,
            List<DistilledSnippet> knowledgeSnippets,
            List<String> caveats,
            String promptText) {

        public DistilledFacts {
            roleCode = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
            knowledgeSnippets = List.copyOf(knowledgeSnippets == null ? List.of() : knowledgeSnippets);
            caveats = List.copyOf(caveats == null ? List.of() : caveats);
            promptText = promptText == null ? "" : promptText;
        }
    }

    public record DistilledMapResult(Map<String, Object> fields, boolean truncated) {
        public DistilledMapResult {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
        }
    }

    private record TextSanitization(String text, boolean truncated) {
    }

    // ------------------------------------------------------------------
    // Student facts projection
    // ------------------------------------------------------------------

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectStudentFacts(snapshot, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        StudentProfileTool.Result profile = snapshot.profile();
        if (profile != null) {
            if (!profile.displayName().isBlank()) {
                TextSanitization name = sanitizeText(profile.displayName(), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!name.text().isEmpty()) {
                    fields.put("displayName", name.text());
                }
                anyTruncated |= name.truncated();
            }
            if (!profile.content().isBlank()) {
                TextSanitization content = sanitizeText(profile.content(), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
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
        fields.put("averageScore", verbatimDouble(stats.averageScore()));
        if (stats.latestScore() != null) {
            fields.put("latestScore", String.valueOf(stats.latestScore()));
        }
        fields.put("passRate", verbatimDouble(stats.passRate()));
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
                int limit = distillEnabled ? DEFAULT_MAX_WRONG_ITEMS : wrongBook.items().size();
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
                        TextSanitization cleanTitle = sanitizeText(item.title(), distillEnabled, 90);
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

        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = sanitizeCaveats(snapshot.caveats(), distillEnabled);
        String promptText = renderPromptText("STUDENT", snapshot.factCutoffAt(), fields, snippets, caveats);

        return new DistilledFacts(
                "STUDENT",
                distillEnabled,
                anyTruncated,
                snapshot.factCutoffAt(),
                fields,
                snippets,
                caveats,
                promptText);
    }

    /**
     * 学员端 v2 全量画像 + 诊断 + 量化计划预算蒸馏投影（不改动 v1 重载）。
     */
    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectStudentFacts(snapshot, diagnostic, budget, prefs, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectStudentFacts(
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
                TextSanitization name = sanitizeText(profile.displayName(), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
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
                TextSanitization school = sanitizeText(profile.schoolName(), distillEnabled, 60);
                if (!school.text().isEmpty()) {
                    fields.put("schoolName", school.text());
                }
                anyTruncated |= school.truncated();
            }
            if (!profile.coachName().isBlank()) {
                TextSanitization coach = sanitizeText(profile.coachName(), distillEnabled, 40);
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
                    TextSanitization venue = sanitizeText(progress.upcomingExamVenueName(), distillEnabled, 60);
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
            String trainingHours = verbatimDecimal(progress.recentTrainingHours());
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
        fields.put("averageScore", verbatimDouble(stats.averageScore()));
        fields.put("passRate", verbatimDouble(stats.passRate()));
        prompt.append("- 模拟考试次数：").append(stats.examCount()).append('\n');
        prompt.append("- 模拟平均分：").append(verbatimDouble(stats.averageScore())).append('\n');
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
        prompt.append("- 模拟通过率：").append(verbatimDouble(stats.passRate())).append("%\n");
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
                    appendValue(prompt, chapters);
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
                    appendValue(prompt, stubbornChapters);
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
                    appendValue(prompt, types);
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
        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        if (!snippets.isEmpty()) {
            prompt.append("\n[条件知识证据]\n");
            for (int i = 0; i < snippets.size(); i++) {
                DistilledSnippet s = snippets.get(i);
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
        List<String> caveats = sanitizeCaveats(snapshot.caveats(), distillEnabled);
        if (!caveats.isEmpty()) {
            prompt.append("\n[数据说明]\n");
            for (String caveat : caveats) {
                prompt.append("- ").append(caveat).append('\n');
            }
        }

        return new DistilledFacts(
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

    // ------------------------------------------------------------------
    // Role facts projection (COACH / SCHOOL / ADMIN)
    // ------------------------------------------------------------------

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectRoleFacts(roleCode, bundle, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(bundle, "bundle");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        fields.put("analysisType", bundle.analysisType().name());

        if (!bundle.studentRisks().isEmpty()) {
            List<Map<String, Object>> riskList = new ArrayList<>();
            for (RoleAgentFactRows.CoachStudentRiskRow row : bundle.studentRisks()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                putIfNotNull(entry, "learningStage", row.learningStage() == null ? null : String.valueOf(row.learningStage()));
                putIfNotNull(entry, "lastAppointmentAt", row.lastAppointmentAt() == null ? null : row.lastAppointmentAt().toString());
                putIfNotNull(entry, "lastTrainingDate", row.lastTrainingDate() == null ? null : row.lastTrainingDate().toString());
                putIfNotBlank(entry, "latestTrainingSubject", row.latestTrainingSubject());
                putIfNotNull(entry, "latestMockScore", row.latestMockScore() == null ? null : String.valueOf(row.latestMockScore()));
                putIfNotBlank(entry, "latestExamStatus", row.latestExamStatus());
                entry.put("coachAssigned", String.valueOf(row.coachAssigned()));
                riskList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("studentRisks", List.copyOf(riskList));
        }

        if (!bundle.coachLoads().isEmpty()) {
            List<Map<String, Object>> loadList = new ArrayList<>();
            for (RoleAgentFactRows.CoachLoadRow row : bundle.coachLoads()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                entry.put("studentCount", String.valueOf(row.studentCount()));
                entry.put("upcomingAppointmentCount", String.valueOf(row.upcomingAppointmentCount()));
                entry.put("trainingCount", String.valueOf(row.trainingCount()));
                loadList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachLoads", List.copyOf(loadList));
        }

        if (!bundle.theoryPractice().isEmpty()) {
            List<Map<String, Object>> theoryList = new ArrayList<>();
            for (RoleAgentFactRows.TheoryPracticeRow row : bundle.theoryPractice()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                putIfNotNull(entry, "subject", row.subject() == null ? null : String.valueOf(row.subject()));
                entry.put("attempts", String.valueOf(row.attempts()));
                putIfNotNull(entry, "averageScore", verbatimDecimal(row.averageScore()));
                putIfNotNull(entry, "latestScore", row.latestScore() == null ? null : String.valueOf(row.latestScore()));
                putIfNotNull(entry, "passRate", verbatimDecimal(row.passRate()));
                entry.put("wrongQuestionCount", String.valueOf(row.wrongQuestionCount()));
                if (row.wrongBookQuestionCount() > 0) {
                    entry.put("wrongBookQuestionCount", String.valueOf(row.wrongBookQuestionCount()));
                }
                theoryList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("theoryPractice", List.copyOf(theoryList));
        }

        if (!bundle.coachReviews().isEmpty()) {
            List<Map<String, Object>> reviewList = new ArrayList<>();
            for (RoleAgentFactRows.CoachReviewRow row : bundle.coachReviews()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                entry.put("reviewCount", String.valueOf(row.reviewCount()));
                putIfNotNull(entry, "averageCoachStars", verbatimDecimal(row.averageCoachStars()));
                putIfNotNull(entry, "recentAverageCoachStars", verbatimDecimal(row.recentAverageCoachStars()));
                reviewList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachReviews", List.copyOf(reviewList));
        }

        if (!bundle.aggregates().isEmpty()) {
            List<Map<String, Object>> aggList = new ArrayList<>();
            for (RoleAgentFactRows.AggregateRow row : bundle.aggregates()) {
                if (row == null) {
                    continue;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayLabel", AggregateLabelCatalog.displayAggregateNameForDashboard(row));
                putIfNotBlank(entry, "category", row.category());
                putIfNotBlank(entry, "value", row.value());
                entry.put("count", String.valueOf(row.count()));
                aggList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("aggregates", List.copyOf(aggList));
        }

        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = sanitizeCaveats(bundle.caveats(), distillEnabled);
        String promptText = renderPromptText(roleCode, bundle.dataAsOf(), fields, snippets, caveats);

        return new DistilledFacts(
                roleCode,
                distillEnabled,
                anyTruncated,
                bundle.dataAsOf(),
                fields,
                snippets,
                caveats,
                promptText);
    }

    /**
     * 教练端 Agent v2 全景学员事实 + 监测规则命中蒸馏投影（0 计算改写，逐字保真）。
     */
    public DistilledFacts projectCoachV2Facts(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectCoachV2Facts(snapshot, report, analysisType, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectCoachV2Facts(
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
                        + (p.subject1Mock().averageScore() != null ? "均分" + verbatimDouble(p.subject1Mock().averageScore()) + "分" : "")
                        + (p.subject1Mock().latestScore() != null ? "最近" + p.subject1Mock().latestScore() + "分" : "")
                        + (p.subject1Mock().wrongQuestionCount() > 0 ? "错题" + p.subject1Mock().wrongQuestionCount() + "题" : ""));
            }
            if (p.subject4Mock().hasHistory() || p.subject4Mock().wrongQuestionCount() > 0) {
                parts.add("科目四模拟" + p.subject4Mock().attempts() + "次"
                        + (p.subject4Mock().averageScore() != null ? "均分" + verbatimDouble(p.subject4Mock().averageScore()) + "分" : "")
                        + (p.subject4Mock().latestScore() != null ? "最近" + p.subject4Mock().latestScore() + "分" : "")
                        + (p.subject4Mock().wrongQuestionCount() > 0 ? "错题" + p.subject4Mock().wrongQuestionCount() + "题" : ""));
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
                        + verbatimDouble(p.recent14dTrainingHours()) + "学时，周期内共"
                        + p.windowTrainingCount() + "次/" + verbatimDouble(p.windowTrainingHours()) + "学时");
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

        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        if (!snippets.isEmpty()) {
            prompt.append("\n[条件知识证据]\n");
            for (int i = 0; i < snippets.size(); i++) {
                DistilledSnippet s = snippets.get(i);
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

        return new DistilledFacts(
                "COACH",
                distillEnabled,
                anyTruncated,
                snapshot.dataAsOf(),
                fields,
                snippets,
                List.of(),
                prompt.toString().trim());
    }

    /**
     * 驾校端 Agent v2 全景教练质量与学员进度事实蒸馏投影（0 计算改写，逐字保真）。
     */
    public DistilledFacts projectSchoolV2Facts(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType) {
        return projectSchoolV2Facts(snapshot, report, analysisType, isDistillationEnabled());
    }

    public DistilledFacts projectSchoolV2Facts(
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
            prompt.append("- 全校教练加权平均星级：").append(verbatimDouble(report.schoolAverageStars())).append(" 星\n");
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
            fields.put("schoolAverageStars", verbatimDouble(report.schoolAverageStars()));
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
                        + (c.effectiveStars() == null ? "暂无" : verbatimDouble(c.effectiveStars()) + "星")
                        + "，低星差评" + c.lowStarReviewCount() + "条");
                if (!c.recentLowStarSnippets().isEmpty()) {
                    parts.add("近期低星反馈摘要：" + String.join(" / ", c.recentLowStarSnippets()));
                }
            } else {
                parts.add("暂无学员评价");
            }
            parts.add("近14天培训" + c.recent14dTrainingCount() + "次/" + verbatimDouble(c.recent14dTrainingHours())
                    + "学时，待办预约" + c.upcomingAppointmentCount() + "次");
            if (c.repeatExamStudentCount() > 0) {
                String subj = c.repeatSubjectsText();
                parts.add("同科复考学员" + c.repeatExamStudentCount() + "人"
                        + (subj.isEmpty() ? "" : "（" + subj + "）"));
            }
            if (c.realExamPassRate() != null) {
                parts.add("实考通过率" + verbatimDouble(c.realExamPassRate()) + "%（"
                        + c.realExamPassCount() + "/" + c.realExamTotalCount() + "）");
            }
            if (c.theoryAverageScore() != null) {
                parts.add("理论模考均分" + verbatimDouble(c.theoryAverageScore()) + "分（通过率"
                        + verbatimDouble(c.theoryPassRate() == null ? 0.0 : c.theoryPassRate()) + "%）");
            }
            if (f.isUnqualified()) {
                parts.add("命中监测预警：" + f.combinedReason());
            } else {
                parts.add("各项指标达标良好");
            }
            prompt.append(String.join("；", parts)).append('\n');
        }

        return new DistilledFacts(
                "SCHOOL",
                distillEnabled,
                anyTruncated,
                snapshot.dataAsOf(),
                fields,
                List.of(),
                List.of(),
                prompt.toString().trim());
    }

    // ------------------------------------------------------------------
    // Generic map projection (strips null, HTML, internal table/column & debug keys)
    // ------------------------------------------------------------------

    public DistilledMapResult projectMap(Map<String, Object> raw, boolean distillEnabled) {
        if (raw == null || raw.isEmpty()) {
            return new DistilledMapResult(Map.of(), false);
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        boolean anyTruncated = false;
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || key.isBlank() || value == null) {
                continue;
            }
            if (distillEnabled && isStrippedKey(key)) {
                continue;
            }
            if (value instanceof BigDecimal bd) {
                clean.put(key, verbatimDecimal(bd));
            } else if (value instanceof Double d) {
                clean.put(key, verbatimDouble(d));
            } else if (value instanceof Number || value instanceof Boolean) {
                clean.put(key, String.valueOf(value));
            } else if (value instanceof String str) {
                TextSanitization sanitized = sanitizeText(str, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!sanitized.text().isEmpty()) {
                    clean.put(key, sanitized.text());
                }
                anyTruncated |= sanitized.truncated();
            } else if (value instanceof Map<?, ?> nested) {
                Map<String, Object> typed = new LinkedHashMap<>();
                nested.forEach((nk, nv) -> {
                    if (nk != null) {
                        typed.put(String.valueOf(nk), nv);
                    }
                });
                DistilledMapResult nestedResult = projectMap(typed, distillEnabled);
                if (!nestedResult.fields().isEmpty()) {
                    clean.put(key, nestedResult.fields());
                }
                anyTruncated |= nestedResult.truncated();
            } else {
                TextSanitization sanitized = sanitizeText(String.valueOf(value), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!sanitized.text().isEmpty()) {
                    clean.put(key, sanitized.text());
                }
                anyTruncated |= sanitized.truncated();
            }
        }
        return new DistilledMapResult(clean, anyTruncated);
    }

    // ------------------------------------------------------------------
    // Sanitization & deterministic prompt rendering
    // ------------------------------------------------------------------

    private List<DistilledSnippet> projectRagSnippets(ConditionalKnowledgeSearchNode.Result ragResult,
                                                      boolean distillEnabled) {
        if (ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()) {
            return List.of();
        }
        List<AiSource> sources = ragResult.sources();
        List<String> rawSnippets = ragResult.snippets();
        List<DistilledSnippet> out = new ArrayList<>(rawSnippets.size());
        for (int i = 0; i < rawSnippets.size(); i++) {
            String raw = rawSnippets.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            AiSource src = i < sources.size() ? sources.get(i) : null;
            TextSanitization clean = sanitizeText(raw, distillEnabled, DEFAULT_MAX_SNIPPET_CODE_POINTS);
            if (!clean.text().isEmpty()) {
                out.add(new DistilledSnippet(
                        src == null ? "" : src.id(),
                        src == null ? "" : src.chapter(),
                        clean.text(),
                        clean.truncated()));
            }
        }
        return List.copyOf(out);
    }

    private List<String> sanitizeCaveats(List<String> rawCaveats, boolean distillEnabled) {
        if (rawCaveats == null || rawCaveats.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        for (String caveat : rawCaveats) {
            if (caveat == null || caveat.isBlank()) {
                continue;
            }
            TextSanitization sanitized = sanitizeText(caveat, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
            if (!sanitized.text().isEmpty()) {
                clean.add(sanitized.text());
            }
        }
        return List.copyOf(clean);
    }

    private String sanitizePlain(String raw, boolean distillEnabled) {
        return sanitizeText(raw, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS).text();
    }

    private TextSanitization sanitizeText(String raw, boolean distillEnabled, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return new TextSanitization("", false);
        }
        // Always redact secrets / PII / SQL regardless of distillation toggle
        String text = RoleAgentSensitiveDataPolicy.redactModelText(raw);
        if (distillEnabled) {
            text = HTML_TAG_PATTERN.matcher(text).replaceAll(" ");
            text = HTML_ENTITY_SPACE.matcher(text).replaceAll(" ");
            text = INTERNAL_ID_ASSIGNMENT.matcher(text).replaceAll("");
            text = INTERNAL_COLUMN_ID.matcher(text).replaceAll("");
            text = INTERNAL_TABLE_NAME.matcher(text).replaceAll("系统数据表");
        }
        text = text.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (!distillEnabled || maxCodePoints <= 0) {
            return new TextSanitization(text, false);
        }
        int cpCount = text.codePointCount(0, text.length());
        if (cpCount <= maxCodePoints) {
            return new TextSanitization(text, false);
        }
        String truncated = text.substring(0, text.offsetByCodePoints(0, maxCodePoints)) + "…";
        return new TextSanitization(truncated, true);
    }

    private static boolean isStrippedKey(String key) {
        return STRIPPED_KEY_PATTERN.matcher(key.trim()).matches();
    }

    /** Verbatim decimal formatting — strips redundant trailing zeros (e.g. 40.000000 -> 40) without rounding. */
    private static String verbatimDecimal(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal normalized = value.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : value.stripTrailingZeros();
        return normalized.toPlainString();
    }

    /** Verbatim double formatting via BigDecimal.valueOf — strips redundant trailing zeros without rounding. */
    private static String verbatimDouble(double value) {
        BigDecimal bd = BigDecimal.valueOf(value);
        BigDecimal normalized = bd.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : bd.stripTrailingZeros();
        return normalized.toPlainString();
    }

    private static void putIfNotBlank(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private static void putIfNotNull(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private static String renderPromptText(String roleCode,
                                           LocalDateTime cutoff,
                                           Map<String, Object> fields,
                                           List<DistilledSnippet> snippets,
                                           List<String> caveats) {
        StringBuilder sb = new StringBuilder();
        sb.append("[角色事实摘要: ").append(roleCode == null ? "" : roleCode).append("]\n");
        if (cutoff != null) {
            sb.append("- 数据截止: ").append(cutoff).append('\n');
        }
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            sb.append("- ").append(entry.getKey()).append(": ");
            appendValue(sb, entry.getValue());
            sb.append('\n');
        }
        if (!snippets.isEmpty()) {
            sb.append("\n[条件知识证据]\n");
            for (int i = 0; i < snippets.size(); i++) {
                DistilledSnippet s = snippets.get(i);
                sb.append(i + 1).append(". ");
                if (!s.chapter().isBlank()) {
                    sb.append('[').append(s.chapter()).append("] ");
                }
                sb.append(s.text());
                if (s.truncated()) {
                    sb.append(" [truncated]");
                }
                sb.append('\n');
            }
        }
        if (!caveats.isEmpty()) {
            sb.append("\n[数据说明]\n");
            for (String caveat : caveats) {
                sb.append("- ").append(caveat).append('\n');
            }
        }
        return sb.toString().trim();
    }

    private static void appendValue(StringBuilder sb, Object value) {
        if (value instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                appendValue(sb, list.get(i));
            }
            sb.append(']');
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            int idx = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (idx++ > 0) {
                    sb.append(", ");
                }
                sb.append(e.getKey()).append('=');
                appendValue(sb, e.getValue());
            }
            sb.append('}');
        } else {
            sb.append(value);
        }
    }
}
