package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 非管理员角色（STUDENT / COACH / SCHOOL）AI 展示文案去技术化清洗器（SCHOOL-UX-02 / COACH-UX-03）。
 *
 * <p>仅用于面向非管理员的响应投影边界：隐藏内部护栏降级前缀与英文表/字段/枚举标识符，
 * 保留管理员诊断原貌与机器契约枚举字段（如 {@code resultState}、{@code statusBadge.level}）。</p>
 */
final class NonAdminNarrativeSanitizer {

    private static final String PLAIN_EMPTY_NOTE = "当前暂无完整解读，以下为您提供基于实时数据整理的基础概览。";

    /**
     * 匹配任意以 {@code [降级]} 开头的整行（含模型异常、护栏触发、预算不足、事实约束等兜底前缀行）
     * 及其紧随的空行，确保非管理员交付物直接从首个正式业务标题/段落起笔，绝不暴露降级痕迹。
     */
    private static final Pattern DEGRADE_PREFIX_LINE = Pattern.compile(
            "(?m)^[ \\t]*\\[降级\\][^\\r\\n]*(?:\\r?\\n)*");
    private static final Pattern INLINE_DEGRADE_TAG = Pattern.compile("\\[降级\\]\\s*");
    private static final Pattern PAREN_FACT_ID_REF = Pattern.compile(
            "[（(]\\s*(?:依据|详见|见|参考)?\\s*[:：]?\\s*F\\d+(?:\\s*[-–~—、,，/与和及]\\s*F?\\d+)*\\s*[）)]");
    private static final Pattern BARE_FACT_ID_REF = Pattern.compile(
            "(?<![A-Za-z0-9_])F\\d+(?:\\s*[-–~—、,，/]\\s*F\\d+)*(?![A-Za-z0-9_])");

    private static final Map<Pattern, String> IDENTIFIER_REPLACEMENTS = buildIdentifierReplacements();

    private static final List<String> TOP_LEVEL_PROSE_KEYS = List.of("delivery", "summary", "advice");

    private NonAdminNarrativeSanitizer() {
    }

    static String sanitizeText(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String text = raw;
        boolean hadDegradeTag = text.contains("[降级]");
        text = DEGRADE_PREFIX_LINE.matcher(text).replaceAll("");
        text = INLINE_DEGRADE_TAG.matcher(text).replaceAll("");
        text = text.stripLeading();
        if (hadDegradeTag && text.isBlank()) {
            return PLAIN_EMPTY_NOTE;
        }

        for (Map.Entry<Pattern, String> entry : IDENTIFIER_REPLACEMENTS.entrySet()) {
            text = entry.getKey().matcher(text).replaceAll(entry.getValue());
        }
        text = PAREN_FACT_ID_REF.matcher(text).replaceAll("");
        text = BARE_FACT_ID_REF.matcher(text).replaceAll("");
        text = text.replaceAll("[（(]\\s*[）)]", "");
        return text;
    }

    static JsonNode sanitizeResultNode(JsonNode node) {
        if (node == null || !node.isObject()) {
            return node;
        }
        ObjectNode copy = ((ObjectNode) node).deepCopy();
        for (String key : TOP_LEVEL_PROSE_KEYS) {
            sanitizeField(copy, key);
        }
        sanitizeStringArray(copy.get("actions"));
        sanitizeRecommendations(copy.get("recommendations"));
        sanitizePriorities(copy.get("priorities"));
        sanitizeSituation(copy.get("situation"));
        sanitizeDashboard(copy.get("dashboard"));
        return copy;
    }

    private static void sanitizeDashboard(JsonNode dashboardNode) {
        if (dashboardNode == null || !dashboardNode.isObject()) {
            return;
        }
        ObjectNode dashboard = (ObjectNode) dashboardNode;
        JsonNode badge = dashboard.get("statusBadge");
        if (badge != null && badge.isObject()) {
            sanitizeField((ObjectNode) badge, "headline");
        }
        sanitizeStringArray(dashboard.get("plainActions"));
        JsonNode highlights = dashboard.get("highlights");
        if (highlights != null && highlights.isArray()) {
            for (JsonNode item : highlights) {
                if (item != null && item.isObject()) {
                    ObjectNode obj = (ObjectNode) item;
                    sanitizeField(obj, "reason");
                    sanitizeField(obj, "action");
                }
            }
        }
    }

    private static void sanitizeSituation(JsonNode situationNode) {
        if (situationNode == null || !situationNode.isObject()) {
            return;
        }
        ObjectNode situation = (ObjectNode) situationNode;
        sanitizeField(situation, "headline");
        sanitizeField(situation, "summary");
        sanitizeStringArray(situation.get("signals"));
        sanitizeStringArray(situation.get("nextActions"));
    }

    private static void sanitizePriorities(JsonNode prioritiesNode) {
        if (prioritiesNode == null || !prioritiesNode.isArray()) {
            return;
        }
        for (JsonNode item : prioritiesNode) {
            if (item != null && item.isObject()) {
                ObjectNode obj = (ObjectNode) item;
                sanitizeField(obj, "recommendation");
                sanitizeStringArray(obj.get("evidence"));
            }
        }
    }

    private static void sanitizeRecommendations(JsonNode recsNode) {
        if (recsNode == null || !recsNode.isArray()) {
            return;
        }
        ArrayNode arr = (ArrayNode) recsNode;
        for (int i = 0; i < arr.size(); i++) {
            JsonNode item = arr.get(i);
            if (item == null) {
                continue;
            }
            if (item.isTextual()) {
                arr.set(i, TextNode.valueOf(sanitizeText(item.asText())));
            } else if (item.isObject()) {
                ObjectNode obj = (ObjectNode) item;
                sanitizeField(obj, "recommendation");
                sanitizeField(obj, "suggestion");
                sanitizeField(obj, "text");
            }
        }
    }

    private static void sanitizeStringArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return;
        }
        ArrayNode arr = (ArrayNode) node;
        for (int i = 0; i < arr.size(); i++) {
            JsonNode item = arr.get(i);
            if (item != null && item.isTextual()) {
                arr.set(i, TextNode.valueOf(sanitizeText(item.asText())));
            }
        }
    }

    private static void sanitizeField(ObjectNode obj, String key) {
        JsonNode val = obj.get(key);
        if (val != null && val.isTextual()) {
            obj.put(key, sanitizeText(val.asText()));
        }
    }

    private static Map<Pattern, String> buildIdentifierReplacements() {
        Map<Pattern, String> map = new LinkedHashMap<>();
        // Schema / tool field identifiers (ASCII identifier boundaries so adjacent CJK matches cleanly)
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])theoryPractice(?![A-Za-z0-9_])`?"), "理论练习记录");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])wrongQuestionCount(?![A-Za-z0-9_])`?"), "错题数");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])latestScore(?![A-Za-z0-9_])`?"), "最近模拟分");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])averageScore(?![A-Za-z0-9_])`?"), "平均分");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])passRate(?![A-Za-z0-9_])`?"), "通过率");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])coachReviews(?![A-Za-z0-9_])`?"), "教练评价");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])reviewCount(?![A-Za-z0-9_])`?"), "评价数");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])coachLoads(?![A-Za-z0-9_])`?"), "教练负载");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])studentRisks(?![A-Za-z0-9_])`?"), "学员风险");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])coach_count(?![A-Za-z0-9_])`?"), "教练数量");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])student_count(?![A-Za-z0-9_])`?"), "学员数量");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])school_count(?![A-Za-z0-9_])`?"), "驾校数量");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])enrollment_status(?![A-Za-z0-9_])`?"), "报名状态");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])appointment_status(?![A-Za-z0-9_])`?"), "预约状态");
        map.put(Pattern.compile("`?(?<![A-Za-z0-9_])exam_status(?![A-Za-z0-9_])`?"), "考试状态");
        map.put(Pattern.compile("(?<![A-Za-z0-9_])subject\\s*=\\s*1(?![0-9])", Pattern.CASE_INSENSITIVE), "科目一");
        map.put(Pattern.compile("(?<![A-Za-z0-9_])subject\\s*=\\s*4(?![0-9])", Pattern.CASE_INSENSITIVE), "科目四");
        map.put(Pattern.compile("=\\s*all(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE), "（全部）");
        map.put(Pattern.compile("(?<![A-Za-z0-9_])count\\s*=\\s*", Pattern.CASE_INSENSITIVE), "数量 ");

        // Standalone uppercase business status enums
        map.put(Pattern.compile("(?<![A-Za-z_])BOOKED(?![A-Za-z_])"), "已预约");
        map.put(Pattern.compile("(?<![A-Za-z_])CHECKED_IN(?![A-Za-z_])"), "已签到");
        map.put(Pattern.compile("(?<![A-Za-z_])PENDING(?![A-Za-z_])"), "待审核");
        map.put(Pattern.compile("(?<![A-Za-z_])APPROVED(?![A-Za-z_])"), "已通过");
        map.put(Pattern.compile("(?<![A-Za-z_])REJECTED(?![A-Za-z_])"), "已拒绝");
        map.put(Pattern.compile("(?<![A-Za-z_])COMPLETED(?![A-Za-z_])"), "已完成");
        map.put(Pattern.compile("(?<![A-Za-z_])CANCELLED(?![A-Za-z_])"), "已取消");
        map.put(Pattern.compile("(?<![A-Za-z_])SUBMITTED(?![A-Za-z_])"), "已提交");
        map.put(Pattern.compile("(?<![A-Za-z_])PASSED(?![A-Za-z_])"), "已通过");
        map.put(Pattern.compile("(?<![A-Za-z_])FAILED(?![A-Za-z_])"), "未通过");
        map.put(Pattern.compile("(?<![A-Za-z_])DEGRADED(?![A-Za-z_])"), "部分降级");
        map.put(Pattern.compile("(?<![A-Za-z_])SUBJECT1(?![A-Za-z_])"), "科目一");
        map.put(Pattern.compile("(?<![A-Za-z_])SUBJECT2(?![A-Za-z_])"), "科目二");
        map.put(Pattern.compile("(?<![A-Za-z_])SUBJECT3(?![A-Za-z_])"), "科目三");
        map.put(Pattern.compile("(?<![A-Za-z_])SUBJECT4(?![A-Za-z_])"), "科目四");
        return map;
    }
}
