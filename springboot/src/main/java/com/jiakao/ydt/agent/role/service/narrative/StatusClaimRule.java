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
    private static final Pattern ADVISORY_PREVENTION_CHINESE = Pattern.compile(
            "避免|防止|预防|减少|降低|以免|杜绝|克服|担心|害怕|不怕|排查|核查|定位|复核|复盘|追踪|监控|监测|防范|警惕|应对|改善|缓解");
    private static final Pattern IDIOMATIC_NORMAL_AFTER = Pattern.compile(
            "^\\s*(?:节奏|范围|水平|现象|复习|发挥|心态|学习|作息|备考|波动|规律|进度|练车|练习|推进|运转|运行|开展|跟进|带教|教学|运营|流转|出勤|表现|训练|审核|审批|秩序|服务|使用|响应|执行)");
    private static final Pattern IDIOMATIC_NORMAL_BEFORE = Pattern.compile(
            "(?:保持|维持|属于|属|很|十分|完全|恢复|回归|趋于|整体|运行|推进|运转|出勤|教学|带教|运营|表现|训练|进展)\\s*$");
    private static final Pattern IDIOMATIC_COMPLETED_STUDY = Pattern.compile(
            "^[^，。；！？、]{0,10}(?:模拟|练习|复习|刷题|学习|题|套|次|轮|遍|阶段|基础|培训|练车|学时|实操|备考|复盘|整理|汇总|采集|核查|分析|统计)");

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
                    && !isNegatedStatus(cell, status)
                    && !isIdiomaticOrAdvisoryStatus(cell, status)) {
                return RuleResult.fail(
                        RULE_ID,
                        "第" + context.lineNumber() + "行的状态词 " + status + " 未被服务端事实支持",
                        DeliveryFacts.safeFragment(cell));
            }
        }
        return RuleResult.ok(RULE_ID);
    }

    static boolean isIdiomaticOrAdvisoryStatus(String cell, String status) {
        if (cell == null || status == null || status.isEmpty() || DeliveryFacts.isAscii(status)) {
            return false;
        }
        boolean matchedAny = false;
        int from = 0;
        while (true) {
            int index = cell.indexOf(status, from);
            if (index < 0) {
                return matchedAny;
            }
            matchedAny = true;
            String before = cell.substring(Math.max(0, index - 12), index);
            String after = cell.substring(index + status.length(),
                    Math.min(cell.length(), index + status.length() + 14));
            boolean ok;
            if ("正常".equals(status)) {
                ok = IDIOMATIC_NORMAL_AFTER.matcher(after).find()
                        || IDIOMATIC_NORMAL_BEFORE.matcher(before).find();
            } else if ("已完成".equals(status)) {
                ok = IDIOMATIC_COMPLETED_STUDY.matcher(after).find();
            } else if ("失败".equals(status) || "异常".equals(status) || "未通过".equals(status)) {
                ok = ADVISORY_PREVENTION_CHINESE.matcher(before).find();
            } else {
                ok = false;
            }
            if (!ok) {
                return false;
            }
            from = index + status.length();
        }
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
