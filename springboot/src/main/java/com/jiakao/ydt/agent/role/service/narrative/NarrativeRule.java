package com.jiakao.ydt.agent.role.service.narrative;

/**
 * 交付物事实门禁规则接口（SPEC-06 §9.1 / T6-4）。
 */
public interface NarrativeRule {

    String ruleId();

    RuleResult evaluate(NarrativeRuleContext context);
}
