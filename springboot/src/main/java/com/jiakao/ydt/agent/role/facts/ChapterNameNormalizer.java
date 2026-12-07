package com.jiakao.ydt.agent.role.facts;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SPEC-02A FR-2A-03 / §7.1:
 * Normalizes question chapter names at the fact-layer exit:
 * trims ASCII/full-width spaces and invisible/control chars, merges known aliases,
 * and drops internal English field names or non-Chinese dirty values.
 */
public final class ChapterNameNormalizer {

    private static final Pattern INVISIBLE_OR_CONTROL = Pattern.compile("[\\p{Cf}\\p{Cc}]");
    private static final Pattern WHITESPACE_AND_FULLWIDTH = Pattern.compile("[\\s\\u3000]+");
    private static final Pattern CONTAINS_CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    private static final Set<String> DIRTY_INTERNAL_TOKENS = Set.of(
            "subject", "chapter", "q_type", "qtype", "id", "title", "answer", "analysis",
            "null", "none", "n/a", "unknown", "undefined", "default"
    );

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("高速", "高速公路"),
            Map.entry("高速路", "高速公路"),
            Map.entry("高速驾驶", "高速公路"),
            Map.entry("高速行驶", "高速公路"),
            Map.entry("交规", "道路交通安全法规"),
            Map.entry("交通法规", "道路交通安全法规"),
            Map.entry("信号", "交通信号"),
            Map.entry("标志标线", "交通标志标线")
    );

    private ChapterNameNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = INVISIBLE_OR_CONTROL.matcher(raw).replaceAll("");
        cleaned = WHITESPACE_AND_FULLWIDTH.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (DIRTY_INTERNAL_TOKENS.contains(lower)) {
            return null;
        }
        // Must contain at least one Chinese character (drops pure English / pure numeric dirty chapters)
        if (!CONTAINS_CJK.matcher(cleaned).find()) {
            return null;
        }
        return ALIASES.getOrDefault(cleaned, cleaned);
    }
}
