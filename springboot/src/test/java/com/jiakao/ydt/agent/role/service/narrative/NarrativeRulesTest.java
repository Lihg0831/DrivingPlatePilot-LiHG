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
}
