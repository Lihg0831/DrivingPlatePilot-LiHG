package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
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
 * 全四角色统一的只读事实目录（AC-FG-01 / AC-FG-02）。
 *
 * <p>上限 {@value #MAX_ENTRIES} 条，按严重度（{@code HIGH > MEDIUM > INFO > NORMAL/LOW}）优先排序截断，
 * 保证所有 {@code HIGH} 预警条目永不被常规指标挤掉，并预编译供 Prompt 渲染与安全门禁使用的索引。</p>
 */
public record FactCatalog(
        String roleCode,
        String analysisLabel,
        int periodDays,
        LocalDateTime dataAsOf,
        List<FactEntry> entries,
        Map<String, FactEntry> byId,
        Set<String> knownEntityNames,
        Set<String> allowedNumbers,
        String promptBlock) {

    public static final int MAX_ENTRIES = 24;

    private static final Pattern NUMBER_TOKEN = Pattern.compile(
            "[+-]?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|[+-]?\\d+(?:\\.\\d+)?%?");

    private static final Map<String, Integer> SEVERITY_RANK = Map.of(
            BusinessDashboardView.HIGHLIGHT_HIGH, 0,
            BusinessDashboardView.HIGHLIGHT_MEDIUM, 1,
            "INFO", 2,
            "NORMAL", 3,
            BusinessDashboardView.HIGHLIGHT_LOW, 3);

    public FactCatalog {
        roleCode = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        analysisLabel = analysisLabel == null ? "" : analysisLabel.trim();
        entries = List.copyOf(entries == null ? List.of() : entries);
        byId = Collections.unmodifiableMap(new LinkedHashMap<>(byId == null ? Map.of() : byId));
        knownEntityNames = Set.copyOf(knownEntityNames == null ? Set.of() : knownEntityNames);
        allowedNumbers = Set.copyOf(allowedNumbers == null ? Set.of() : allowedNumbers);
        promptBlock = promptBlock == null ? "" : promptBlock;
    }

    public static FactCatalog of(
            String roleCode,
            String analysisLabel,
            int periodDays,
            LocalDateTime dataAsOf,
            List<FactEntry> rawEntries,
            Set<String> knownEntityNames,
            Set<String> extraAllowedNumbers) {
        List<IndexedEntry> indexed = new ArrayList<>();
        if (rawEntries != null) {
            int seq = 0;
            for (FactEntry entry : rawEntries) {
                if (entry == null || (entry.label().isBlank() && entry.metricText().isBlank())) {
                    continue;
                }
                indexed.add(new IndexedEntry(seq++, entry));
            }
        }

        List<FactEntry> bounded = indexed.stream()
                .sorted(Comparator
                        .comparingInt((IndexedEntry e) -> SEVERITY_RANK.getOrDefault(e.entry().severity(), 3))
                        .thenComparingInt(IndexedEntry::seq))
                .limit(MAX_ENTRIES)
                .map(IndexedEntry::entry)
                .toList();

        List<FactEntry> assigned = new ArrayList<>(bounded.size());
        Map<String, FactEntry> byId = new LinkedHashMap<>();
        Set<String> allowedNumbers = new LinkedHashSet<>();
        allowedNumbers.add("0");
        if (periodDays > 0) {
            allowedNumbers.add(String.valueOf(periodDays));
        }

        StringBuilder prompt = new StringBuilder();
        prompt.append("以下为服务端实时权威事实清单（每项均有唯一编号 [F1]..[Fn]，报告精确数值将按你引用的 factIds 自动回填）：\n");
        for (int i = 0; i < bounded.size(); i++) {
            String id = "F" + (i + 1);
            FactEntry e = bounded.get(i).withFactId(id);
            assigned.add(e);
            byId.put(id, e);
            extractNumbersInto(e.metricText(), allowedNumbers);
            extractNumbersInto(e.hint(), allowedNumbers);
            extractNumbersInto(e.label(), allowedNumbers);
            prompt.append(RoleAgentSensitiveDataPolicy.readableTableNames(
                    RoleAgentSensitiveDataPolicy.redactModelText(e.promptLine()))).append('\n');
        }

        // Also include numbers from un-truncated entries & caller-supplied numbers for banner checks
        if (rawEntries != null) {
            for (FactEntry e : rawEntries) {
                if (e != null) {
                    extractNumbersInto(e.metricText(), allowedNumbers);
                    extractNumbersInto(e.hint(), allowedNumbers);
                }
            }
        }
        if (extraAllowedNumbers != null) {
            for (String token : extraAllowedNumbers) {
                if (token != null && !token.isBlank()) {
                    extractNumbersInto(token, allowedNumbers);
                }
            }
        }

        Set<String> cleanNames = new LinkedHashSet<>();
        if (knownEntityNames != null) {
            for (String name : knownEntityNames) {
                if (name != null && !name.isBlank()) {
                    cleanNames.add(name.trim());
                }
            }
        }
        for (FactEntry e : assigned) {
            if (e.subjectName() != null && !e.subjectName().isBlank()) {
                cleanNames.add(e.subjectName());
            }
        }

        return new FactCatalog(
                roleCode,
                analysisLabel,
                periodDays,
                dataAsOf,
                assigned,
                byId,
                cleanNames,
                allowedNumbers,
                prompt.toString().trim());
    }

    public static void extractNumbersInto(String text, Set<String> target) {
        if (text == null || text.isBlank() || target == null) {
            return;
        }
        Matcher m = NUMBER_TOKEN.matcher(text);
        while (m.find()) {
            String key = normalizeNumber(m.group());
            if (!key.isEmpty()) {
                target.add(key);
            }
        }
    }

    public static String normalizeNumber(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.endsWith("%")) {
            value = value.substring(0, value.length() - 1).trim();
        }
        if (value.startsWith("+")) {
            value = value.substring(1).trim();
        }
        value = value.replace(",", "");
        if (value.isEmpty()) {
            return "";
        }
        try {
            BigDecimal bd = new BigDecimal(value);
            return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.stripTrailingZeros().toPlainString();
        } catch (NumberFormatException ignored) {
            return value.toLowerCase(Locale.ROOT);
        }
    }

    private record IndexedEntry(int seq, FactEntry entry) {
    }
}
