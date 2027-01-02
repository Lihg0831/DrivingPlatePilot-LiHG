package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic Chinese Markdown templates for no-data short-circuits and graceful fallbacks across all 4 roles.
 */
public final class L2FallbackTextCatalog {

    private L2FallbackTextCatalog() {
    }

    public static String studentNoDataMarkdown(int subject) {
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        return """
                ## 每日题量

                当前%s暂无模拟考试与错题记录，建议从常规刷题与一次全真模拟起步，先定位薄弱章节。

                ## 复习频次

                建议保持常规复习节奏，每次模拟后及时核对错题。

                ## 错题类型分布

                当前错题本暂无错题记录，完成练习后系统将自动归类题型分布。

                ## 薄弱章节分布

                当前暂无薄弱章节记录，建议完成一次全真模拟考试以识别重点章节。

                ## 针对性练习动作

                动作：完成一次%s全真模拟并核对错题；目标：建立个人薄弱章节基线；完成标准：完成整套模拟并记录易错点。

                ## 每日练习建议

                第一阶段：按顺序熟悉教材核心考点，时长档位短，完成标准为理解基本交规概念。
                第二阶段：完成专项刷题并将错题加入错题本，时长档位常规，完成标准为错题有明确复盘记录。
                第三阶段：开展全真模拟并核对错因，时长档位常规，完成标准为连续两次稳定达标。

                ## 下一步行动

                1. 开展一次%s全真模拟考试，观察整体掌握情况。
                2. 核对模拟中出现的错题并做好记录留档。
                3. 针对薄弱章节持续复练并比对后续成绩变化。
                """.formatted(subjectLabel, subjectLabel, subjectLabel).trim();
    }

    public static String studentFallbackMarkdown(
            int subject, DeterministicFactSnapshot.StudentFactsSnapshot snapshot) {
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String chapters = wrongBook != null && !wrongBook.chapterCounts().isEmpty()
                ? String.join("、", wrongBook.chapterCounts().keySet())
                : (stats.weakChapters().isEmpty() ? "基础交规章节" : String.join("、", stats.weakChapters()));
        String types = wrongBook != null && !wrongBook.typeCounts().isEmpty()
                ? String.join("、", wrongBook.typeCounts().keySet())
                : (stats.weakQuestionTypes().isEmpty() ? "常见题型" : String.join("、", stats.weakQuestionTypes()));
        return """
                ## 每日题量

                本次分析范围内%s模拟考试共%d次，平均分%s分，通过率%s%%。

                ## 复习频次

                建议保持中档复习频次，按常规节奏分批复练并持续观察成绩趋势。

                ## 错题类型分布

                错题主要集中在%s，请按错题本逐类复练。

                ## 薄弱章节分布

                薄弱章节集中在%s，建议优先巩固高频出错章节。

                ## 针对性练习动作

                动作：复练%s相关错题；目标：优先巩固高频错题章节；完成标准：同类型题能连续两次做对。

                ## 每日练习建议

                第一阶段：复练薄弱章节错题，时长档位常规，完成标准为错题能独立答对。
                第二阶段：复习易错题型考点，时长档位短，完成标准为易混概念不再混淆。
                第三阶段：核对复练记录并观察模拟成绩变化，时长档位常规，完成标准为连续两次答对。

                ## 下一步行动

                1. 核对%s错题记录并确认错因归类。
                2. 针对%s薄弱题型开展专项复练并观察正确率变化。
                3. 持续记录后续模拟考试成绩并做好复盘留档。
                """.formatted(
                subjectLabel, stats.examCount(),
                BigDecimal.valueOf(stats.averageScore()).stripTrailingZeros().toPlainString(),
                BigDecimal.valueOf(stats.passRate()).stripTrailingZeros().toPlainString(),
                types, chapters, chapters, chapters, types).trim();
    }

    public static String studentV2NoDataMarkdown(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal) {
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String countdownDesc = budget.daysToExam() == null
                ? "当前暂未设定具体考期，建议按稳步三阶段推进"
                : "当前距目标考期还有" + budget.daysToExam() + "天，属于" + diagnostic.timePressure().label() + "节奏";
        String prefDesc = (prefs == null || prefs.isEmpty())
                ? "默认按每日" + budget.dailyMinutes() + "分钟的" + budget.paceChineseLabel() + "节奏规划"
                : prefs.toChineseSummary();
        String goalDesc = (sanitizedGoal == null || sanitizedGoal.isBlank())
                ? "提升理论考试通过率" : sanitizedGoal;

        StringBuilder stagesMd = new StringBuilder();
        for (StudentPlanBudget.PlanStage stage : budget.stages()) {
            stagesMd.append("- **").append(stage.phaseLabel()).append("**：")
                    .append(stage.focus()).append("；过关标准：").append(stage.milestone()).append("。\n");
        }

        return """
                ## 学情诊断与现状定位

                当前%s暂无模拟考试与错题本记录，处于%s阶段。%s。建议先完成一次全真模拟测试，建立个人章节与题型基线后再精准提分。

                ## 针对你的备考要求

                - 你的备考目标为「%s」，个性化设置：%s。
                - 结合每日%d分钟的可投入时长，系统已为你测算起步练习量，帮助你零压力快速进入状态。本助手仅生成只读备考计划，不代为执行任何写操作。

                ## 薄弱环节深度拆解

                当前错题本与模拟考试尚无历史错题分布记录，暂未识别出高频出错章节与顽固错题。完成首次全真模拟或顺序刷题后，系统将自动归类你的薄弱章节与题型。

                ## 分阶段量化备考排期

                每日学习时长%d分钟，建议每日完成%d道专项练习题，每周安排%d次全真模拟，以%d分及格线为基础、%d分稳妥线为目标：
                %s
                ## 专项练习与防丢分技巧

                - 动作：按章节顺序完成%s基础考点练习，并将易混题加入重点标记；目标：快速熟悉常见交规与标志含义；完成标准：完成首次整套模拟并核对全部错题。
                - 动作：答题时控制审题节奏，重点区分易混关键字；目标：避免前期养成抢答粗心习惯；完成标准：模拟交卷后逐条记录错因。

                ## 下一步行动

                1. 前往模拟考试完成一次%s全真模拟，建立个人初始成绩与薄弱章节基线。
                2. 按每日%d分钟、每日%d题的起步节奏持续复习，及时核对练习中出现的错题。
                3. 每周坚持%d次全真模拟并观察分数走势，稳步向%d分及格线与%d分稳妥线迈进。
                """.formatted(
                subjectLabel,
                diagnostic.readinessLevel().label(),
                countdownDesc,
                goalDesc,
                prefDesc,
                budget.dailyMinutes(),
                budget.dailyMinutes(),
                budget.dailyTotalQuestions(),
                budget.mockExamsPerWeek(),
                budget.targetPassScore(),
                budget.targetSafeScore(),
                stagesMd.toString().trim(),
                subjectLabel,
                subjectLabel,
                budget.dailyMinutes(),
                budget.dailyTotalQuestions(),
                budget.mockExamsPerWeek(),
                budget.targetPassScore(),
                budget.targetSafeScore()).trim();
    }

    public static String studentV2FallbackMarkdown(
            int subject,
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            String sanitizedGoal) {
        MockExamStatsTool.Stats stats = snapshot.examStats();
        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        String subjectLabel = subject == 4 ? "科目四" : "科目一";
        String avgScore = BigDecimal.valueOf(stats.averageScore()).stripTrailingZeros().toPlainString();
        String passRate = BigDecimal.valueOf(stats.passRate()).stripTrailingZeros().toPlainString();
        String chapters = wrongBook != null && !wrongBook.chapterCounts().isEmpty()
                ? String.join("、", wrongBook.chapterCounts().keySet())
                : (stats.weakChapters().isEmpty() ? "基础交规章节" : String.join("、", stats.weakChapters()));
        String types = wrongBook != null && !wrongBook.typeCounts().isEmpty()
                ? String.join("、", wrongBook.typeCounts().keySet())
                : (stats.weakQuestionTypes().isEmpty() ? "常见题型" : String.join("、", stats.weakQuestionTypes()));
        String countdownClause = budget.daysToExam() == null
                ? "暂未设定固定考期"
                : "距目标考期" + budget.daysToExam() + "天";
        String paceClause = diagnostic.averageSecondsPerQuestion() == null
                ? diagnostic.paceDiagnosis().label()
                : "平均每题耗时" + diagnostic.averageSecondsPerQuestion() + "秒（" + diagnostic.paceDiagnosis().label() + "）";
        String prefDesc = (prefs == null || prefs.isEmpty())
                ? "每日" + budget.dailyMinutes() + "分钟、" + budget.paceChineseLabel() + "节奏"
                : prefs.toChineseSummary();
        String goalDesc = (sanitizedGoal == null || sanitizedGoal.isBlank())
                ? "提升理论考试通过率" : sanitizedGoal;

        StringBuilder weaknessDetail = new StringBuilder();
        if (wrongBook != null && !wrongBook.chapterCounts().isEmpty()) {
            List<String> parts = new ArrayList<>();
            wrongBook.chapterCounts().forEach((ch, cnt) -> parts.add(ch + cnt + "题"));
            weaknessDetail.append("- 薄弱章节错题分布：").append(String.join("，", parts)).append("。\n");
        } else {
            weaknessDetail.append("- 薄弱章节集中在").append(chapters).append("，建议优先复练巩固。\n");
        }
        if (wrongBook != null && !wrongBook.typeCounts().isEmpty()) {
            List<String> typeParts = new ArrayList<>();
            wrongBook.typeCounts().forEach((t, cnt) -> typeParts.add(t + cnt + "题"));
            weaknessDetail.append("- 错题题型分布：").append(String.join("，", typeParts)).append("。\n");
        } else {
            weaknessDetail.append("- 薄弱题型集中在").append(types).append("。\n");
        }
        if (wrongBook != null && wrongBook.stubbornQuestionCount() > 0) {
            weaknessDetail.append("- 顽固错题共").append(wrongBook.stubbornQuestionCount())
                    .append("题（反复出错需优先清零）。\n");
        }
        if (!diagnostic.highRiskOverlapChapters().isEmpty()) {
            weaknessDetail.append("- 高危交集章节（既高频出错又自标重点/收藏）：")
                    .append(String.join("、", diagnostic.highRiskOverlapChapters())).append("。");
        }

        StringBuilder stagesMd = new StringBuilder();
        for (StudentPlanBudget.PlanStage stage : budget.stages()) {
            stagesMd.append("- **").append(stage.phaseLabel()).append("**：")
                    .append(stage.focus()).append("；过关标准：").append(stage.milestone()).append("。\n");
        }

        return """
                ## 学情诊断与现状定位

                本次分析范围内%s累计模拟%d次，平均分%s分，通过率%s%%，备考就绪度为「%s」。答题节奏表现：%s；%s，需围绕核心薄弱点集中提分。

                ## 针对你的备考要求

                - 针对你的备考目标「%s」与偏好设置（%s），本次计划按每日%d分钟、%s节奏落实量化训练。
                - 本助手仅提供只读学习诊断与备考排期，不执行任何写入或状态修改操作。

                ## 薄弱环节深度拆解

                %s

                ## 分阶段量化备考排期

                每日学习时长%d分钟，每日总题量%d题（其中错题复练%d题、专项练习%d题），每周全真模拟%d次，达标线为%d分及格、%d分稳妥：
                %s

                ## 专项练习与防丢分技巧

                - 动作：优先复练%s相关错题与顽固错题；目标：打通高频失分章节；完成标准：同类型错题能够连续两次独立答对。
                - 动作：针对%s题型结合自身节奏审题练习；目标：降低易混选项与审题失误；完成标准：完整模拟稳定达到%d分以上。

                ## 下一步行动

                1. 先核对%s薄弱章节的错题与顽固错题，按每日%d题错题复练配额逐批清理并记录错因。
                2. 按每日%d分钟、每日%d题总题量开展%s专项复练，观察正确率变化。
                3. 每周坚持%d次全真模拟并比对分数走势，持续复盘新增错题直至稳定达到%d分稳妥线。
                """.formatted(
                subjectLabel, stats.examCount(), avgScore, passRate,
                diagnostic.readinessLevel().label(), paceClause, countdownClause,
                goalDesc, prefDesc, budget.dailyMinutes(), budget.paceChineseLabel(),
                weaknessDetail.toString().trim(),
                budget.dailyMinutes(), budget.dailyTotalQuestions(),
                budget.dailyWrongReviewQuota(), budget.dailyTargetedPracticeQuota(),
                budget.mockExamsPerWeek(), budget.targetPassScore(), budget.targetSafeScore(),
                stagesMd.toString().trim(),
                chapters, types, budget.targetPassScore(),
                chapters, budget.dailyWrongReviewQuota(),
                budget.dailyMinutes(), budget.dailyTotalQuestions(), types,
                budget.mockExamsPerWeek(), budget.targetSafeScore()).trim();
    }

    public static String coachV2NoDataMarkdown() {
        return """
                ## 名下学员整体画像

                当前名下暂无在册学员记录，待驾校完成学员分配后系统将自动统计各阶段进度、模拟考试与实考表现。

                ## 不合格与高风险学员诊断

                当前暂无可诊断的学员数据，未发现需立即提醒的异常学员。

                ## 理论与实操分类带教方案

                待绑定在训学员后，系统将按科目一/科目四理论成绩与科目二/科目三实操学时自动生成分层带教建议。

                ## 下一步跟进与提醒计划

                1. 核对「我的学员」页面确认驾校是否已分配名下学员。
                2. 待学员产生模拟考试或练车记录后，再次发起带教诊断获取个性化教学建议。
                3. 保持关注顶栏实时预警铃铛，第一时间跟进新产生的学员风险提醒。
                """.trim();
    }

    public static String coachV2FallbackMarkdown(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report) {
        StringBuilder stageText = new StringBuilder();
        report.stageDistribution().forEach((stage, cnt) -> {
            if (cnt != null && cnt > 0) {
                if (!stageText.isEmpty()) stageText.append("、");
                stageText.append(CoachStudentDetailFacts.stageChineseLabel(stage)).append(cnt).append("人");
            }
        });
        StringBuilder unqualifiedMd = new StringBuilder();
        List<CoachStudentMonitorEngine.StudentFinding> badList = report.findings().stream()
                .filter(CoachStudentMonitorEngine.StudentFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            unqualifiedMd.append("当前名下全部 ").append(report.totalStudents())
                    .append(" 名学员均未触发复考受阻、模考未达标或长期停滞预警，整体进展良好。");
        } else {
            for (CoachStudentMonitorEngine.StudentFinding f : badList) {
                unqualifiedMd.append("- **").append(f.student().displayName())
                        .append("（").append(f.student().stageLabel()).append("）**：")
                        .append(f.combinedReason()).append("；建议").append(f.recommendedAction()).append("。\n");
            }
        }
        return """
                ## 名下学员整体画像

                本次统计覆盖名下在册学员 %d 人（%s），其中高风险待提醒 %d 人、需留意 %d 人、进展良好 %d 人；模考未达标 %d 人、实考复考受阻 %d 人、长期停滞 %d 人。

                ## 不合格与高风险学员诊断

                %s

                ## 理论与实操分类带教方案

                - **理论备考学员（科目一/科目四）**：针对模拟均分未稳达 90 分或错题积压较多的学员，督促其先清理错题本再连续完成全真模拟。
                - **实操及复考学员（科目二/科目三）**：对近期实考未通过或累计参考次数偏多的学员，先复盘失分环节并强化实操练车后再约考。
                - **长期停滞学员**：主动沟通学习进度障碍，协助恢复日常刷题与练车出勤节奏。

                ## 下一步跟进与提醒计划

                1. 优先在上方重点名单中点击「发送提醒」，通知高风险学员开展针对性复练或复盘。
                2. 核对近期临考学员的模拟成绩与近 14 天实操记录，及时安排考前强化。
                3. 持续观察顶栏实时预警与后续模考、实考成绩变化，动态调整带教重点。
                """.formatted(
                report.totalStudents(),
                stageText.isEmpty() ? "在训中" : stageText.toString(),
                report.highCount(), report.mediumCount(), report.normalCount(),
                report.mockUnqualifiedCount(), report.repeatExamBlockedCount(), report.stalledCount(),
                unqualifiedMd.toString().trim()).trim();
    }

    public static String schoolV2NoDataMarkdown(int unassignedStudents) {
        return """
                ## 本校运营与教学总览

                当前本校暂无在职教练记录（待分配教练学员 %d 人），完成教练入驻登记后系统将自动开展多维教学质量监测。

                ## 预警教练多维诊断

                当前暂无可诊断的在职教练记录，未发现需立即整改的预警教练。

                ## 学员进度与同科复考分析

                待教练与在训学员绑定后，系统将自动统计各教练名下学员的同科实考复考情况、模拟考试通过率与学习停滞比例。

                ## 近期督导与整改行动

                1. 前往「账号与教练管理」维护本校在职教练账号信息。
                2. 为新报名学员合理分配带教教练，建立清晰的师徒对应关系。
                3. 保持关注顶栏实时预警铃铛，第一时间收到教练差评或学员复考预警。
                """.formatted(unassignedStudents).trim();
    }

    public static String schoolV2FallbackMarkdown(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report) {
        String avgStarsText = report.schoolAverageStars() == null
                ? "暂无评价记录"
                : BigDecimal.valueOf(report.schoolAverageStars()).stripTrailingZeros().toPlainString() + " 星";
        StringBuilder coachList = new StringBuilder();
        List<SchoolCoachMonitorEngine.CoachFinding> badList = report.findings().stream()
                .filter(SchoolCoachMonitorEngine.CoachFinding::isUnqualified)
                .limit(8)
                .toList();
        if (badList.isEmpty()) {
            coachList.append("当前本校全部 ").append(report.totalCoaches())
                    .append(" 名在职教练在学员评价、在训学员规模与带教推进方面均表现达标。");
        } else {
            for (SchoolCoachMonitorEngine.CoachFinding f : badList) {
                coachList.append("- **").append(f.coach().displayName()).append("**：")
                        .append(f.combinedReason()).append("；建议").append(f.recommendedAction()).append("。\n");
            }
        }
        return """
                ## 本校运营与教学总览

                本校当前共有在职教练 %d 名、在训学员 %d 人（待分配 %d 人），全校教练平均评价 %s；其中高风险预警教练 %d 名、需留意 %d 名、达标良好 %d 名。

                ## 预警教练多维诊断

                %s

                ## 学员进度与同科复考分析

                全校目前共有 %d 名学员存在同一科目多次实考未通过情况（涉及 %d 名教练），同时监测到低评分预警教练 %d 名、生源不足教练 %d 名、高负荷教练 %d 名。

                ## 近期督导与整改行动

                1. 在上方预警教练卡片中点击「提醒教练整改」，第一时间向重点预警教练发送站内督导提醒。
                2. 针对名下多名学员同科复考的教练，核查对应科目的培训排课与考前把关流程。
                3. 结合生源分布与在训人数，统筹优化新报名学员的教练分配方案并持续观察评价变化。
                """.formatted(
                report.totalCoaches(), report.totalActiveStudents(), snapshot.unassignedStudentCount(),
                avgStarsText, report.highCount(), report.mediumCount(), report.normalCount(),
                coachList.toString().trim(),
                report.totalRepeatExamStudents(), report.repeatExamCoachCount(),
                report.lowRatingCoachCount(), report.lowStudentCoachCount(), report.overloadCoachCount()).trim();
    }

    public static String roleFallbackMarkdown(
            String graphId,
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle bundle,
            RoleAgentNarrativeTemplates templates) {
        if (StructuredAuthorContract.ADMIN_GRAPH_ID.equals(graphId)) {
            return adminFallbackMarkdown(analysisType, bundle);
        }
        String baseSummary = templates.summary(analysisType, bundle);
        if (StructuredAuthorContract.COACH_GRAPH_ID.equals(graphId)) {
            return coachV1FallbackMarkdown(bundle, baseSummary);
        }
        if (StructuredAuthorContract.SCHOOL_GRAPH_ID.equals(graphId)) {
            return schoolV1FallbackMarkdown(bundle, baseSummary);
        }
        List<StructuredAuthorContract.SectionSpec> specs = StructuredAuthorContract.sectionsFor(graphId);
        if (specs.isEmpty()) {
            return baseSummary;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < specs.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append("## ").append(specs.get(i).title()).append("\n\n");
            sb.append(i == 0 ? baseSummary + "。" : "请结合服务端实时业务事实逐项核对并按常规周期持续观察。");
        }
        return sb.toString();
    }

    public static String coachV1FallbackMarkdown(RoleAgentFactBundle bundle, String baseSummary) {
        StringBuilder groups = new StringBuilder();
        if (bundle != null && bundle.studentRisks() != null && !bundle.studentRisks().isEmpty()) {
            bundle.studentRisks().stream().filter(Objects::nonNull).limit(8).forEach(row -> {
                groups.append("- **").append(row.displayName()).append("**：");
                if (row.latestMockScore() != null) {
                    groups.append("最近模拟 ").append(row.latestMockScore()).append(" 分");
                } else {
                    groups.append("当前处于学习阶段 ").append(row.learningStage() == null ? "在训" : row.learningStage());
                }
                groups.append("，建议人工复核近期练车与模拟表现。\n");
            });
        }
        if (groups.isEmpty()) {
            groups.append("- 当前名下在训学员已按服务端实时统计纳入常规跟进队列，请优先关注模考分数偏低与临考学员。");
        }
        return """
                ## 本期教学重点

                %s。

                ## 按优先级排序的学员分组建议

                %s

                ## 每个重点对应的训练动作

                - **理论巩固组**：督促错题积压或模拟成绩未稳达标的学员优先清理错题本，再完成全真模拟检验。
                - **实操与复考组**：针对临考或近期实考受阻学员，复盘易失分点并合理安排考前强化练车。

                ## 复习节奏

                按常规周度节奏持续核对名下学员的模拟成绩走势、预约出勤与培训记录，动态调整带教重点。
                """.formatted(baseSummary, groups.toString().trim()).trim();
    }

    public static String schoolV1FallbackMarkdown(RoleAgentFactBundle bundle, String baseSummary) {
        StringBuilder issues = new StringBuilder();
        if (bundle != null && bundle.coachLoads() != null && !bundle.coachLoads().isEmpty()) {
            bundle.coachLoads().stream().filter(Objects::nonNull).limit(8).forEach(row -> issues
                    .append("- **").append(row.displayName()).append("**：在训学员 ")
                    .append(row.studentCount()).append(" 名、待办预约 ")
                    .append(row.upcomingAppointmentCount()).append(" 项、培训记录 ")
                    .append(row.trainingCount()).append(" 次，建议核对排班负荷与教学反馈。\n"));
        }
        if (issues.isEmpty()) {
            issues.append("- 结合本校招生审批、教练负荷与学员评价聚合指标，优先复核待处理积压与低评分反馈。");
        }
        int aggCount = bundle == null || bundle.aggregates() == null ? 0 : bundle.aggregates().size();
        return """
                ## 运营结论

                %s。

                ## 优先级问题清单

                %s

                ## 数据覆盖范围

                本次分析基于本校服务端只读运营聚合统计（覆盖 %d 条聚合指标与在职教练负荷/评价记录），不含敏感个人隐私明细。
                """.formatted(baseSummary, issues.toString().trim(), aggCount).trim();
    }

    public static String adminFallbackMarkdown(
            RoleAgentAnalysisType analysisType, RoleAgentFactBundle bundle) {
        List<RoleAgentFactRows.AggregateRow> rows = bundle == null || bundle.aggregates() == null
                ? List.of()
                : bundle.aggregates().stream().filter(Objects::nonNull).toList();

        List<String> scaleBullets = new ArrayList<>();
        List<String> flowBullets = new ArrayList<>();
        List<String> qualityBullets = new ArrayList<>();
        List<String> aiBullets = new ArrayList<>();
        List<String> highRisks = new ArrayList<>();
        List<String> mediumRisks = new ArrayList<>();
        Set<String> seenLabels = new LinkedHashSet<>();
        Long staleThreshold = null;

        for (RoleAgentFactRows.AggregateRow row : rows) {
            String cat = row.category() == null ? "" : row.category().trim().toLowerCase(Locale.ROOT);
            if ("stale_threshold_days".equals(cat)) {
                staleThreshold = row.count();
                continue;
            }
            String display = AggregateLabelCatalog.displayAggregateNameForDashboard(row);
            String valText = AggregateLabelCatalog.isRateValue(row.value())
                    ? row.value().trim()
                    : row.count() + " 条";
            String itemText = "**" + display + "**：" + valText;
            if (!seenLabels.add(itemText)) {
                continue;
            }
            if (cat.startsWith("ai_") || "rag_index_status".equals(cat)) {
                aiBullets.add("- " + itemText);
            } else if (cat.contains("without_") || cat.startsWith("stale_")) {
                qualityBullets.add("- " + itemText);
            } else if (cat.contains("school") || cat.contains("coach") || cat.contains("student_onboarding")
                    || "user_count".equals(cat) || "question_count".equals(cat)) {
                scaleBullets.add("- " + itemText);
            } else {
                flowBullets.add("- " + itemText);
            }

            if (row.count() > 0 && !AggregateLabelCatalog.isRateValue(row.value())) {
                String upperVal = row.value() == null ? "" : row.value().trim().toUpperCase(Locale.ROOT);
                if (cat.contains("without_") || cat.startsWith("stale_") || "ai_failure_total".equals(cat)
                        || "FAILED".equals(upperVal) || "ERROR".equals(upperVal) || "MISSING".equals(upperVal)) {
                    highRisks.add("- **高优先级** — " + display + "（" + row.count() + " 条）：需优先核查关联完整性或异常失败原因。");
                } else if ("PENDING".equals(upperVal) || "REJECTED".equals(upperVal) || "DEGRADED".equals(upperVal)
                        || "ai_degraded_total".equals(cat)) {
                    mediumRisks.add("- **中优先级** — " + display + "（" + row.count() + " 条）：建议跟进审批流转或运行耗时波动。");
                }
            }
        }

        StringBuilder conclusion = new StringBuilder();
        appendTopItems(conclusion, "平台规模与入驻", scaleBullets, 4);
        appendTopItems(conclusion, "业务流转统计", flowBullets, 5);
        appendTopItems(conclusion, "数据质量与 AI 概况", qualityBullets, 3);
        appendTopItems(conclusion, "智能服务运行", aiBullets, 4);
        if (conclusion.isEmpty()) {
            conclusion.append("- 当前时间窗口内平台核心聚合指标已完成只读汇总，未发现异常个人明细外泄。");
        }

        StringBuilder riskSection = new StringBuilder();
        highRisks.stream().limit(4).forEach(line -> riskSection.append(line).append('\n'));
        mediumRisks.stream().limit(4).forEach(line -> riskSection.append(line).append('\n'));
        if (riskSection.isEmpty()) {
            riskSection.append("- **整体低风险**：当前统计周期内未检出高危孤儿数据或调用失败积压，各项平台指标处于可控区间。");
        }

        StringBuilder evidenceSection = new StringBuilder();
        List<String> allEvidence = new ArrayList<>();
        allEvidence.addAll(flowBullets);
        allEvidence.addAll(qualityBullets);
        allEvidence.addAll(aiBullets);
        allEvidence.addAll(scaleBullets);
        if (allEvidence.isEmpty()) {
            evidenceSection.append("- 依据服务端平台级只读聚合统计视图生成。");
        } else {
            allEvidence.stream().limit(8).forEach(line -> evidenceSection.append(line).append('\n'));
        }

        String thresholdNote = staleThreshold != null ? "（长期滞留判定阈值为 " + staleThreshold + " 天）" : "";
        String analysisLabel = analysisType == null ? "平台运营总览" : switch (analysisType) {
            case DATA_QUALITY_REVIEW -> "数据质量检查";
            case AI_GOVERNANCE_REVIEW -> "AI 治理检查";
            default -> "平台运营总览";
        };

        return """
                ## 治理结论

                %s

                ## 风险分级

                %s

                ## 证据来源

                %s

                ## 建议处置

                1. 优先人工复核上方高优先级与中优先级聚合指标对应的业务积压记录%s，核对各驾校审批与带教归属进度。
                2. 针对报名待处理、预约与报考状态分布，保持周期巡检与跨机构横向比对，及时排查流程滞留环节。
                3. 结合「运行诊断可视化」面板持续观察 AI 调用耗时、Token 消耗与知识库索引就绪状态，保障服务稳定。

                ## 数据覆盖范围

                本次「%s」共覆盖 %d 条服务端只读平台聚合统计记录，严格采用脱敏汇总口径，不包含任何学员或教练个人隐私明细。

                ## AI 治理检查中与本次编排自身相关的观察

                本次分析采用 L2 确定性并发取证与结构化章节校验管线，全程仅读取服务端平台聚合事实，未执行任何写操作或状态变更。
                """.formatted(
                conclusion.toString().trim(),
                riskSection.toString().trim(),
                evidenceSection.toString().trim(),
                thresholdNote,
                analysisLabel,
                rows.size()).trim();
    }

    private static void appendTopItems(StringBuilder sb, String groupLabel, List<String> bullets, int max) {
        if (bullets == null || bullets.isEmpty()) {
            return;
        }
        List<String> stripped = bullets.stream()
                .limit(max)
                .map(s -> s.startsWith("- ") ? s.substring(2) : s)
                .toList();
        if (!sb.isEmpty()) {
            sb.append('\n');
        }
        sb.append("- **").append(groupLabel).append("**：").append(String.join("；", stripped)).append("。");
    }
}
