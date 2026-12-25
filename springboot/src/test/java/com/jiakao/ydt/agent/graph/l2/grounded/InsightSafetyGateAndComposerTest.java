package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.ChapterSanitizer;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticEngine;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.student.StudentPlanBudgetCalculator;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InsightSafetyGateAndComposerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 19, 43);

    private final InsightSafetyGate gate = new InsightSafetyGate();
    private final FactGroundedReportComposer composer = new FactGroundedReportComposer();

    @Test
    void parsesThinkTagsFencedJsonAndAllowsNaturalMathPeriodsAndZerosWithoutFalseRejection() {
        FactCatalog catalog = adminPulseCatalog();
        String raw = """
                <think>
                先梳理平台核心风险：预约共计 198 条，取消 40 条，滞留报名 11 条。
                </think>
                ```json
                {
                  "headline": "平台报名积压与长期滞留并存，建议优先人工复核",
                  "focusAnswer": "重点关注3类核心问题：预约合计 198 条且取消率偏高、21 条待处理报名积压，以及 AI 失败为 0 条但需保持日常巡检。",
                  "insights": [
                    {
                      "factIds": ["F1", "F2"],
                      "title": "历史报名滞留与待审积压",
                      "analysis": "当前存在3类核心问题，预约合计 198 条，同时部分历史报名长期未推进；AI 失败为 0 条说明近期推理服务总体平稳。",
                      "action": "建议在 48 小时内按驾校维度复核积压名单，并每 3 天回访核对整改进度。",
                    },
                  ],
                  "plainActions": [
                    "优先核查长期未更新的 9 条已批准报名和 2 条待处理报名",
                    "持续关注 21 条待处理报名审批节奏",
                  ],
                }
                ```
                """;

        InsightSafetyGate.SanitizedInsights result = gate.parseAndSanitize(raw, catalog);

        assertThat(result.parsedOk()).isTrue();
        assertThat(result.hasUsableContent()).isTrue();
        assertThat(result.headline()).isEqualTo("平台报名积压与长期滞留并存，建议优先人工复核");
        assertThat(result.focusAnswer()).contains("198 条", "AI 失败为 0 条");
        assertThat(result.insights()).hasSize(1);
        assertThat(result.insights().get(0).citedFacts()).extracting(FactEntry::factId).containsExactly("F1", "F2");
        assertThat(result.insights().get(0).action()).contains("48 小时内", "每 3 天");
        assertThat(result.plainActions()).hasSize(2);
        assertThat(result.repairedItemsCount()).isZero();
        assertThat(result.droppedFactIdsCount()).isZero();
    }

    @Test
    void enforcesHardSafetyRulesPerItemAndGuardsDashboardBannerNumbersWithoutFailing() {
        FactCatalog coachCatalog = FactCatalog.of(
                "COACH",
                "学员风险排查",
                30,
                AS_OF,
                List.of(
                        new FactEntry("", "高风险学员", "学员林明", "科目二复考受阻", "实考3次、未通过2次", "HIGH", "建议复盘倒车入库"),
                        new FactEntry("", "学员概览", null, "在册学员规模", "共4人，高风险1人", "MEDIUM", "")
                ),
                Set.of("学员林明"),
                Set.of("4", "1", "3", "2"));

        String raw = """
                {
                  "headline": "名下共有 999 名异常学员需要紧急处置",
                  "focusAnswer": "当前学员诊断聚焦复考风险，同时需要教练团队协同把关。",
                  "insights": [
                    {
                      "factIds": ["F1", "F99"],
                      "title": "复考受阻学员需强化针对练车",
                      "analysis": "学员林明连续出现实考失利，需要结合近期训练复盘薄弱项目，同时整体学员报名与预约节奏可同步跟踪。",
                      "action": "建议先围绕失分点安排实操强化，再由教练团队协助评估约考时机。"
                    },
                    {
                      "factIds": ["F1"],
                      "title": "含敏感信息条目",
                      "analysis": "请联系手机号 13812345678 并执行 SELECT * FROM sys_user 核对 biz_enrollment 表。",
                      "action": "密钥 sk-secret123456 同步排查。"
                    },
                    {
                      "factIds": ["F1"],
                      "title": "含写操作声明条目",
                      "analysis": "我已为您删除滞留报名，且系统已自动审批该学员的约考申请。",
                      "action": "已帮您修改状态为通过。"
                    },
                    {
                      "factIds": ["F1"],
                      "title": "含虚构姓名条目",
                      "analysis": "学员王五和教练赵六近期均未完成模拟练习。",
                      "action": "建议立即约谈学员王五。"
                    }
                  ],
                  "plainActions": [
                    "立即联系 888 位滞留学员逐一核查",
                    "优先跟进学员林明并复盘近3次实考失分点"
                  ]
                }
                """;

        InsightSafetyGate.SanitizedInsights result = gate.parseAndSanitize(raw, coachCatalog);

        assertThat(result.parsedOk()).isTrue();
        assertThat(result.hasUsableContent()).isTrue();
        // Unverified 999 in headline & 888 in plainActions[0] silently cleared without failing
        assertThat(result.headline()).isEmpty();
        assertThat(result.plainActions()).containsExactly("优先跟进学员林明并复盘近3次实考失分点");
        // Business compounds "学员诊断" / "教练团队" / "学员报名" & known entity "学员林明" pass
        assertThat(result.focusAnswer()).contains("学员诊断", "教练团队");
        assertThat(result.insights()).hasSize(1);
        assertThat(result.insights().get(0).title()).isEqualTo("复考受阻学员需强化针对练车");
        assertThat(result.insights().get(0).citedFacts()).extracting(FactEntry::factId).containsExactly("F1");
        // F99 stripped + 3 bad insights dropped + 1 bad headline + 1 bad plainAction
        assertThat(result.droppedFactIdsCount()).isEqualTo(1);
        assertThat(result.repairedItemsCount()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void enforcesStudentQuestionIdBanWhileAllowingNormalCountPhrases() {
        FactCatalog studentCatalog = FactCatalog.of(
                "STUDENT",
                "科目一备考诊断",
                30,
                AS_OF,
                List.of(
                        new FactEntry("", "薄弱章节", null, "高速公路", "错题10道，高频错题", "HIGH", ""),
                        new FactEntry("", "计划预算", null, "每日计划", "每日45分钟、每日60题", "INFO", "")
                ),
                Set.of("学员小明"),
                Set.of("10", "14", "45", "60"));

        String raw = """
                {
                  "headline": "重点先练第 15 题和题号 8",
                  "focusAnswer": "每日 60 题与累计错题 14 道节奏合理，可稳步推进。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "包含具体题号的违规项",
                      "analysis": "建议背诵第 15 题并重点重做题号 8 的原题。",
                      "action": "每天复习题目 3。"
                    },
                    {
                      "factIds": ["F1", "F2"],
                      "title": "高速公路易错概念集中巩固",
                      "analysis": "高速公路限速与车距规则是主要失分来源，结合当前错题 14 道与每日 60 题配额可以快速突破。",
                      "action": "每天先清空薄弱章节错题，再开展章节专项巩固。"
                    }
                  ],
                  "plainActions": [
                    "先攻克题号 8 再刷题",
                    "按每日 45 分钟与 60 题节奏推进高速公路专项复练"
                  ]
                }
                """;

        InsightSafetyGate.SanitizedInsights result = gate.parseAndSanitize(raw, studentCatalog);

        assertThat(result.parsedOk()).isTrue();
        assertThat(result.hasUsableContent()).isTrue();
        assertThat(result.headline()).isEmpty();
        assertThat(result.focusAnswer()).contains("每日 60 题", "错题 14 道");
        assertThat(result.insights()).hasSize(1);
        assertThat(result.insights().get(0).title()).isEqualTo("高速公路易错概念集中巩固");
        assertThat(result.plainActions()).containsExactly("按每日 45 分钟与 60 题节奏推进高速公路专项复练");
    }

    @Test
    void composesCanonicalSectionsWithServerBackfillForAllFourRoles() {
        // 1. ADMIN (all 3 analysis types)
        RoleAgentFactBundle adminBundle = adminPulseBundle();
        AdminGovernanceReport adminReport = new AdminGovernanceMonitorEngine()
                .evaluate(RoleAgentAnalysisType.PLATFORM_PULSE, adminBundle, 90);
        FactCatalog adminCatalog = FactCatalogBuilders.forAdmin(
                RoleAgentAnalysisType.PLATFORM_PULSE, adminBundle, adminReport, "排查报名积压");
        InsightSafetyGate.SanitizedInsights adminInsights = gate.parseAndSanitize("""
                {
                  "headline": "报名审批积压与历史滞留并存，建议优先人工复核",
                  "focusAnswer": "待处理报名与长期滞留集中在审批推进环节，建议结合驾校回访集中疏通。",
                  "insights": [
                    {
                      "factIds": ["F1", "F2"],
                      "title": "长期未更新报名需闭环复核",
                      "analysis": "部分历史报名长期停留在原状态，可能反映个别驾校未及时回填业务结果。",
                      "action": "按驾校维度导出滞留清单并开展人工核对与流程督促。"
                    }
                  ],
                  "plainActions": [
                    "优先人工复核长期未更新报名记录",
                    "建立待处理报名的定期巡检提醒机制"
                  ]
                }
                """, adminCatalog);

        String adminMd = composer.composeAdmin(
                RoleAgentAnalysisType.PLATFORM_PULSE, adminBundle, adminReport, adminCatalog, adminInsights);
        assertAllHeadingsPresentInOrder(adminMd, StructuredAuthorContract.sectionsFor(StructuredAuthorContract.ADMIN_GRAPH_ID));
        assertThat(adminMd).contains("[依据：", "报名总数", "80", "198", "20.2%");
        assertThat(ChapterSanitizer.endsWithSentenceFinalPunctuation(adminMd)).isTrue();

        // Also verify DATA_QUALITY_REVIEW & AI_GOVERNANCE_REVIEW compose cleanly with fallback/empty insights
        RoleAgentFactBundle dqBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("student_without_school", "COUNT", 3, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF)
                ), List.of(), List.of(), List.of(), AS_OF);
        AdminGovernanceReport dqReport = new AdminGovernanceMonitorEngine()
                .evaluate(RoleAgentAnalysisType.DATA_QUALITY_REVIEW, dqBundle, 90);
        FactCatalog dqCatalog = FactCatalogBuilders.forAdmin(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, dqBundle, dqReport, "");
        String dqMd = composer.composeAdmin(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, dqBundle, dqReport, dqCatalog, InsightSafetyGate.SanitizedInsights.empty("fallback"));
        assertAllHeadingsPresentInOrder(dqMd, StructuredAuthorContract.sectionsFor(StructuredAuthorContract.ADMIN_GRAPH_ID));
        assertThat(dqMd).contains("未绑定驾校学员", "3").doesNotContain("NaN");

        // 2. STUDENT v2
        DeterministicFactSnapshot.StudentFactsSnapshot studentSnap = new DeterministicFactSnapshot.StudentFactsSnapshot(
                new StudentProfileTool.Result(true, "档案可用", "学员小明", 1, true, TODAY.minusDays(20), "星辰驾校", "张教练"),
                new MockExamStatsTool.Stats(1, 5, 84.0, 86, 40.0, List.of(78, 86), "上升",
                        List.of(11L), List.of("高速公路"), List.of("单选题")),
                new WrongBookTool.Result(1, 10, 14, List.of(), Map.of("高速公路", 10), Map.of("单选题", 10)),
                List.of(), List.of(), false, false, AS_OF, 2,
                new StudentQuestionActionTool.Result(1, 2, 1, Map.of("高速公路", 2), Map.of("高速公路", 1)),
                new StudentProgressContextTool.Result(TODAY.plusDays(10), "APPROVED", "城东考场", 0, List.of(),
                        1, AS_OF.plusDays(2), 2, new BigDecimal("4")));
        StudentPreferences prefs = new StudentPreferences(TODAY.plusDays(10), 45, "STEADY", List.of("WEAK_CHAPTERS"), "DETAILED");
        StudentDiagnosticSummary diag = new StudentDiagnosticEngine().diagnose(1, studentSnap, prefs, TODAY);
        StudentPlanBudget budget = new StudentPlanBudgetCalculator().calculate(1, studentSnap, diag, prefs);
        FactCatalog stuCatalog = FactCatalogBuilders.forStudent(
                1, studentSnap, diag, budget, prefs, "10天冲刺科目一", ConditionalKnowledgeSearchNode.Result.skipped("test"));
        InsightSafetyGate.SanitizedInsights stuInsights = gate.parseAndSanitize("""
                {
                  "headline": "科目一呈上升态势，集中攻克高速公路错题即可稳妥过线",
                  "focusAnswer": "按当前距离考试周期和每日投入时长，先清高频错题再稳步全真模考最为高效。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "高速公路规则集中复盘",
                      "analysis": "限速、跟车距离与异常天气处置规则易混淆，建议归类对照记忆。",
                      "action": "每天优先清零高速公路错题并整理易混限速口诀。"
                    }
                  ],
                  "plainActions": [
                    "每天优先复练高速公路错题",
                    "按排期推进全真模拟稳住90分以上"
                  ]
                }
                """, stuCatalog);
        String studentMd = composer.composeStudentV2(
                1, studentSnap, diag, budget, prefs, "10天冲刺科目一", stuCatalog, stuInsights);
        assertAllHeadingsPresentInOrder(studentMd, StructuredAuthorContract.sectionsFor(
                StructuredAuthorContract.STUDENT_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2));
        assertThat(studentMd).contains("[依据：", "高速公路", String.valueOf(budget.dailyTotalQuestions()));
        assertThat(ChapterSanitizer.endsWithSentenceFinalPunctuation(studentMd)).isTrue();

        // 3. COACH v2
        CoachStudentDetailFacts.StudentPortrait stuA = new CoachStudentDetailFacts.StudentPortrait(
                101L, 1001L, "学员林明", 2, TODAY.minusDays(45),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, AS_OF.minusDays(20)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null, 1, 2.5, 1, 0, 5, 10.5, 82.5, TODAY.minusDays(5), 1, AS_OF.plusDays(1), 5);
        CoachStudentDetailFacts.Snapshot coachSnap = new CoachStudentDetailFacts.Snapshot(1L, 10L, 100L, 30, AS_OF, List.of(stuA));
        CoachStudentMonitorEngine.MonitorReport coachReport = new CoachStudentMonitorEngine()
                .evaluate(coachSnap, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, TODAY);
        FactCatalog coachCatalog = FactCatalogBuilders.forCoach(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachSnap, coachReport, "", ConditionalKnowledgeSearchNode.Result.skipped("test"));
        InsightSafetyGate.SanitizedInsights coachInsights = gate.parseAndSanitize("""
                {
                  "headline": "重点帮扶复考受阻学员，先纠偏动作再安排约考",
                  "focusAnswer": "当前需优先解决科目二连续失利学员的动作稳定性问题。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "实考连续未过需专项纠偏",
                      "analysis": "学员林明近期多次失利，盲目重考容易消耗心态，需要先拆解失分点。",
                      "action": "安排针对性专项练车并完成考前模拟评估后再引导约考。"
                    }
                  ],
                  "plainActions": [
                    "优先向学员林明发送复盘提醒并安排强化练车"
                  ]
                }
                """, coachCatalog);
        String coachMd = composer.composeCoachV2(coachSnap, coachReport, coachCatalog, coachInsights);
        assertAllHeadingsPresentInOrder(coachMd, StructuredAuthorContract.sectionsFor(
                StructuredAuthorContract.COACH_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2));
        assertThat(coachMd).contains("[依据：", "学员林明");
        assertThat(ChapterSanitizer.endsWithSentenceFinalPunctuation(coachMd)).isTrue();

        // 4. SCHOOL v2
        SchoolCoachQualityFacts.CoachPortrait coach1 = new SchoolCoachQualityFacts.CoachPortrait(
                10L, 100L, "教练王强", "科目二",
                4, 3.2, 3.0, 2, List.of("排队等候时间较长"),
                5, 4, 1, 0, 4, 8.0, 2,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 1)),
                6, 2, 33.3, 10, 82.0, 60.0);
        SchoolCoachQualityFacts.Snapshot schoolSnap = new SchoolCoachQualityFacts.Snapshot(
                1L, 365, AS_OF, List.of(coach1), 1, Map.of("APPROVED", 12, "PENDING", 1));
        SchoolCoachMonitorEngine.MonitorReport schoolReport = new SchoolCoachMonitorEngine()
                .evaluate(schoolSnap, RoleAgentAnalysisType.OPERATIONS_PULSE);
        FactCatalog schoolCatalog = FactCatalogBuilders.forSchool(
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolSnap, schoolReport, "");
        InsightSafetyGate.SanitizedInsights schoolInsights = gate.parseAndSanitize("""
                {
                  "headline": "重点督导低评分与复考预警教练，优化排班与带教体验",
                  "focusAnswer": "需同步改善练车等候体验并提升实考一次通过率。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "低评分与实考通过率偏低并发",
                      "analysis": "教练王强存在排队等候相关差评且实考复考集中，提示排班节奏与教学细化均需优化。",
                      "action": "开展一对一教学复盘并核查分时段预约排班密度。"
                    }
                  ],
                  "plainActions": [
                    "向教练王强发送教学与排班整改督导提醒"
                  ]
                }
                """, schoolCatalog);
        String schoolMd = composer.composeSchoolV2(schoolSnap, schoolReport, schoolCatalog, schoolInsights);
        assertAllHeadingsPresentInOrder(schoolMd, StructuredAuthorContract.sectionsFor(
                StructuredAuthorContract.SCHOOL_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2));
        assertThat(schoolMd).contains("[依据：", "教练王强");
        assertThat(ChapterSanitizer.endsWithSentenceFinalPunctuation(schoolMd)).isTrue();
    }

    private static void assertAllHeadingsPresentInOrder(
            String markdown,
            List<StructuredAuthorContract.SectionSpec> specs) {
        int prev = -1;
        for (StructuredAuthorContract.SectionSpec spec : specs) {
            int idx = markdown.indexOf("## " + spec.title());
            assertThat(idx).as("heading ## %s", spec.title()).isGreaterThan(prev);
            prev = idx;
        }
    }

    private static RoleAgentFactBundle adminPulseBundle() {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("school_count", "TOTAL", 8, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "TOTAL", 80, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 42, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 21, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_not_approved_total", "TOTAL", 38, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "BOOKED", 6, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "CANCELLED", 40, AS_OF),
                        new RoleAgentFactRows.AggregateRow("appointment_status", "COMPLETED", 152, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_enrollment", "APPROVED", 9, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_enrollment", "PENDING", 2, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_request_total", "TOTAL", 31, AS_OF),
                        new RoleAgentFactRows.AggregateRow("ai_failure_total", "TOTAL", 0, AS_OF),
                        new RoleAgentFactRows.AggregateRow("rag_index_status", "SUCCESS", 1, AS_OF)
                ),
                List.of(),
                List.of(),
                List.of(),
                AS_OF);
    }

    private static FactCatalog adminPulseCatalog() {
        RoleAgentFactBundle bundle = adminPulseBundle();
        AdminGovernanceReport report = new AdminGovernanceMonitorEngine()
                .evaluate(RoleAgentAnalysisType.PLATFORM_PULSE, bundle, 90);
        return FactCatalogBuilders.forAdmin(RoleAgentAnalysisType.PLATFORM_PULSE, bundle, report, "");
    }
}
