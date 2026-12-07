package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02A FR-2A-07 / §10 / AC-2A-07:
 * Verifies FactPair key-value binding pilot:
 * - Rejects cross-paired tokens even when both key and value exist separately in facts
 *   (e.g., "高速公路 59.25", "章节 8");
 * - Accepts exact valid pairs without false-positive degradation on normal reports.
 */
class FactPairGroundingPilotTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 7, 10, 0, 0);

    @Test
    void rejectsCrossPairedChapterOrSubjectNumbersAndAcceptsExactPairs() {
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        List<RoleAgentNarrativeVerifier.FactPair> pairs = List.of(
                new RoleAgentNarrativeVerifier.FactPair("CHAPTER", "高速公路", "wrong_count", "3"),
                new RoleAgentNarrativeVerifier.FactPair("CHAPTER", "交通标志", "accuracy", "59.25"),
                new RoleAgentNarrativeVerifier.FactPair("SUBJECT", "科目一", "exam_count", "8"),
                new RoleAgentNarrativeVerifier.FactPair("STATUS", "已批准", "enrollment", "12")
        );

        // Both "高速公路" and "59.25" exist in facts, but paired wrongly -> MUST reject
        String wrongChapterPair = verifier.factPairViolation("重点薄弱项：高速公路 59.25%，需专项强化。", pairs, 1);
        assertThat(wrongChapterPair).isNotEmpty().contains("高速公路");

        // "章节 8" where 8 belongs to SUBJECT "科目一", not a CHAPTER -> MUST reject
        String wrongGenericChapter = verifier.factPairViolation("薄弱分析：章节 8 错题集中。", pairs, 2);
        assertThat(wrongGenericChapter).isNotEmpty();

        // Exact valid pairs -> MUST pass
        assertThat(verifier.factPairViolation("高速公路 3 题错误，交通标志 59.25%，科目一 8 次模考。", pairs, 3))
                .isEmpty();

        // Normal prose with no extractable pair mismatch -> falls back safely without false positive
        assertThat(verifier.factPairViolation("建议本周优先复习交通标志与安全行车规范，保持练习节奏。", pairs, 4))
                .isEmpty();
    }

    @Test
    void extractsFactPairsFromBundleAndRejectsCrossPairedAggregateValuesInDelivery() {
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, NOW),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 12L, NOW),
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 20L, NOW),
                        new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT3", 9L, NOW)
                ),
                List.of(),
                NOW);

        // Correct subject-count pairing passes
        String validDelivery = "## 平台概览\n科目二 20 次培训，科目三 9 次培训，已批准 35 条，待处理 12 条。";
        assertThat(verifier.deliveryViolation(validDelivery, facts, null, 30)).isEmpty();

        // Swapped subject-count pairing ("科目二 9" when 9 belongs to SUBJECT3, not SUBJECT2) MUST be rejected
        String swappedDelivery = "## 平台概览\n科目二 9 次培训，已批准 35 条。";
        assertThat(verifier.deliveryViolation(swappedDelivery, facts, null, 30)).isNotEmpty();
    }
}
