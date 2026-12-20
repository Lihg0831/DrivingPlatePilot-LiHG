package com.jiakao.ydt.agent.role.service.narrative;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 FR-06-05 / T6-4:
 * 验证器规则拆分（{@link NarrativeVerifier} 与 6 组行级规则 + {@link FactLevelClaimRule}）的单元测试。
 */
class NarrativeRulesTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 13, 10, 0);

    @Test
    void narrativeVerifierExecutesSixRulesInDeterministicOrder() {
        NarrativeVerifier verifier = new NarrativeVerifier();
        assertThat(verifier.ruleIds()).containsExactly(
                "identity_ambiguity",
                "number_consistency",
                "fact_pair",
                "status_claim",
                "write_operation_imperative",
                "unknown_name_candidate");
    }

    @Test
    void individualRulesMatchExactViolationContracts() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(10L, "教练陈明", 14, 12, 20, AS_OF)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 20L, AS_OF),
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT3", 9L, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, AS_OF)),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                101L, "同名学员", 1, 2, new BigDecimal("60"), 60, new BigDecimal("50"), 2, AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                102L, "同名学员", 1, 3, new BigDecimal("85"), 85, new BigDecimal("100"), 0, AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        NarrativeVerifier verifier = new NarrativeVerifier();

        // 1. Identity ambiguity
        assertThat(verifier.deliveryViolation("同名学员成绩60分。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("无法唯一确定对应事实主体");

        // 2. Number consistency
        assertThat(verifier.deliveryViolation("教练陈明带教99名学员。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("数字 99 不在服务端事实中");

        // 3. Fact pair
        assertThat(verifier.deliveryViolation("科目二 9 次培训。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("键值对(科目二=9)");

        // 4. Status claim
        assertThat(verifier.deliveryViolation("教练陈明状态异常。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("状态词 异常 未被服务端事实支持");

        // 5. Write operation rule: blocks AI self-execution claims & destructive commands, allows normal advice
        assertThat(verifier.deliveryViolation("我已为您分配学员给教练陈明。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("写操作动词 分配 不被允许");
        assertThat(verifier.deliveryViolation("请删除教练陈明记录。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("写操作动词 删除 不被允许");
        assertThat(verifier.deliveryViolation("建议为待分配教练合理分配学员并及时通知。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .isEmpty();

        // 6. Unknown name candidate (same prefix+length shape "教练王五")
        assertThat(verifier.deliveryViolation("教练王五：带教14名学员。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 30))
                .contains("姓名 教练王五 不在服务端事实中");
    }

    @Test
    void factLevelClaimRulePreservesShortNarrativeGroundingAndFallback() {
        FactLevelClaimRule rule = new FactLevelClaimRule();
        Set<String> allowed = Set.of("当前", "范围", "有", "3", "条", "记录");
        assertThat(rule.verifiedOrFallback("当前范围有3条记录", allowed, "兜底摘要"))
                .isEqualTo("当前范围有3条记录");
        assertThat(rule.verifiedOrFallback("当前范围有9条记录", allowed, "兜底摘要"))
                .isEqualTo("兜底摘要");
    }

    @Test
    void zeroDegradationRuleFixesEliminateFalsePositivesWhilePreservingAntiHallucination() {
        RoleAgentFactBundle studentFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_question_count", "SUBJECT", 14, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_topic_groups", "COUNT", 2, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "高速公路", 10, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "交通标志", 4, AS_OF),
                        new RoleAgentFactRows.AggregateRow("stubborn_wrong_count", "COUNT", 6, AS_OF)),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                1L, "本人", 1, 5, new BigDecimal("84"), 86,
                                new BigDecimal("40"), 18, 14, List.of(10, 4), AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                1L, "学员小明", 1, 5, new BigDecimal("84"), 86,
                                new BigDecimal("40"), 18, 14, List.of(10, 4), AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        RoleAgentNarrativeVerifier.KnowledgeEvidence rag = new RoleAgentNarrativeVerifier.KnowledgeEvidence(
                List.of("高速公路最高车速不得超过120公里/小时，违规一次记6分。"));
        NarrativeVerifier verifier = new NarrativeVerifier();

        // 1. RAG numbers alongside bound name ("本人") MUST pass, while fabricated 888 still rejected
        assertThat(verifier.deliveryViolation(
                "本人需重点复盘高速公路限速120公里/小时与记6分规则。", studentFacts, rag, 365))
                .as("同段含本人与RAG真实交规数字必须放行")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "本人需重点复盘高速公路888分规则。", studentFacts, rag, 365))
                .as("同段编造数字仍必须拦截")
                .contains("数字 888");

        // 2. Everyday Chinese prose for status words passes; true unsupported status assertions still rejected
        assertThat(verifier.deliveryViolation(
                "保持正常复习节奏，已完成5次模拟考试，避免考试失败，当前模拟平均分84分。",
                studentFacts, rag, 365))
                .as("日常复习建议中的正常/已完成/避免失败必须放行")
                .isEmpty();

        // 3. Structural ordinals, short dates, and stubborn threshold phrasing masked cleanly
        assertThat(verifier.deliveryViolation(
                "第1阶段重点攻克错2次以上的顽固错题，建议12月25日前连续2次模拟稳定巩固，近30天保持刷题习惯。",
                studentFacts, rag, 365, Set.of("30")))
                .as("结构序数、短月日、错2次及以上与诊断窗口30天必须放行")
                .isEmpty();

        // 4. Business compounds with 2-char suffix after "学员" pass, while real unknown name still rejected
        assertThat(verifier.deliveryViolation(
                "本方案适合学员备考，帮助学员提分，满足学员要求，利于学员冲刺。",
                studentFacts, rag, 365))
                .as("学员备考/学员提分/学员要求/学员冲刺不是虚构姓名")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "学员王五 模拟平均分84分。",
                studentFacts, rag, 365))
                .as("真正的事实外人名仍必须拦截")
                .contains("姓名 学员王五");

        // 5. FactPair allows chapter-count-of-chapters ("薄弱章节共 2 个") & stubborn separation, rejects swapped count
        assertThat(verifier.deliveryViolation(
                "当前薄弱章节共 2 个，高速公路涉及顽固错题 4 题，交通标志 4 题。",
                studentFacts, rag, 365))
                .as("章节个数计数与顽固错题隔开表述必须放行")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "高速公路 4 题，交通标志 10 题。",
                studentFacts, rag, 365))
                .as("真实的章节错题键值对篡改仍必须拦截")
                .contains("键值对(高速公路=4)");
    }
}
