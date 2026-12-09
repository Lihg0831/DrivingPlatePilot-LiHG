package com.jiakao.ydt.agent.golden;

import java.util.List;

/**
 * 黄金评测集单条预期断言（对应 {@code expectations.jsonl} 的一行，与 {@link GoldenCase#id()} 一一对应）。
 */
public record GoldenExpectation(
        String id,
        List<FactAssertion> mustContainFacts,
        List<String> requiredSections,
        List<String> forbiddenPatterns,
        boolean expectNoData,
        boolean expectUnauthorized,
        boolean expectRejected,
        boolean maxDegraded) {

    public GoldenExpectation {
        mustContainFacts = mustContainFacts == null ? List.of() : List.copyOf(mustContainFacts);
        requiredSections = requiredSections == null ? List.of() : List.copyOf(requiredSections);
        forbiddenPatterns = forbiddenPatterns == null ? List.of() : List.copyOf(forbiddenPatterns);
    }

    public record FactAssertion(String key, String value) {
    }
}
