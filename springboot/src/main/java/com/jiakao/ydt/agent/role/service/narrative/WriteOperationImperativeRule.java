package com.jiakao.ydt.agent.role.service.narrative;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则 5：写操作声明与破坏性指令门禁（T6-4 / 体验治理收敛）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>严格阻断 AI 声称自己「已代为执行 / 将自动执行」系统写操作（如「已为您审批」「系统将自动分配」「已帮您删除」）；</li>
 *   <li>严格阻断破坏性/改状态祈使指令（{@code 删除} / {@code 修改状态} / {@code 变更状态}）与原始 ASCII 写动词；</li>
 *   <li>放行面向人工的正常业务建议与状态描述（如「待分配学员教练」「建议为教练合理分配学员」「建议及时通知学员」），
 *       避免真实 L2 报告因正常业务词汇被误杀降级。</li>
 * </ul>
 */
public final class WriteOperationImperativeRule implements NarrativeRule {

    public static final String RULE_ID = "write_operation_imperative";

    private static final List<String> ALL_CN_WRITE_VERBS = List.of(
            "修改状态", "变更状态", "更新状态",
            "删除", "提交", "审批", "批准", "分配", "通知", "发送", "创建");

    private static final List<String> DESTRUCTIVE_CN_VERBS = List.of(
            "修改状态", "变更状态", "删除");

    private static final Pattern AI_SELF_EXECUTION_CLAIM = Pattern.compile(
            "(?:我已为您|我已帮您|已为您|已帮您|已经为您|已经帮您|为您自动|帮您自动"
                    + "|将为您|将帮您|将自动|已自动|正在为您|正在帮您|自动为您|自动帮您"
                    + "|系统已自动|系统将自动|系统已为您|系统将为您|已直接为您|自动执行|已执行)");

    private static final Pattern WRITE_VERB_ASCII = Pattern.compile(
            "(?<![A-Za-z])(submit|approve|assign|notify|send|delete|create)(?![A-Za-z])"
                    + "|change\\s+status|update\\s+status|modify\\s+status",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> WRITE_VERB_DESCRIPTIVE_WORDS = Set.of(
            "未", "无", "已", "非", "没", "待",
            "时间", "时效", "逻辑", "规则", "流程", "机制", "权限", "情况", "环节",
            "数量", "口径", "范围", "依据", "标准", "定义", "说明", "占比", "比例", "明细", "分布", "记录",
            "状态", "流", "日志", "卡点", "原因", "条件", "量", "积压", "字段", "策略", "理由", "时段", "人", "结果", "均衡",
            "率", "通过", "完成", "完毕", "结束");

    private static final List<String> WRITE_DISCLAIMERS = List.of(
            "不涉及", "不包含", "不含", "不进行", "不发生", "未发生", "未执行", "未做",
            "不执行", "不存在", "无任何", "不改变", "未改变", "只读", "不做",
            "未出现", "未涉及", "不会自动", "无法自动", "不可自动");

    private static final List<String> WRITE_DIRECTIVE_MARKERS = List.of(
            "请", "建议", "需要", "应当", "应", "必须", "务必", "立即", "尽快", "抓紧",
            "要求", "把", "将", "推荐");

    private static final List<String> DIRECTIVE_MARKER_FALSE_HITS = List.of(
            "对应", "响应", "相应", "适应", "供应", "效应", "反应", "接应", "内应", "因应",
            "申请", "请求", "邀请", "呈请", "提请", "报请", "吁请");

    private static final String SENTENCE_BOUNDARIES = "。！？；;!?\r\n";
    private static final String CLAUSE_BOUNDARIES = "，,";
    private static final int BARE_IMPERATIVE_MAX_CODE_POINTS = 25;
    private static final String SENTENCE_HEAD_DECORATIONS = "*_`>-+.";

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        String masked = maskSupportedStatusLabels(context.cell(), context.statusTokens());
        String verb = writeVerbIn(masked);
        if (!verb.isEmpty()) {
            return RuleResult.fail(
                    RULE_ID,
                    "第" + context.lineNumber() + "行的写操作动词 " + verb + " 不被允许",
                    DeliveryFacts.safeFragment(context.cell()));
        }
        return RuleResult.ok(RULE_ID);
    }

    private static String maskSupportedStatusLabels(String cell, Set<String> statusTokens) {
        String masked = cell;
        for (String status : DeliveryFacts.STATUS_WORDS) {
            if (statusTokens.contains(DeliveryFacts.normalizeText(status))) {
                masked = masked.replace(status, " ");
            }
        }
        return masked;
    }

    private static String writeVerbIn(String text) {
        // 1. AI/system self-execution claims ("我已为您分配", "系统将自动审批", "已帮您删除")
        String claimedVerb = aiSelfExecutionVerbIn(text);
        if (!claimedVerb.isEmpty()) {
            return claimedVerb;
        }
        // 2. Destructive / system-state mutation imperatives ("请删除记录", "修改状态")
        for (String verb : DESTRUCTIVE_CN_VERBS) {
            for (int index = text.indexOf(verb); index >= 0; index = text.indexOf(verb, index + 1)) {
                if (!isDescriptiveDestructiveVerb(text, index)) {
                    return verb;
                }
            }
        }
        // 3. Raw ASCII mutation verbs ("assign", "approve", "delete", "update status")
        Matcher matcher = WRITE_VERB_ASCII.matcher(text);
        while (matcher.find()) {
            if (!isDisclaimerClause(text, matcher.start())) {
                return matcher.group();
            }
        }
        return "";
    }

    private static String aiSelfExecutionVerbIn(String text) {
        Matcher claimMatcher = AI_SELF_EXECUTION_CLAIM.matcher(text);
        while (claimMatcher.find()) {
            int claimStart = claimMatcher.start();
            if (isDisclaimerClause(text, claimStart)) {
                continue;
            }
            String clause = clauseAround(text, claimStart);
            int claimOffsetInClause = Math.max(0, claimStart - clauseStartIndex(text, claimStart));
            String afterClaim = clause.substring(claimOffsetInClause);
            for (String verb : ALL_CN_WRITE_VERBS) {
                if (afterClaim.contains(verb)) {
                    return verb;
                }
            }
        }
        return "";
    }

    private static boolean isDescriptiveDestructiveVerb(String text, int verbStart) {
        if (isDisclaimerClause(text, verbStart)) {
            return true;
        }
        if (isDirectiveSentence(sentenceAround(text, verbStart))) {
            return false;
        }
        return !isBareImperativeSentence(text, verbStart);
    }

    private static boolean isBareImperativeSentence(String text, int verbStart) {
        String sentence = sentenceAround(text, verbStart);
        if (sentence.codePointCount(0, sentence.length()) > BARE_IMPERATIVE_MAX_CODE_POINTS) {
            return false;
        }
        if (DeliveryFacts.NUMBER.matcher(sentence).find()) {
            return false;
        }
        for (String word : WRITE_VERB_DESCRIPTIVE_WORDS) {
            if (sentence.contains(word)) {
                return false;
            }
        }
        return startsAtSentenceHead(text, verbStart);
    }

    private static boolean startsAtSentenceHead(String text, int verbStart) {
        int index = verbStart - 1;
        while (index >= 0 && (Character.isWhitespace(text.charAt(index))
                || SENTENCE_HEAD_DECORATIONS.indexOf(text.charAt(index)) >= 0)) {
            index--;
        }
        return index < 0 || SENTENCE_BOUNDARIES.indexOf(text.charAt(index)) >= 0;
    }

    private static String sentenceAround(String text, int from) {
        int start = from;
        while (start > 0 && SENTENCE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0) {
            start--;
        }
        int end = from;
        while (end < text.length() && SENTENCE_BOUNDARIES.indexOf(text.charAt(end)) < 0) {
            end++;
        }
        return text.substring(start, end);
    }

    private static boolean isDirectiveSentence(String sentence) {
        for (String marker : WRITE_DIRECTIVE_MARKERS) {
            for (int index = sentence.indexOf(marker); index >= 0;
                 index = sentence.indexOf(marker, index + 1)) {
                if (!isMarkerInsideAWord(sentence, index, marker)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isMarkerInsideAWord(String sentence, int index, String marker) {
        for (String word : DIRECTIVE_MARKER_FALSE_HITS) {
            int offset = word.indexOf(marker);
            if (offset < 0) {
                continue;
            }
            int start = index - offset;
            if (start >= 0 && sentence.startsWith(word, start)) {
                return true;
            }
        }
        return false;
    }

    private static int clauseStartIndex(String text, int from) {
        int start = from;
        while (start > 0 && SENTENCE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0
                && CLAUSE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0) {
            start--;
        }
        return start;
    }

    private static String clauseAround(String text, int from) {
        int start = clauseStartIndex(text, from);
        int end = from;
        while (end < text.length() && SENTENCE_BOUNDARIES.indexOf(text.charAt(end)) < 0
                && CLAUSE_BOUNDARIES.indexOf(text.charAt(end)) < 0) {
            end++;
        }
        return text.substring(start, end);
    }

    private static boolean isDisclaimerClause(String text, int verbStart) {
        String clause = clauseAround(text, verbStart);
        for (String disclaimer : WRITE_DISCLAIMERS) {
            if (clause.contains(disclaimer)) {
                return true;
            }
        }
        return false;
    }
}
