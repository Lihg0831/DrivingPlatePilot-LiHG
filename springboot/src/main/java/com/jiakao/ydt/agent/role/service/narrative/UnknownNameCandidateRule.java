package com.jiakao.ydt.agent.role.service.narrative;

/**
 * 规则 6：事实外人名候选校验（T6-4）。
 */
public final class UnknownNameCandidateRule implements NarrativeRule {

    public static final String RULE_ID = "unknown_name_candidate";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        for (String candidate : context.facts().unknownNameCandidates(context.cell())) {
            return RuleResult.fail(
                    RULE_ID,
                    "第" + context.lineNumber() + "行的姓名 " + candidate + " 不在服务端事实中",
                    DeliveryFacts.safeFragment(context.cell()));
        }
        return RuleResult.ok(RULE_ID);
    }
}
