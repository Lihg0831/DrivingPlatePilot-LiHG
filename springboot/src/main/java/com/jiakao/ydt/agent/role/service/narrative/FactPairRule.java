package com.jiakao.ydt.agent.role.service.narrative;

import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则 3：键值成对事实绑定校验（SPEC-02A FR-2A-07 / T6-4）。
 */
@Slf4j
public final class FactPairRule implements NarrativeRule {

    public static final String RULE_ID = "fact_pair";

    private static final Pattern GENERIC_CHAPTER_NUMBER = Pattern.compile("章节[\\s:：为共]{0,3}(\\d+(?:\\.\\d+)?)(?!\\s*(?:个|项|类|门))");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public RuleResult evaluate(NarrativeRuleContext context) {
        String violation = factPairViolation(
                context.cell(), context.facts().factPairs(), context.lineNumber());
        if (!violation.isEmpty()) {
            return RuleResult.fail(RULE_ID, violation, DeliveryFacts.safeFragment(context.cell()));
        }
        return RuleResult.ok(RULE_ID);
    }

    public static String factPairViolation(
            String text,
            List<RoleAgentNarrativeVerifier.FactPair> pairs,
            int lineNumber) {
        if (text == null || text.isBlank() || pairs == null || pairs.isEmpty()) {
            return "";
        }
        Map<String, Set<String>> allowedValuesByKey = new LinkedHashMap<>();
        Set<String> allChapterValues = new LinkedHashSet<>();
        Set<String> allPairValues = new LinkedHashSet<>();
        for (RoleAgentNarrativeVerifier.FactPair pair : pairs) {
            if (pair == null || pair.key() == null || pair.key().isBlank()
                    || pair.value() == null || pair.value().isBlank()) {
                continue;
            }
            String normVal = DeliveryFacts.numberKey(pair.value());
            if (normVal.isEmpty()) {
                continue;
            }
            String key = pair.key().trim();
            allowedValuesByKey.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(normVal);
            allPairValues.add(normVal);
            if ("CHAPTER".equalsIgnoreCase(pair.keyType())) {
                allChapterValues.add(normVal);
            }
        }
        if (allowedValuesByKey.isEmpty()) {
            return "";
        }

        Matcher genericMatcher = GENERIC_CHAPTER_NUMBER.matcher(text);
        while (genericMatcher.find()) {
            String num = DeliveryFacts.numberKey(genericMatcher.group(1));
            if (!num.isEmpty() && !DeliveryFacts.EMPTY_RESULT_ZERO.equals(num) && !allChapterValues.contains(num)) {
                log.warn("ai_agent_fact_pair_rejected line={} keyType=CHAPTER key=章节 value={}", lineNumber, num);
                return "第" + lineNumber + "行的键值对(章节=" + num + ")不在服务端事实配对中";
            }
        }

        List<String> keysLongestFirst = allowedValuesByKey.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String key : keysLongestFirst) {
            Pattern pairPattern = Pattern.compile(Pattern.quote(key) + "[\\s:：为共达约]{0,4}(\\d+(?:\\.\\d+)?)");
            Matcher m = pairPattern.matcher(text);
            Set<String> allowed = allowedValuesByKey.get(key);
            while (m.find()) {
                String num = DeliveryFacts.numberKey(m.group(1));
                if (!num.isEmpty()
                        && !DeliveryFacts.EMPTY_RESULT_ZERO.equals(num)
                        && !allowed.contains(num)
                        && allPairValues.contains(num)) {
                    log.warn("ai_agent_fact_pair_rejected line={} key={} value={}", lineNumber, key, num);
                    return "第" + lineNumber + "行的键值对(" + key + "=" + num + ")不在服务端事实配对中";
                }
            }
        }
        return "";
    }

    public static List<RoleAgentNarrativeVerifier.FactPair> extractFactPairs(RoleAgentFactBundle bundle) {
        if (bundle == null || bundle.aggregates() == null || bundle.aggregates().isEmpty()) {
            return List.of();
        }
        List<RoleAgentNarrativeVerifier.FactPair> pairs = new ArrayList<>();
        for (RoleAgentFactRows.AggregateRow row : bundle.aggregates()) {
            if (row == null || row.category() == null || row.value() == null) {
                continue;
            }
            String cat = row.category().trim().toLowerCase(Locale.ROOT);
            String val = row.value().trim();
            String countStr = String.valueOf(row.count());
            String upperVal = val.toUpperCase(Locale.ROOT);
            if ("training_subject".equals(cat) || upperVal.matches("SUBJECT[1-4]")) {
                String subjectLabel = switch (upperVal) {
                    case "SUBJECT1" -> "科目一";
                    case "SUBJECT2" -> "科目二";
                    case "SUBJECT3" -> "科目三";
                    case "SUBJECT4" -> "科目四";
                    default -> val;
                };
                pairs.add(new RoleAgentNarrativeVerifier.FactPair("SUBJECT", subjectLabel, cat, countStr));
            } else if (cat.contains("chapter")) {
                String normChapter = ChapterNameNormalizer.normalize(val);
                if (normChapter != null) {
                    pairs.add(new RoleAgentNarrativeVerifier.FactPair("CHAPTER", normChapter, cat, countStr));
                }
            } else if ("enrollment_non_approved_total".equals(cat)) {
                pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "未通过", cat, countStr));
            } else if (cat.endsWith("_status") || "ai_degraded".equals(cat)) {
                switch (upperVal) {
                    case "APPROVED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已批准", cat, countStr));
                    case "PENDING" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "待处理", cat, countStr));
                    case "COMPLETED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已完成", cat, countStr));
                    case "SUCCEEDED", "SUCCESS" -> {
                        pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已完成", cat, countStr));
                        pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "成功", cat, countStr));
                    }
                    case "SUBMITTED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已提交", cat, countStr));
                    case "PASSED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已通过", cat, countStr));
                    case "REJECTED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair(
                            "STATUS", "exam_status".equals(cat) ? "未通过" : "已拒绝", cat, countStr));
                    case "FAILED" -> {
                        pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "失败", cat, countStr));
                        if ("exam_status".equals(cat)) {
                            pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "未通过", cat, countStr));
                        }
                    }
                    case "CANCELLED" -> pairs.add(new RoleAgentNarrativeVerifier.FactPair("STATUS", "已取消", cat, countStr));
                    default -> {
                    }
                }
            }
        }
        return List.copyOf(pairs);
    }
}
