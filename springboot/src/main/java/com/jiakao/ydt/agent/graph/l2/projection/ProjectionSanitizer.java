package com.jiakao.ydt.agent.graph.l2.projection;

import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.dto.AiSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Shared sanitization, verbatim numeric formatting, and prompt rendering helpers for tool result projection.
 */
public final class ProjectionSanitizer {

    public static final int DEFAULT_MAX_TEXT_CODE_POINTS = 180;
    public static final int DEFAULT_MAX_SNIPPET_CODE_POINTS = 220;
    public static final int DEFAULT_MAX_WRONG_ITEMS = 12;

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern HTML_ENTITY_SPACE = Pattern.compile("(?i)&nbsp;");
    private static final Pattern INTERNAL_ID_ASSIGNMENT = Pattern.compile(
            "(?i)\\b[a-z][a-z0-9_]*_id\\s*[=:]\\s*[^\\s,;，；。\\])}]*");
    private static final Pattern INTERNAL_COLUMN_ID = Pattern.compile(
            "(?i)\\b[a-z][a-z0-9_]*_id\\b");
    private static final Pattern INTERNAL_TABLE_NAME = Pattern.compile(
            "(?i)`?\\b(?:biz|sys)_[a-z0-9_]+\\b`?");
    private static final Pattern STRIPPED_KEY_PATTERN = Pattern.compile(
            "(?i)^(?:debug.*|trace.*|raw_?sql|sql|query_?sql|stack_?trace|internal_?.*|table_?name|"
                    + "column_?name|class_?name|heap_?.*|thread_?.*|(?:biz|sys)_.*|.*_id|"
                    + "studentid|coachid|schoolid|userid|questionid|wrongquestionids)$");

    public record TextSanitization(String text, boolean truncated) {
    }

    private ProjectionSanitizer() {
    }

    public static ToolResultProjector.DistilledMapResult projectMap(Map<String, Object> raw, boolean distillEnabled) {
        if (raw == null || raw.isEmpty()) {
            return new ToolResultProjector.DistilledMapResult(Map.of(), false);
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        boolean anyTruncated = false;
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || key.isBlank() || value == null) {
                continue;
            }
            if (distillEnabled && isStrippedKey(key)) {
                continue;
            }
            if (value instanceof BigDecimal bd) {
                clean.put(key, verbatimDecimal(bd));
            } else if (value instanceof Double d) {
                clean.put(key, verbatimDouble(d));
            } else if (value instanceof Number || value instanceof Boolean) {
                clean.put(key, String.valueOf(value));
            } else if (value instanceof String str) {
                TextSanitization sanitized = sanitizeText(str, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!sanitized.text().isEmpty()) {
                    clean.put(key, sanitized.text());
                }
                anyTruncated |= sanitized.truncated();
            } else if (value instanceof Map<?, ?> nested) {
                Map<String, Object> typed = new LinkedHashMap<>();
                nested.forEach((nk, nv) -> {
                    if (nk != null) {
                        typed.put(String.valueOf(nk), nv);
                    }
                });
                ToolResultProjector.DistilledMapResult nestedResult = projectMap(typed, distillEnabled);
                if (!nestedResult.fields().isEmpty()) {
                    clean.put(key, nestedResult.fields());
                }
                anyTruncated |= nestedResult.truncated();
            } else {
                TextSanitization sanitized = sanitizeText(String.valueOf(value), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!sanitized.text().isEmpty()) {
                    clean.put(key, sanitized.text());
                }
                anyTruncated |= sanitized.truncated();
            }
        }
        return new ToolResultProjector.DistilledMapResult(clean, anyTruncated);
    }

    public static List<ToolResultProjector.DistilledSnippet> projectRagSnippets(
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        if (ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()) {
            return List.of();
        }
        List<AiSource> sources = ragResult.sources();
        List<String> rawSnippets = ragResult.snippets();
        List<ToolResultProjector.DistilledSnippet> out = new ArrayList<>(rawSnippets.size());
        for (int i = 0; i < rawSnippets.size(); i++) {
            String raw = rawSnippets.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            AiSource src = i < sources.size() ? sources.get(i) : null;
            TextSanitization clean = sanitizeText(raw, distillEnabled, DEFAULT_MAX_SNIPPET_CODE_POINTS);
            if (!clean.text().isEmpty()) {
                out.add(new ToolResultProjector.DistilledSnippet(
                        src == null ? "" : src.id(),
                        src == null ? "" : src.chapter(),
                        clean.text(),
                        clean.truncated()));
            }
        }
        return List.copyOf(out);
    }

    public static List<String> sanitizeCaveats(List<String> rawCaveats, boolean distillEnabled) {
        if (rawCaveats == null || rawCaveats.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        for (String caveat : rawCaveats) {
            if (caveat == null || caveat.isBlank()) {
                continue;
            }
            TextSanitization sanitized = sanitizeText(caveat, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
            if (!sanitized.text().isEmpty()) {
                clean.add(sanitized.text());
            }
        }
        return List.copyOf(clean);
    }

    public static String sanitizePlain(String raw, boolean distillEnabled) {
        return sanitizeText(raw, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS).text();
    }

    public static TextSanitization sanitizeText(String raw, boolean distillEnabled, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return new TextSanitization("", false);
        }
        // Always redact secrets / PII / SQL regardless of distillation toggle
        String text = RoleAgentSensitiveDataPolicy.redactModelText(raw);
        if (distillEnabled) {
            text = HTML_TAG_PATTERN.matcher(text).replaceAll(" ");
            text = HTML_ENTITY_SPACE.matcher(text).replaceAll(" ");
            text = INTERNAL_ID_ASSIGNMENT.matcher(text).replaceAll("");
            text = INTERNAL_COLUMN_ID.matcher(text).replaceAll("");
            text = INTERNAL_TABLE_NAME.matcher(text).replaceAll("系统数据表");
        }
        text = text.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (!distillEnabled || maxCodePoints <= 0) {
            return new TextSanitization(text, false);
        }
        int cpCount = text.codePointCount(0, text.length());
        if (cpCount <= maxCodePoints) {
            return new TextSanitization(text, false);
        }
        String truncated = text.substring(0, text.offsetByCodePoints(0, maxCodePoints)) + "…";
        return new TextSanitization(truncated, true);
    }

    public static boolean isStrippedKey(String key) {
        return STRIPPED_KEY_PATTERN.matcher(key.trim()).matches();
    }

    /** Verbatim decimal formatting — strips redundant trailing zeros (e.g. 40.000000 -> 40) without rounding. */
    public static String verbatimDecimal(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal normalized = value.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : value.stripTrailingZeros();
        return normalized.toPlainString();
    }

    /** Verbatim double formatting via BigDecimal.valueOf — strips redundant trailing zeros without rounding. */
    public static String verbatimDouble(double value) {
        BigDecimal bd = BigDecimal.valueOf(value);
        BigDecimal normalized = bd.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : bd.stripTrailingZeros();
        return normalized.toPlainString();
    }

    public static void putIfNotBlank(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    public static void putIfNotNull(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    public static String renderPromptText(String roleCode,
                                          LocalDateTime cutoff,
                                          Map<String, Object> fields,
                                          List<ToolResultProjector.DistilledSnippet> snippets,
                                          List<String> caveats) {
        StringBuilder sb = new StringBuilder();
        sb.append("[角色事实摘要: ").append(roleCode == null ? "" : roleCode).append("]\n");
        if (cutoff != null) {
            sb.append("- 数据截止: ").append(cutoff).append('\n');
        }
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            sb.append("- ").append(entry.getKey()).append(": ");
            appendValue(sb, entry.getValue());
            sb.append('\n');
        }
        if (!snippets.isEmpty()) {
            sb.append("\n[条件知识证据]\n");
            for (int i = 0; i < snippets.size(); i++) {
                ToolResultProjector.DistilledSnippet s = snippets.get(i);
                sb.append(i + 1).append(". ");
                if (!s.chapter().isBlank()) {
                    sb.append('[').append(s.chapter()).append("] ");
                }
                sb.append(s.text());
                if (s.truncated()) {
                    sb.append(" [truncated]");
                }
                sb.append('\n');
            }
        }
        if (!caveats.isEmpty()) {
            sb.append("\n[数据说明]\n");
            for (String caveat : caveats) {
                sb.append("- ").append(caveat).append('\n');
            }
        }
        return sb.toString().trim();
    }

    public static void appendValue(StringBuilder sb, Object value) {
        if (value instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                appendValue(sb, list.get(i));
            }
            sb.append(']');
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            int idx = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (idx++ > 0) {
                    sb.append(", ");
                }
                sb.append(e.getKey()).append('=');
                appendValue(sb, e.getValue());
            }
            sb.append('}');
        } else {
            sb.append(value);
        }
    }
}
