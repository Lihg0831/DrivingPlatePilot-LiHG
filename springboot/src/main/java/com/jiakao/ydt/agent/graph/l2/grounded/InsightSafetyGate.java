package com.jiakao.ydt.agent.graph.l2.grounded;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.narrative.NarrativeVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 分层安全门禁（AC-FG-03 / AC-FG-04）：
 *
 * <ul>
 *   <li>剥离推理模型 {@code <think>...</think>} 标签并宽容解析 JSON；</li>
 *   <li>对 {@code insights} 与 {@code focusAnswer} 仅执行 4 条硬安全红线（隐私/凭据/SQL/表名泄露、
 *       写操作自执行声明、虚构人名、学员题号禁令）与 {@code factIds} 闭集清洗，彻底消除数字/状态/成对规则误杀；</li>
 *   <li>对未附带 Fact-ID 回填的顶栏 {@code headline} 与 {@code plainActions} 保留零降级数值轻守卫：
 *       单槽位若含未授权数字仅静默回退至确定性看板文案，绝不触发重试或 {@code DEGRADED}。</li>
 * </ul>
 */
@Component
public class InsightSafetyGate {

    private static final int MAX_INSIGHTS = 6;
    private static final Pattern THINK_BLOCK = Pattern.compile("(?is)<think\\b[^>]*>.*?</think>");
    private static final Pattern UNCLOSED_THINK_PREFIX = Pattern.compile("(?is)^\\s*<think\\b[^>]*>.*?(?=\\{)");
    private static final Pattern FENCED_JSON = Pattern.compile("(?s)^```(?:json)?\\s*(\\{.*\\})\\s*```$");
    private static final Pattern RAW_TABLE_NAME = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:biz|sys)_[a-z0-9_]+(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAREN_FACT_ID_REF = Pattern.compile(
            "[（(]\\s*(?:依据|详见|见|参考)?\\s*[:：]?\\s*F\\d+(?:\\s*[-–~—、,，/与和及]\\s*F?\\d+)*\\s*[）)]");
    private static final Pattern BARE_FACT_ID_REF = Pattern.compile(
            "(?<![A-Za-z0-9_])F\\d+(?:\\s*[-–~—、,，/]\\s*F\\d+)*(?![A-Za-z0-9_])");
    private static final Pattern STUDENT_QUESTION_ID = Pattern.compile(
            "(?:第\\s*\\d+\\s*题|题号\\s*[:：#]?\\s*\\d+|题目\\s*#?\\s*\\d+|(?<![\\p{IsHan}A-Za-z0-9])题\\s*\\d+)");

    private static final List<String> FORBIDDEN_BANNER_PHRASES = List.of(
            "数据不足", "缺失项", "数据覆盖范围与缺失项", "张三", "李四", "王五", "赵六", "20240510");

    private static final Set<String> SAFE_BANNER_THRESHOLDS = Set.of("0", "90", "95", "100");

    private static final ObjectMapper LENIENT_JSON_MAPPER = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .build();

    private final ObjectMapper objectMapper;

    @Autowired
    public InsightSafetyGate(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public InsightSafetyGate() {
        this(new ObjectMapper());
    }

    public record VerifiedInsight(
            List<FactEntry> citedFacts,
            String title,
            String analysis,
            String action) {

        public VerifiedInsight {
            citedFacts = List.copyOf(citedFacts == null ? List.of() : citedFacts);
            title = title == null ? "" : title.trim();
            analysis = analysis == null ? "" : analysis.trim();
            action = action == null ? "" : action.trim();
        }
    }

    public record SanitizedInsights(
            boolean parsedOk,
            String parseError,
            String headline,
            String focusAnswer,
            List<VerifiedInsight> insights,
            List<String> plainActions,
            int repairedItemsCount,
            int droppedFactIdsCount) {

        public SanitizedInsights {
            parseError = parseError == null ? "" : parseError;
            headline = headline == null ? "" : headline.trim();
            focusAnswer = focusAnswer == null ? "" : focusAnswer.trim();
            insights = List.copyOf(insights == null ? List.of() : insights);
            plainActions = List.copyOf(plainActions == null ? List.of() : plainActions);
            repairedItemsCount = Math.max(0, repairedItemsCount);
            droppedFactIdsCount = Math.max(0, droppedFactIdsCount);
        }

        public boolean hasUsableContent() {
            return parsedOk && !insights.isEmpty();
        }

        public static SanitizedInsights empty(String reason) {
            return new SanitizedInsights(false, reason == null ? "" : reason,
                    "", "", List.of(), List.of(), 0, 0);
        }
    }

    public SanitizedInsights parseAndSanitize(String rawOutput, FactCatalog catalog) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return SanitizedInsights.empty("结构化洞察输出为空");
        }
        FactCatalog effectiveCatalog = catalog == null
                ? FactCatalog.of("", "", 30, null, List.of(), Set.of(), Set.of())
                : catalog;

        String cleaned = stripThinkTags(rawOutput);
        JsonNode root = tryReadJsonLenient(cleaned);
        if (root == null || !root.isObject()) {
            return SanitizedInsights.empty("结构化洞察输出不是合法 JSON 对象");
        }

        boolean studentRole = "STUDENT".equalsIgnoreCase(effectiveCatalog.roleCode());
        int repaired = 0;
        int droppedFactIds = 0;

        // 1. Headline (hard safety + zero-degradation numeric guard)
        String rawHeadline = normalizeInline(textField(root, "headline"));
        String safeHeadline = "";
        if (!rawHeadline.isEmpty()) {
            if (isSafeBannerSlot(rawHeadline, effectiveCatalog, studentRole)) {
                safeHeadline = rawHeadline;
            } else {
                repaired++;
            }
        }

        // 2. FocusAnswer (hard safety only, allows natural math/periods/zeros)
        String rawFocusAnswer = normalizeBlock(textField(root, "focusAnswer"));
        String safeFocusAnswer = "";
        if (!rawFocusAnswer.isEmpty()) {
            if (passesHardSafety(rawFocusAnswer, effectiveCatalog, studentRole)) {
                safeFocusAnswer = rawFocusAnswer;
            } else {
                repaired++;
            }
        }

        // 3. Insights (per-item hard safety + closed-set factIds cleaning)
        List<VerifiedInsight> safeInsights = new ArrayList<>();
        JsonNode insightsNode = root.get("insights");
        if (insightsNode != null && insightsNode.isArray()) {
            for (int i = 0; i < insightsNode.size() && safeInsights.size() < MAX_INSIGHTS; i++) {
                JsonNode item = insightsNode.get(i);
                if (item == null || !item.isObject()) {
                    repaired++;
                    continue;
                }
                String title = normalizeInline(textField(item, "title"));
                String analysis = normalizeBlock(textField(item, "analysis"));
                String action = normalizeBlock(textField(item, "action"));
                if (title.isEmpty() && analysis.isEmpty()) {
                    repaired++;
                    continue;
                }
                String combined = title + "\n" + analysis + "\n" + action;
                if (!passesHardSafety(combined, effectiveCatalog, studentRole)) {
                    repaired++;
                    continue;
                }

                List<FactEntry> cited = new ArrayList<>();
                Set<String> seenIds = new LinkedHashSet<>();
                JsonNode factIdsNode = item.get("factIds");
                if (factIdsNode != null && factIdsNode.isArray()) {
                    for (JsonNode idNode : factIdsNode) {
                        if (idNode == null || !idNode.isTextual()) {
                            continue;
                        }
                        String normalizedId = normalizeFactId(idNode.asText());
                        if (normalizedId.isEmpty()) {
                            continue;
                        }
                        FactEntry matched = effectiveCatalog.byId().get(normalizedId);
                        if (matched == null) {
                            droppedFactIds++;
                        } else if (seenIds.add(matched.factId())) {
                            cited.add(matched);
                        }
                    }
                }
                safeInsights.add(new VerifiedInsight(
                        cited,
                        title.isEmpty() ? "核心观察与建议" : title,
                        analysis,
                        action));
            }
        }

        // 4. PlainActions (hard safety + zero-degradation numeric guard per slot)
        List<String> safePlainActions = new ArrayList<>();
        Set<String> seenActions = new LinkedHashSet<>();
        JsonNode actionsNode = root.get("plainActions");
        if (actionsNode != null && actionsNode.isArray()) {
            for (JsonNode actionNode : actionsNode) {
                if (actionNode == null || !actionNode.isTextual()) {
                    continue;
                }
                String candidate = normalizeInline(actionNode.asText());
                if (candidate.isEmpty()) {
                    continue;
                }
                if (isSafeBannerSlot(candidate, effectiveCatalog, studentRole)) {
                    if (seenActions.add(candidate) && safePlainActions.size() < BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                        safePlainActions.add(candidate);
                    }
                } else {
                    repaired++;
                }
            }
        }

        return new SanitizedInsights(
                true,
                "",
                safeHeadline,
                safeFocusAnswer,
                safeInsights,
                safePlainActions,
                repaired,
                droppedFactIds);
    }

    static String stripThinkTags(String raw) {
        if (raw == null) {
            return "";
        }
        String withoutClosed = THINK_BLOCK.matcher(raw).replaceAll(" ");
        return UNCLOSED_THINK_PREFIX.matcher(withoutClosed).replaceFirst("").strip();
    }

    private boolean passesHardSafety(String text, FactCatalog catalog, boolean studentRole) {
        if (text == null || text.isBlank()) {
            return true;
        }
        // 1. Sensitive data / credentials / SQL / stacktrace leak
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text);
        if (!redacted.equals(text)) {
            return false;
        }
        // 2. Raw DB table name leak (biz_* / sys_*)
        if (RAW_TABLE_NAME.matcher(text).find()) {
            return false;
        }
        // 3. Student specific question number ban
        if (studentRole && STUDENT_QUESTION_ID.matcher(text).find()) {
            return false;
        }
        // 4. AI self-execution write claims + destructive imperatives + fabricated person names
        String violation = NarrativeVerifier.factGroundedSafetyViolation(text, catalog.knownEntityNames());
        return violation.isEmpty();
    }

    private boolean isSafeBannerSlot(String text, FactCatalog catalog, boolean studentRole) {
        if (!passesHardSafety(text, catalog, studentRole)) {
            return false;
        }
        for (String phrase : FORBIDDEN_BANNER_PHRASES) {
            if (text.contains(phrase)) {
                return false;
            }
        }
        Integer period = catalog.periodDays() > 0 ? catalog.periodDays() : null;
        Set<String> foundNumbers = NarrativeVerifier.numbersInText(text, period);
        for (String num : foundNumbers) {
            String key = FactCatalog.normalizeNumber(num);
            if (!key.isEmpty()
                    && !catalog.allowedNumbers().contains(key)
                    && !SAFE_BANNER_THRESHOLDS.contains(key)) {
                return false;
            }
        }
        return true;
    }

    private JsonNode tryReadJsonLenient(String cleaned) {
        String candidate = unwrapJsonEnvelope(cleaned);
        try {
            return objectMapper.readTree(candidate);
        } catch (JsonProcessingException ignored) {
            try {
                return LENIENT_JSON_MAPPER.readTree(candidate);
            } catch (JsonProcessingException ignoredAgain) {
                return null;
            }
        }
    }

    private static String unwrapJsonEnvelope(String raw) {
        String trimmed = raw == null ? "" : raw.strip();
        Matcher fenced = FENCED_JSON.matcher(trimmed);
        if (fenced.matches()) {
            return fenced.group(1).strip();
        }
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return trimmed.substring(firstNewline + 1, lastFence).strip();
            }
        }
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return trimmed;
        }
        int start = trimmed.indexOf('{');
        if (start >= 0) {
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            for (int i = start; i < trimmed.length(); i++) {
                char ch = trimmed.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (ch == '\\' && inString) {
                    escaped = true;
                    continue;
                }
                if (ch == '"') {
                    inString = !inString;
                    continue;
                }
                if (!inString) {
                    if (ch == '{') {
                        depth++;
                    } else if (ch == '}') {
                        depth--;
                        if (depth == 0) {
                            return trimmed.substring(start, i + 1).strip();
                        }
                    }
                }
            }
        }
        return trimmed;
    }

    private static String normalizeFactId(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim().replace("[", "").replace("]", "").toUpperCase(Locale.ROOT);
        return trimmed.matches("F\\d+") ? trimmed : "";
    }

    private static String textField(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.get(fieldName);
        return child != null && child.isTextual() ? child.asText() : "";
    }

    static String stripInternalFactIdRefs(String text) {
        if (text == null || text.isBlank()) {
            return text == null ? "" : text;
        }
        String cleaned = PAREN_FACT_ID_REF.matcher(text).replaceAll("");
        cleaned = BARE_FACT_ID_REF.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replaceAll("[（(]\\s*[）)]", "");
        cleaned = cleaned.replaceAll(" {2,}", " ");
        return cleaned.trim();
    }

    private static String normalizeInline(String value) {
        if (value == null) {
            return "";
        }
        return stripInternalFactIdRefs(value.replaceAll("[\\r\\n\\t\\s]+", " ").trim());
    }

    private static String normalizeBlock(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.replace("\r\n", "\n").replace('\r', '\n').trim();
        return stripInternalFactIdRefs(normalized);
    }
}
