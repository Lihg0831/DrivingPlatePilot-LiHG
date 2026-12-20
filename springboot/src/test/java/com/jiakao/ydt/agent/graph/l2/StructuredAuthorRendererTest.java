package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-04 FR-04-06 / §13 / T4-4:
 * Tests StructuredAuthorContract & StructuredAuthorRenderer across all 4 production graphs:
 * valid JSON + heading order, unknown section rejection, missing section rejection,
 * invalid JSON rejection, FactPair mismatch rejection, and student completeness verification.
 */
class StructuredAuthorRendererTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 10, 10, 0, 0);

    private final StructuredAuthorRenderer renderer =
            new StructuredAuthorRenderer(new ObjectMapper(), new RoleAgentNarrativeVerifier());

    @Test
    void rendersValidJsonForAllFourGraphsInExactContractOrder() {
        // 1. STUDENT (7 headings + completeness > 200 code points + sentence-final punctuation)
        RoleAgentFactBundle studentFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_question_count", "SUBJECT", 14, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "高速公路", 10, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "交通标志", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type_count", "单选题", 10, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type_count", "判断题", 4, AS_OF)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        1L, "本人", 1, 5, new BigDecimal("84.0"), 86,
                        new BigDecimal("40.0"), 18, 14, List.of(10, 4, 10, 4), AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        String studentJson = """
                ```json
                {
                  "headline": "本次模拟平均分84分，优先复练高速公路与交通标志错题",
                  "plainActions": [
                    "先复练高速公路10道错题并核对错因",
                    "复练交通标志4道错题与单选题薄弱项"
                  ],
                  "sections": [
                    {"key": "next_actions", "title": "下一步行动", "markdown": "1. 核对高速公路10道错题并记录错因。\\n2. 复练交通标志4道错题并观察正确率变化。\\n3. 复习单选题与判断题易错要点并持续留档。"},
                    {"key": "daily_volume", "title": "每日题量", "markdown": "本次分析范围内模拟考试共5次，平均分84分，最近一次86分，错题本累计14题。"},
                    {"key": "review_frequency", "title": "复习频次", "markdown": "当前复习频次建议保持中档节奏，按常规节奏分批复练并持续观察成绩趋势。"},
                    {"key": "wrong_type_dist", "title": "错题类型分布", "markdown": "单选题10题，判断题4题，其中单选题错题最多、判断题其次。"},
                    {"key": "weak_chapter_dist", "title": "薄弱章节分布", "markdown": "高速公路10题，交通标志4题，高速公路错题最多，需优先巩固。"},
                    {"key": "targeted_practice", "title": "针对性练习动作", "markdown": "动作：复练高速公路与单选题；目标：该项在现有错题中最多；完成标准：同类型题能连续两次做对。"},
                    {"key": "daily_advice", "title": "每日练习建议", "markdown": "第一阶段：复练高速公路错题，时长档位常规，完成标准为错题能独立答对。\\n第二阶段：复习交通标志要点，时长档位短，完成标准为易混标志不再混淆。\\n第三阶段：核对判断题薄弱项，时长档位常规，完成标准为连续两次答对。"}
                  ]
                }
                ```
                """;

        StructuredAuthorRenderer.RenderResult studentResult = renderer.renderAndVerify(
                "student_driving_graph", studentJson, studentFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30);

        assertThat(studentResult.valid()).as("violation=%s", studentResult.violationReason()).isTrue();
        assertThat(studentResult.headline()).contains("84");
        assertThat(studentResult.plainActions()).hasSize(2);
        assertThat(AgentGraphResultAssembler.isCompleteReport(studentResult.markdown())).isTrue();
        assertHeadingOrder(studentResult.markdown(),
                "## 每日题量", "## 复习频次", "## 错题类型分布", "## 薄弱章节分布",
                "## 针对性练习动作", "## 每日练习建议", "## 下一步行动");

        // 2. COACH (4 headings)
        RoleAgentFactBundle coachFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        2L, "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", true, AS_OF)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        2L, "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                        new BigDecimal("50.0"), 5, AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        String coachJson = """
                {
                  "headline": "学员甲最近模拟55分，需重点关注理论薄弱项",
                  "plainActions": ["复核学员甲最近模拟55分的错题记录"],
                  "sections": [
                    {"key": "teaching_focus", "title": "本期教学重点", "markdown": "重点关注学员甲，最近模拟55分、平均分58分。"},
                    {"key": "student_groups", "title": "按优先级排序的学员分组建议", "markdown": "优先组：学员甲（模拟6次、通过率50%）。"},
                    {"key": "training_actions", "title": "每个重点对应的训练动作", "markdown": "复核学员甲错题5条记录，安排针对性复练。"},
                    {"key": "review_rhythm", "title": "复习节奏", "markdown": "按常规节奏观察学员甲后续模拟成绩变化。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult coachResult = renderer.renderAndVerify(
                "coach_teaching_graph", coachJson, coachFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30);
        assertThat(coachResult.valid()).as("violation=%s", coachResult.violationReason()).isTrue();
        assertHeadingOrder(coachResult.markdown(),
                "## 本期教学重点", "## 按优先级排序的学员分组建议", "## 每个重点对应的训练动作", "## 复习节奏");

        // 3. SCHOOL (3 headings)
        RoleAgentFactBundle schoolFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(10L, "教练陈明", 14, 12, 20, AS_OF)),
                List.of(new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        String schoolJson = """
                {
                  "headline": "教练陈明在带14名学员，需复核负荷情况",
                  "plainActions": ["复核教练陈明排班与学员负荷记录"],
                  "sections": [
                    {"key": "operation_conclusion", "title": "运营结论", "markdown": "已批准报名35人，教练陈明带教学员14名、待办预约12项。"},
                    {"key": "priority_issues", "title": "优先级问题清单", "markdown": "重点复核教练陈明高负荷情况，依据教练负荷记录，建议动作：复核排班记录并确认负荷状态。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖教练负荷与报名状态聚合记录。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult schoolResult = renderer.renderAndVerify(
                "school_operation_graph", schoolJson, schoolFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30);
        assertThat(schoolResult.valid()).as("violation=%s", schoolResult.violationReason()).isTrue();
        assertHeadingOrder(schoolResult.markdown(),
                "## 运营结论", "## 优先级问题清单", "## 数据覆盖范围");

        // 4. ADMIN (6 headings)
        RoleAgentFactBundle adminFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 12, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        String adminJson = """
                {
                  "headline": "平台已批准报名35条、待处理12条",
                  "plainActions": ["复核待处理报名12条的审核积压情况"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台已批准35条、待处理12条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理12条，需关注流转进度。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "上述指标全部来自平台聚合报名状态记录。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "需人工复核待处理12条记录的审核进度。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖平台聚合报名统计，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "本次编排仅基于只读聚合事实生成报告，未涉及写操作。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult adminResult = renderer.renderAndVerify(
                "admin_governance_graph", adminJson, adminFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30);
        assertThat(adminResult.valid()).as("violation=%s", adminResult.violationReason()).isTrue();
        assertHeadingOrder(adminResult.markdown(),
                "## 治理结论", "## 风险分级", "## 证据来源", "## 建议处置",
                "## 数据覆盖范围", "## AI 治理检查中与本次编排自身相关的观察");

        String coachSchema = StructuredAuthorContract.jsonSchemaInstruction("coach_teaching_graph");
        assertThat(coachSchema)
                .contains("Markdown 列表")
                .contains("严禁把多个对象用分号挤在同一段");
    }

    @Test
    void rejectsUnknownSectionMissingSectionAndInvalidJson() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        // 1. Invalid JSON
        StructuredAuthorRenderer.RenderResult badJson = renderer.renderAndVerify(
                "school_operation_graph", "not json at all", facts, null, 30);
        assertThat(badJson.valid()).isFalse();
        assertThat(badJson.violationReason()).contains("JSON");

        // 2. Unknown / invented section key
        String inventedKey = """
                {
                  "sections": [
                    {"key": "operation_conclusion", "title": "运营结论", "markdown": "已批准35条。"},
                    {"key": "priority_issues", "title": "优先级问题清单", "markdown": "复核35条记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "仅覆盖报名状态。"},
                    {"key": "invented_extra", "title": "自创章节", "markdown": "不允许自创。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult unknownRes = renderer.renderAndVerify(
                "school_operation_graph", inventedKey, facts, null, 30);
        assertThat(unknownRes.valid()).isFalse();
        assertThat(unknownRes.violationReason()).contains("invented_extra");

        // 3. Missing required section
        String missingSection = """
                {
                  "sections": [
                    {"key": "operation_conclusion", "title": "运营结论", "markdown": "已批准35条。"},
                    {"key": "priority_issues", "title": "优先级问题清单", "markdown": "复核35条记录。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult missingRes = renderer.renderAndVerify(
                "school_operation_graph", missingSection, facts, null, 30);
        assertThat(missingRes.valid()).isFalse();
        assertThat(missingRes.violationReason()).contains("data_coverage");
    }

    @Test
    void rejectsFactPairMismatchAndSanitizesUngroundedHeadlineOrActions() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 20L, AS_OF),
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT3", 9L, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        // Swapped FactPair ("科目二 9" when 9 belongs to SUBJECT3) -> MUST fail
        String swappedPairJson = """
                {
                  "headline": "科目二20次、科目三9次",
                  "plainActions": ["复核科目二培训记录"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "科目二 9 次培训，科目三 20 次培训。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "常规观察。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "来自培训科目聚合统计。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "人工复核记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖聚合统计。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "只读观察。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult pairFail = renderer.renderAndVerify(
                "admin_governance_graph", swappedPairJson, facts, null, 30);
        assertThat(pairFail.valid()).isFalse();
        assertThat(pairFail.violationReason()).contains("科目二");

        // Valid sections, but headline contains fabricated number 999 -> headline stripped to empty, sections still valid
        String ungroundedHeadlineJson = """
                {
                  "headline": "平台异常高达999条",
                  "plainActions": ["请审批全部999条报名", "复核科目二20次培训记录"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "科目二 20 次培训，科目三 9 次培训。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "常规观察。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "来自培训科目聚合统计。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "人工复核记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖聚合统计。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "只读观察。"}
                  ]
                }
                """;
        StructuredAuthorRenderer.RenderResult filtered = renderer.renderAndVerify(
                "admin_governance_graph", ungroundedHeadlineJson, facts, null, 30);
        assertThat(filtered.valid()).isTrue();
        assertThat(filtered.headline()).isEmpty();
        assertThat(filtered.plainActions()).containsExactly("复核科目二20次培训记录");
    }

    @Test
    void jsonSchemaInstructionIsStaticAndDeterministicPerGraph() {
        String s1 = StructuredAuthorContract.jsonSchemaInstruction("student_driving_graph");
        String s2 = StructuredAuthorContract.jsonSchemaInstruction("student_driving_graph");
        assertThat(s1).isEqualTo(s2)
                .contains("daily_volume")
                .contains("next_actions")
                .contains("headline")
                .contains("plainActions");
    }

    @Test
    void extractsBalancedJsonWithProseAndAutoRepairsMissingTrailingPunctuation() {
        RoleAgentFactBundle studentFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_question_count", "SUBJECT", 14, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "高速公路", 10, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "交通标志", 4, AS_OF)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        1L, "本人", 1, 5, new BigDecimal("84.0"), 86,
                        new BigDecimal("40.0"), 18, 14, List.of(10, 4), AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        // Prose before & after JSON + missing trailing '。' on last section
        String proseWrapped = "好的，以下是为您生成的结构化报告：\n```json\n"
                + """
                {
                  "headline": "本次模拟平均分84分，优先复练高速公路10道错题",
                  "plainActions": ["先复练高速公路10道错题"],
                  "sections": [
                    {"key": "daily_volume", "title": "每日题量", "markdown": "模拟考试共5次，平均分84分，最近一次86分，错题本累计14题。"},
                    {"key": "review_frequency", "title": "复习频次", "markdown": "保持中档复习节奏，分批复练并持续观察成绩趋势。"},
                    {"key": "wrong_type_dist", "title": "错题类型分布", "markdown": "按错题本分类逐项复练高频错题。"},
                    {"key": "weak_chapter_dist", "title": "薄弱章节分布", "markdown": "高速公路10题，交通标志4题，高速公路错题最多。"},
                    {"key": "targeted_practice", "title": "针对性练习动作", "markdown": "动作：复练高速公路错题；目标：攻克高频失分点；完成标准：同类型题能连续两次做对。"},
                    {"key": "daily_advice", "title": "每日练习建议", "markdown": "第一阶段：复练高速公路错题。\\n第二阶段：复习交通标志要点。\\n第三阶段：核对复练记录并观察模拟成绩变化。"},
                    {"key": "next_actions", "title": "下一步行动", "markdown": "1. 核对高速公路10道错题并记录错因。\\n2. 复练交通标志4道错题并观察正确率变化"}
                  ]
                }
                """
                + "```\n祝您顺利通过！";

        StructuredAuthorRenderer.RenderResult res = renderer.renderAndVerify(
                "student_driving_graph", proseWrapped, studentFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30);
        assertThat(res.valid()).as("violation=%s", res.violationReason()).isTrue();
        assertThat(res.markdown()).endsWith("。");
    }

    @Test
    void renderAndVerifyPerSectionSeparatesValidAndInvalidSectionsForSurgicalRepair() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 20L, AS_OF),
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT3", 9L, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        String oneSectionBadJson = """
                {
                  "headline": "科目二20次、科目三9次",
                  "plainActions": ["复核科目二20次培训记录"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "科目二 20 次培训，科目三 9 次培训。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "存在999条虚构异常。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "来自培训科目聚合统计。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "人工复核记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖聚合统计。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "只读观察。"}
                  ]
                }
                """;

        StructuredAuthorRenderer.PerSectionRenderResult perSection = renderer.renderAndVerifyPerSection(
                "admin_governance_graph", StructuredAuthorContract.CONTRACT_V1,
                oneSectionBadJson, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                30, java.util.Set.of(), java.util.Set.of());
        assertThat(perSection.structuralOk()).isTrue();
        assertThat(perSection.validSections().keySet()).containsExactlyInAnyOrder(
                "governance_conclusion", "evidence_sources", "recommended_handling",
                "data_coverage", "ai_orchestration_notes");
        assertThat(perSection.failedViolations()).containsOnlyKeys("risk_levels");
        assertThat(perSection.failedViolations().get("risk_levels")).contains("999");
    }

    private static void assertHeadingOrder(String markdown, String... headings) {
        int prevIdx = -1;
        for (String heading : headings) {
            int idx = markdown.indexOf(heading);
            assertThat(idx).as("Expected heading '%s' in markdown:\n%s", heading, markdown).isGreaterThan(prevIdx);
            prevIdx = idx;
        }
    }
}
