package com.jiakao.ydt.agent.role.service.narrative;

import lombok.extern.slf4j.Slf4j;

import java.util.Set;

/**
 * 规则 2：数字一致性校验（含空结果 0 与队列聚合数豁免，T6-4）。
 */
@Slf4j
public final class NumberConsistencyRule implements NarrativeRule {

    public static final String RULE_ID = "number_consistency";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        String effectiveName = context.effectiveName();
        Set<String> boundNumbers = effectiveName == null
                ? context.facts().allNumbers()
                : context.facts().numbersFor(effectiveName);
        String cell = context.cell();
        for (String number : DeliveryFacts.numbersIn(cell, context.analysisPeriodDays())) {
            if (DeliveryFacts.EMPTY_RESULT_ZERO.equals(number)
                    || boundNumbers.contains(number)
                    || context.facts().cohortNumbers().contains(number)
                    || context.facts().knowledgeNumbers().contains(number)
                    || context.facts().planBudgetNumbers().contains(number)) {
                continue;
            }
            String fragment = DeliveryFacts.safeFragment(cell);
            log.warn("ai_agent_delivery_number_rejected line={} number={} bound={} cell={}",
                    context.lineNumber(), number, effectiveName, fragment);
            return RuleResult.fail(
                    RULE_ID,
                    "第" + context.lineNumber() + "行的数字 " + number + " 不在服务端事实中",
                    fragment);
        }
        return RuleResult.ok(RULE_ID);
    }
}
