package com.jiakao.ydt.agent.role.service.narrative;

/**
 * 单条叙事/交付物规则的校验结果（SPEC-06 §9.1 / T6-4）。
 */
public record RuleResult(
        boolean passed,
        String ruleId,
        String violationMessage,
        String sanitizedFragment) {

    public RuleResult {
        ruleId = ruleId == null ? "" : ruleId;
        violationMessage = violationMessage == null ? "" : violationMessage;
        sanitizedFragment = sanitizedFragment == null ? "" : sanitizedFragment;
    }

    public static RuleResult ok(String ruleId) {
        return new RuleResult(true, ruleId, "", "");
    }

    public static RuleResult fail(String ruleId, String violationMessage, String sanitizedFragment) {
        return new RuleResult(false, ruleId, violationMessage, sanitizedFragment);
    }
}
