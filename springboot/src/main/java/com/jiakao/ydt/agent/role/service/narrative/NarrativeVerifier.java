package com.jiakao.ydt.agent.role.service.narrative;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 交付物规则调度门面（SPEC-06 §9.2 / T6-4）。
 *
 * <p>按确定性顺序逐行、逐非结构单元格执行 6 组规则：
 * {@link IdentityAmbiguityRule} → {@link NumberConsistencyRule} →
 * {@link FactPairRule} → {@link StatusClaimRule} →
 * {@link WriteOperationImperativeRule} → {@link UnknownNameCandidateRule}。</p>
 */
public final class NarrativeVerifier {

    private final List<NarrativeRule> rules;
    private final FactLevelClaimRule factLevelClaimRule;

    public NarrativeVerifier() {
        this(
                List.of(
                        new IdentityAmbiguityRule(),
                        new NumberConsistencyRule(),
                        new FactPairRule(),
                        new StatusClaimRule(),
                        new WriteOperationImperativeRule(),
                        new UnknownNameCandidateRule()),
                new FactLevelClaimRule());
    }

    public NarrativeVerifier(List<NarrativeRule> rules, FactLevelClaimRule factLevelClaimRule) {
        this.rules = List.copyOf(rules);
        this.factLevelClaimRule = factLevelClaimRule == null ? new FactLevelClaimRule() : factLevelClaimRule;
    }

    public List<String> ruleIds() {
        return rules.stream().map(NarrativeRule::ruleId).toList();
    }

    public FactLevelClaimRule factLevelClaimRule() {
        return factLevelClaimRule;
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return deliveryViolation(text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, Set.of());
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> planBudgetNumbers) {
        if (text == null || text.isBlank()) {
            return "交付物为空";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text);
        DeliveryFacts deliveryFacts = DeliveryFacts.of(
                trustedRoleData == null ? List.of() : factLevelClaimRule.factRows(trustedRoleData),
                knowledgeEvidence,
                factLevelClaimRule.cohortNumbers(trustedRoleData),
                FactPairRule.extractFactPairs(trustedRoleData),
                planBudgetNumbers);
        Set<String> statusTokens = factLevelClaimRule.deliveryStatusTokens(trustedRoleData);

        String[] lines = redacted.split("\r?\n", -1);
        String[] stripped = new String[lines.length];
        boolean[] skipped = new boolean[lines.length];
        for (int index = 0; index < lines.length; index++) {
            stripped[index] = DeliveryFacts.stripMarkdownStructure(lines[index]);
            skipped[index] = stripped[index].isBlank() || DeliveryFacts.isTableSeparator(stripped[index]);
        }
        String[] paragraphNames = DeliveryFacts.paragraphNames(stripped, skipped, deliveryFacts);
        boolean[][] structuralCells = DeliveryFacts.structuralTableCellsByLine(stripped, skipped);

        for (int index = 0; index < lines.length; index++) {
            if (skipped[index]) {
                continue;
            }
            String violation = lineViolation(
                    stripped[index], index + 1, deliveryFacts, statusTokens,
                    paragraphNames[index], structuralCells[index], analysisPeriodDays);
            if (!violation.isEmpty()) {
                return violation;
            }
        }
        return "";
    }

    public List<RuleResult> evaluateAll(
            String text,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return evaluateAll(text, trustedRoleData, knowledgeEvidence, analysisPeriodDays, Set.of());
    }

    public List<RuleResult> evaluateAll(
            String text,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> planBudgetNumbers) {
        if (text == null || text.isBlank()) {
            return List.of(RuleResult.fail("empty_delivery", "交付物为空", ""));
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text);
        DeliveryFacts deliveryFacts = DeliveryFacts.of(
                trustedRoleData == null ? List.of() : factLevelClaimRule.factRows(trustedRoleData),
                knowledgeEvidence,
                factLevelClaimRule.cohortNumbers(trustedRoleData),
                FactPairRule.extractFactPairs(trustedRoleData),
                planBudgetNumbers);
        Set<String> statusTokens = factLevelClaimRule.deliveryStatusTokens(trustedRoleData);

        String[] lines = redacted.split("\r?\n", -1);
        String[] stripped = new String[lines.length];
        boolean[] skipped = new boolean[lines.length];
        for (int index = 0; index < lines.length; index++) {
            stripped[index] = DeliveryFacts.stripMarkdownStructure(lines[index]);
            skipped[index] = stripped[index].isBlank() || DeliveryFacts.isTableSeparator(stripped[index]);
        }
        String[] paragraphNames = DeliveryFacts.paragraphNames(stripped, skipped, deliveryFacts);
        boolean[][] structuralCells = DeliveryFacts.structuralTableCellsByLine(stripped, skipped);

        List<RuleResult> failures = new ArrayList<>();
        for (int index = 0; index < lines.length; index++) {
            if (skipped[index]) {
                continue;
            }
            String[] cells = stripped[index].split("\\|", -1);
            String[] boundNames = resolveBoundNames(cells, deliveryFacts);
            for (int cellIndex = 0; cellIndex < cells.length; cellIndex++) {
                if (cellIndex < structuralCells[index].length && structuralCells[index][cellIndex]) {
                    continue;
                }
                NarrativeRuleContext context = new NarrativeRuleContext(
                        cells[cellIndex], index + 1, boundNames[cellIndex], paragraphNames[index],
                        deliveryFacts, statusTokens, analysisPeriodDays);
                for (NarrativeRule rule : rules) {
                    RuleResult result = rule.evaluate(context);
                    if (!result.passed()) {
                        failures.add(result);
                    }
                }
            }
        }
        return List.copyOf(failures);
    }

    public static String stripMarkdownStructure(String line) {
        return DeliveryFacts.stripMarkdownStructure(line);
    }

    public static boolean isTableSeparator(String line) {
        return DeliveryFacts.isTableSeparator(line);
    }

    /**
     * Fact-Grounded 分层安全门禁桥接：仅复用写操作自执行声明规则与虚构人名规则，
     * 不触发整篇数字一致/键值成对/状态词字符级拒杀。
     */
    public static String factGroundedSafetyViolation(String text, Set<String> knownEntityNames) {
        if (text == null || text.isBlank()) {
            return "";
        }
        WriteOperationImperativeRule writeRule = new WriteOperationImperativeRule();
        DeliveryFacts emptyFacts = DeliveryFacts.of(
                List.of(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, Set.of(), List.of());
        String[] lines = text.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String stripped = DeliveryFacts.stripMarkdownStructure(lines[i]);
            if (stripped.isBlank() || DeliveryFacts.isTableSeparator(stripped)) {
                continue;
            }
            NarrativeRuleContext ctx = new NarrativeRuleContext(
                    stripped, i + 1, null, null, emptyFacts, DeliveryFacts.STATUS_WORDS, null);
            RuleResult writeRes = writeRule.evaluate(ctx);
            if (!writeRes.passed()) {
                return writeRes.violationMessage();
            }
            List<String> unknownNames = DeliveryFacts.unknownNameCandidatesForGrounded(stripped, knownEntityNames);
            if (!unknownNames.isEmpty()) {
                return "第" + (i + 1) + "行的姓名 " + unknownNames.get(0) + " 不在服务端事实中";
            }
        }
        return "";
    }

    /**
     * 复用 {@link DeliveryFacts#numbersIn} 抽取需要核验的业务数值（已排除日期、序数、阶段、周期等自然中文表达）。
     */
    public static Set<String> numbersInText(String text, Integer analysisPeriodDays) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        return DeliveryFacts.numbersIn(text, analysisPeriodDays);
    }

    private String lineViolation(
            String line,
            int lineNumber,
            DeliveryFacts facts,
            Set<String> statusTokens,
            String paragraphName,
            boolean[] structuralCells,
            Integer analysisPeriodDays) {
        String[] cells = line.split("\\|", -1);
        String[] boundNames = resolveBoundNames(cells, facts);
        for (int index = 0; index < cells.length; index++) {
            if (index < structuralCells.length && structuralCells[index]) {
                continue;
            }
            NarrativeRuleContext context = new NarrativeRuleContext(
                    cells[index], lineNumber, boundNames[index], paragraphName,
                    facts, statusTokens, analysisPeriodDays);
            for (NarrativeRule rule : rules) {
                RuleResult result = rule.evaluate(context);
                if (!result.passed()) {
                    return result.violationMessage();
                }
            }
        }
        return "";
    }

    private static String[] resolveBoundNames(String[] cells, DeliveryFacts facts) {
        String[] boundNames = new String[cells.length];
        String lastBefore = null;
        for (int index = 0; index < cells.length; index++) {
            Set<String> names = facts.knownNamesIn(cells[index]);
            if (names.size() == 1) {
                lastBefore = names.iterator().next();
            }
            boundNames[index] = names.size() == 1 ? names.iterator().next() : lastBefore;
        }
        String nextAfter = null;
        for (int index = cells.length - 1; index >= 0; index--) {
            Set<String> names = facts.knownNamesIn(cells[index]);
            if (names.size() == 1) {
                nextAfter = names.iterator().next();
            }
            if (boundNames[index] == null) {
                boundNames[index] = nextAfter;
            }
        }
        return boundNames;
    }
}
