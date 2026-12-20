package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.service.narrative.FactLevelClaimRule;
import com.jiakao.ydt.agent.role.service.narrative.FactPairRule;
import com.jiakao.ydt.agent.role.service.narrative.NarrativeVerifier;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 交付物与叙事事实门禁门面（SPEC-06 FR-06-05 / §9 / T6-4）。
 *
 * <p>保留全部公开方法签名与嵌套公共类型（{@link KnowledgeEvidence}、
 * {@link DeliveryVocabulary}、{@link FactPair}），实际规则判定已拆分至
 * {@link NarrativeVerifier} 及其 6 组独立规则与 {@link FactLevelClaimRule}。</p>
 */
@Component
public class RoleAgentNarrativeVerifier {

    private final NarrativeVerifier narrativeVerifier;
    private final FactLevelClaimRule factLevelClaimRule;

    public RoleAgentNarrativeVerifier() {
        this(new NarrativeVerifier());
    }

    public RoleAgentNarrativeVerifier(NarrativeVerifier narrativeVerifier) {
        this.narrativeVerifier = narrativeVerifier == null ? new NarrativeVerifier() : narrativeVerifier;
        this.factLevelClaimRule = this.narrativeVerifier.factLevelClaimRule();
    }

    /**
     * §10.1.6 明确降级出口用的知识证据：题库引用属于公开知识，不是业务事实。
     */
    public record KnowledgeEvidence(List<String> citations) {

        public static final KnowledgeEvidence EMPTY = new KnowledgeEvidence(List.of());

        public KnowledgeEvidence {
            citations = List.copyOf(citations == null ? List.of() : citations);
        }

        public static KnowledgeEvidence of(String... citations) {
            return new KnowledgeEvidence(citations == null ? List.of() : List.of(citations));
        }

        public boolean isEmpty() {
            return citations.isEmpty();
        }
    }

    /**
     * 交付物门禁会接受的最小视图（E1）：允许的数字、已知的展示名、允许的状态标签。
     */
    public record DeliveryVocabulary(List<String> numbers, List<String> names, List<String> statuses) {

        public static final DeliveryVocabulary EMPTY =
                new DeliveryVocabulary(List.of(), List.of(), List.of());

        public DeliveryVocabulary {
            numbers = List.copyOf(numbers == null ? List.of() : numbers);
            names = List.copyOf(names == null ? List.of() : names);
            statuses = List.copyOf(statuses == null ? List.of() : statuses);
        }

        public boolean isEmpty() {
            return numbers.isEmpty() && names.isEmpty() && statuses.isEmpty();
        }
    }

    /** SPEC-02A FR-2A-07 / §10.1：事实门禁成对校验的键值绑定项。 */
    public record FactPair(String keyType, String key, String metric, String value) {
    }

    public DeliveryVocabulary deliveryVocabulary(
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence) {
        return factLevelClaimRule.deliveryVocabulary(trustedRoleData, knowledgeEvidence);
    }

    public boolean isSafeDelivery(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence) {
        return isSafeDelivery(text, trustedRoleData, knowledgeEvidence, null);
    }

    public boolean isSafeDelivery(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return isSafeDelivery(text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, Set.of());
    }

    public boolean isSafeDelivery(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> planBudgetNumbers) {
        return deliveryViolation(
                text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, planBudgetNumbers).isEmpty();
    }

    public String factPairViolation(String text, List<FactPair> pairs, int lineNumber) {
        return FactPairRule.factPairViolation(text, pairs, lineNumber);
    }

    public static List<FactPair> extractFactPairs(RoleAgentFactBundle bundle) {
        return FactPairRule.extractFactPairs(bundle);
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence) {
        return deliveryViolation(text, trustedRoleData, knowledgeEvidence, null);
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return deliveryViolation(text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, Set.of());
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> planBudgetNumbers) {
        return narrativeVerifier.deliveryViolation(
                text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, planBudgetNumbers);
    }

    public Set<String> deliveryStatusTokens(RoleAgentFactBundle trustedRoleData) {
        return factLevelClaimRule.deliveryStatusTokens(trustedRoleData);
    }

    public Set<String> deliveryAllowedTokens(RoleAgentFactBundle trustedRoleData) {
        return factLevelClaimRule.deliveryAllowedTokens(trustedRoleData);
    }

    public String verifiedOrFallback(String candidate, Set<String> allowedTokens, String fallback) {
        return factLevelClaimRule.verifiedOrFallback(candidate, allowedTokens, fallback);
    }

    public String verifiedOrFallback(
            String candidate,
            Set<String> allowedTokens,
            String fallback,
            RoleAgentFactBundle facts) {
        return factLevelClaimRule.verifiedOrFallback(candidate, allowedTokens, fallback, facts);
    }

    public boolean isSafe(String candidate, Set<String> allowedTokens) {
        return factLevelClaimRule.isSafe(candidate, allowedTokens);
    }

    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary) {
        return factLevelClaimRule.isSafe(candidate, allowedTokens, deterministicSummary);
    }

    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary,
            RoleAgentFactBundle facts) {
        return factLevelClaimRule.isSafe(candidate, allowedTokens, deterministicSummary, facts);
    }

    static String stripMarkdownStructure(String line) {
        return NarrativeVerifier.stripMarkdownStructure(line);
    }

    static boolean isTableSeparator(String line) {
        return NarrativeVerifier.isTableSeparator(line);
    }
}
