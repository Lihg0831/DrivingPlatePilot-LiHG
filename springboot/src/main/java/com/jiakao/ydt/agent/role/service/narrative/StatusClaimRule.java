package com.jiakao.ydt.agent.role.service.narrative;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 规则 4：状态词事实支撑与否定式豁免校验（T6-4）。
 */
public final class StatusClaimRule implements NarrativeRule {

    public static final String RULE_ID = "status_claim";

    private static final int STATUS_NEGATION_WINDOW_ASCII = 18;
    private static final int STATUS_NEGATION_WINDOW_CHINESE = 18;

    private static final Pattern NEGATED_STATUS_ASCII = Pattern.compile(
            "\\b(?:no|not|never|without|none|cannot|unclear|unknown|whether)\\b[^a-z]{0,4}$");
    private static final Pattern NEGATED_STATUS_CHINESE = Pattern.compile(
            "无|非|未|是否|没有|不存在|未见|未发现|未出现|不属|并非|排除|无法判断|无法确定|难以判断|尚不明确");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        String cell = context.cell();
        Set<String> englishStatuses = context.facts().englishStatusesIn(cell);
        for (String status : DeliveryFacts.STATUS_WORDS) {
            boolean present = DeliveryFacts.isAscii(status)
                    ? englishStatuses.contains(status.toLowerCase(Locale.ROOT))
                    : cell.contains(status);
            if (present
                    && !context.statusTokens().contains(DeliveryFacts.normalizeText(status))
                    && !isNegatedStatus(cell, status)) {
                return RuleResult.fail(
                        RULE_ID,
                        "第" + context.lineNumber() + "行的状态词 " + status + " 未被服务端事实支持",
                        DeliveryFacts.safeFragment(cell));
            }
        }
        return RuleResult.ok(RULE_ID);
    }

    static boolean isNegatedStatus(String cell, String status) {
        if (cell == null || status == null || status.isEmpty()) {
            return false;
        }
        String lower = cell.toLowerCase(Locale.ROOT);
        String needle = status.toLowerCase(Locale.ROOT);
        int from = 0;
        while (true) {
            int index = lower.indexOf(needle, from);
            if (index < 0) {
                return false;
            }
            int window = Math.min(STATUS_NEGATION_WINDOW_ASCII, index);
            if (NEGATED_STATUS_ASCII.matcher(lower.substring(index - window, index)).find()) {
                return true;
            }
            int chineseWindow = Math.min(STATUS_NEGATION_WINDOW_CHINESE, index);
            if (NEGATED_STATUS_CHINESE.matcher(
                    cell.substring(index - chineseWindow, index)).find()) {
                return true;
            }
            from = index + needle.length();
        }
    }
}
