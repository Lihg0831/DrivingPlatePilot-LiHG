package com.jiakao.ydt.agent.role.service.narrative;

/**
 * 规则 1：同名主体歧义校验（T6-4）。
 */
public final class IdentityAmbiguityRule implements NarrativeRule {

    public static final String RULE_ID = "identity_ambiguity";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        for (String name : context.knownNamesInCell()) {
            if (context.facts().isAmbiguous(name)) {
                return RuleResult.fail(
                        RULE_ID,
                        "第" + context.lineNumber() + "行的人名 " + name + " 无法唯一确定对应事实主体",
                        DeliveryFacts.safeFragment(context.cell()));
            }
        }
        return RuleResult.ok(RULE_ID);
    }
}
