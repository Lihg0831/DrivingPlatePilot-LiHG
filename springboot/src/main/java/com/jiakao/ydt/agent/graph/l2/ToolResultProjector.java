package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * SPEC-04 FR-04-04 / §11 / T4-2：工具结果蒸馏与 Schema 绑定投影器。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>去除 {@code null} 字段、HTML 标签、内部表名/列名（{@code biz_*}/{@code sys_*}/{@code *_id}）与调试元数据；</li>
 *   <li>对自由文本（档案简介、题干、RAG 片段等）按码点安全截断，并显式标记 {@code truncated=true}；</li>
 *   <li><strong>严禁对任何数字（分数、通过率、人数、次数、星级、比率）做四舍五入或二次计算</strong>，
 *       保持事实原值逐字输出，确保 {@code RoleAgentNarrativeVerifier} 与 {@code FactPair} 100% 对齐；</li>
 *   <li>支持 {@code ai.agent.graph.tool-distillation-enabled} 开关；关闭时保留完整字段与文本，
 *       但依然强制执行敏感信息与 SQL 脱敏。</li>
 * </ul>
 */
@Component
public class ToolResultProjector {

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

    private final AiAgentProperties properties;

    @Autowired
    public ToolResultProjector(AiAgentProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public ToolResultProjector() {
        this(new AiAgentProperties());
    }

    public boolean isDistillationEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null || graph.isToolDistillationEnabled();
    }

    // ------------------------------------------------------------------
    // Output DTOs
    // ------------------------------------------------------------------

    public record DistilledSnippet(
            String sourceId,
            String chapter,
            String text,
            boolean truncated) {
        public DistilledSnippet {
            sourceId = sourceId == null ? "" : sourceId;
            chapter = chapter == null ? "" : chapter;
            text = text == null ? "" : text;
        }
    }

    public record DistilledFacts(
            String roleCode,
            boolean distilled,
            boolean truncated,
            LocalDateTime factCutoffAt,
            Map<String, Object> fields,
            List<DistilledSnippet> knowledgeSnippets,
            List<String> caveats,
            String promptText) {

        public DistilledFacts {
            roleCode = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
            knowledgeSnippets = List.copyOf(knowledgeSnippets == null ? List.of() : knowledgeSnippets);
            caveats = List.copyOf(caveats == null ? List.of() : caveats);
            promptText = promptText == null ? "" : promptText;
        }
    }

    public record DistilledMapResult(Map<String, Object> fields, boolean truncated) {
        public DistilledMapResult {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
        }
    }

    private record TextSanitization(String text, boolean truncated) {
    }

    // ------------------------------------------------------------------
    // Student facts projection
    // ------------------------------------------------------------------

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectStudentFacts(snapshot, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(snapshot, "snapshot");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        StudentProfileTool.Result profile = snapshot.profile();
        if (profile != null) {
            if (!profile.displayName().isBlank()) {
                TextSanitization name = sanitizeText(profile.displayName(), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!name.text().isEmpty()) {
                    fields.put("displayName", name.text());
                }
                anyTruncated |= name.truncated();
            }
            if (!profile.content().isBlank()) {
                TextSanitization content = sanitizeText(profile.content(), distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS);
                if (!content.text().isEmpty()) {
                    fields.put("profileSummary", content.text());
                }
                anyTruncated |= content.truncated();
            }
        }

        MockExamStatsTool.Stats stats = snapshot.examStats();
        if (stats.subject() != null) {
            fields.put("subject", String.valueOf(stats.subject()));
        }
        fields.put("examCount", String.valueOf(stats.examCount()));
        fields.put("averageScore", verbatimDouble(stats.averageScore()));
        if (stats.latestScore() != null) {
            fields.put("latestScore", String.valueOf(stats.latestScore()));
        }
        fields.put("passRate", verbatimDouble(stats.passRate()));
        if (stats.trend() != null && !stats.trend().isBlank()) {
            fields.put("trend", stats.trend().trim());
        }
        if (!stats.recentScores().isEmpty()) {
            fields.put("recentScores", stats.recentScores().stream().map(String::valueOf).toList());
        }
        if (!stats.weakChapters().isEmpty()) {
            fields.put("weakChapters", stats.weakChapters());
        }
        if (!stats.weakQuestionTypes().isEmpty()) {
            fields.put("weakQuestionTypes", stats.weakQuestionTypes());
        }
        // NOTE: stats.wrongQuestionIds() is internal DB primary keys -> intentionally omitted!

        WrongBookTool.Result wrongBook = snapshot.wrongBook();
        if (wrongBook != null) {
            fields.put("wrongBookQuestionCount", String.valueOf(wrongBook.questionCount()));
            fields.put("wrongBookTotalWrongTimes", String.valueOf(wrongBook.totalWrongTimes()));
            if (!wrongBook.chapterCounts().isEmpty()) {
                Map<String, String> chapters = new LinkedHashMap<>();
                wrongBook.chapterCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        chapters.put(k, String.valueOf(v));
                    }
                });
                if (!chapters.isEmpty()) {
                    fields.put("wrongBookChapterCounts", Collections.unmodifiableMap(chapters));
                }
            }
            if (!wrongBook.typeCounts().isEmpty()) {
                Map<String, String> types = new LinkedHashMap<>();
                wrongBook.typeCounts().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        types.put(k, String.valueOf(v));
                    }
                });
                if (!types.isEmpty()) {
                    fields.put("wrongBookTypeCounts", Collections.unmodifiableMap(types));
                }
            }
            if (!wrongBook.items().isEmpty()) {
                List<Map<String, Object>> projectedItems = new ArrayList<>();
                int limit = distillEnabled ? DEFAULT_MAX_WRONG_ITEMS : wrongBook.items().size();
                int count = 0;
                for (WrongBookTool.Item item : wrongBook.items()) {
                    if (item == null || count >= limit) {
                        if (item != null && distillEnabled) {
                            anyTruncated = true;
                        }
                        break;
                    }
                    Map<String, Object> row = new LinkedHashMap<>();
                    if (item.title() != null && !item.title().isBlank()) {
                        TextSanitization cleanTitle = sanitizeText(item.title(), distillEnabled, 90);
                        if (!cleanTitle.text().isEmpty()) {
                            row.put("title", cleanTitle.text());
                        }
                        anyTruncated |= cleanTitle.truncated();
                    }
                    if (item.chapter() != null && !item.chapter().isBlank()) {
                        row.put("chapter", item.chapter());
                    }
                    row.put("wrongTimes", String.valueOf(item.wrongTimes()));
                    // NOTE: item.questionId() is internal DB primary key -> intentionally omitted!
                    if (!row.isEmpty()) {
                        projectedItems.add(Collections.unmodifiableMap(row));
                        count++;
                    }
                }
                if (!projectedItems.isEmpty()) {
                    fields.put("topWrongQuestions", List.copyOf(projectedItems));
                }
            }
        }

        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = sanitizeCaveats(snapshot.caveats(), distillEnabled);
        String promptText = renderPromptText("STUDENT", snapshot.factCutoffAt(), fields, snippets, caveats);

        return new DistilledFacts(
                "STUDENT",
                distillEnabled,
                anyTruncated,
                snapshot.factCutoffAt(),
                fields,
                snippets,
                caveats,
                promptText);
    }

    // ------------------------------------------------------------------
    // Role facts projection (COACH / SCHOOL / ADMIN)
    // ------------------------------------------------------------------

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectRoleFacts(roleCode, bundle, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(bundle, "bundle");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        fields.put("analysisType", bundle.analysisType().name());

        if (!bundle.studentRisks().isEmpty()) {
            List<Map<String, Object>> riskList = new ArrayList<>();
            for (RoleAgentFactRows.CoachStudentRiskRow row : bundle.studentRisks()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                putIfNotNull(entry, "learningStage", row.learningStage() == null ? null : String.valueOf(row.learningStage()));
                putIfNotNull(entry, "lastAppointmentAt", row.lastAppointmentAt() == null ? null : row.lastAppointmentAt().toString());
                putIfNotNull(entry, "lastTrainingDate", row.lastTrainingDate() == null ? null : row.lastTrainingDate().toString());
                putIfNotBlank(entry, "latestTrainingSubject", row.latestTrainingSubject());
                putIfNotNull(entry, "latestMockScore", row.latestMockScore() == null ? null : String.valueOf(row.latestMockScore()));
                putIfNotBlank(entry, "latestExamStatus", row.latestExamStatus());
                entry.put("coachAssigned", String.valueOf(row.coachAssigned()));
                riskList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("studentRisks", List.copyOf(riskList));
        }

        if (!bundle.coachLoads().isEmpty()) {
            List<Map<String, Object>> loadList = new ArrayList<>();
            for (RoleAgentFactRows.CoachLoadRow row : bundle.coachLoads()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                entry.put("studentCount", String.valueOf(row.studentCount()));
                entry.put("upcomingAppointmentCount", String.valueOf(row.upcomingAppointmentCount()));
                entry.put("trainingCount", String.valueOf(row.trainingCount()));
                loadList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachLoads", List.copyOf(loadList));
        }

        if (!bundle.theoryPractice().isEmpty()) {
            List<Map<String, Object>> theoryList = new ArrayList<>();
            for (RoleAgentFactRows.TheoryPracticeRow row : bundle.theoryPractice()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                putIfNotNull(entry, "subject", row.subject() == null ? null : String.valueOf(row.subject()));
                entry.put("attempts", String.valueOf(row.attempts()));
                putIfNotNull(entry, "averageScore", verbatimDecimal(row.averageScore()));
                putIfNotNull(entry, "latestScore", row.latestScore() == null ? null : String.valueOf(row.latestScore()));
                putIfNotNull(entry, "passRate", verbatimDecimal(row.passRate()));
                entry.put("wrongQuestionCount", String.valueOf(row.wrongQuestionCount()));
                if (row.wrongBookQuestionCount() > 0) {
                    entry.put("wrongBookQuestionCount", String.valueOf(row.wrongBookQuestionCount()));
                }
                theoryList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("theoryPractice", List.copyOf(theoryList));
        }

        if (!bundle.coachReviews().isEmpty()) {
            List<Map<String, Object>> reviewList = new ArrayList<>();
            for (RoleAgentFactRows.CoachReviewRow row : bundle.coachReviews()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "displayName", sanitizePlain(row.displayName(), distillEnabled));
                entry.put("reviewCount", String.valueOf(row.reviewCount()));
                putIfNotNull(entry, "averageCoachStars", verbatimDecimal(row.averageCoachStars()));
                putIfNotNull(entry, "recentAverageCoachStars", verbatimDecimal(row.recentAverageCoachStars()));
                reviewList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachReviews", List.copyOf(reviewList));
        }

        if (!bundle.aggregates().isEmpty()) {
            List<Map<String, Object>> aggList = new ArrayList<>();
            for (RoleAgentFactRows.AggregateRow row : bundle.aggregates()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                putIfNotBlank(entry, "category", row.category());
                putIfNotBlank(entry, "value", row.value());
                entry.put("count", String.valueOf(row.count()));
                aggList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("aggregates", List.copyOf(aggList));
        }

        List<DistilledSnippet> snippets = projectRagSnippets(ragResult, distillEnabled);
        for (DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = sanitizeCaveats(bundle.caveats(), distillEnabled);
        String promptText = renderPromptText(roleCode, bundle.dataAsOf(), fields, snippets, caveats);

        return new DistilledFacts(
                roleCode,
                distillEnabled,
                anyTruncated,
                bundle.dataAsOf(),
                fields,
                snippets,
                caveats,
                promptText);
    }

    // ------------------------------------------------------------------
    // Generic map projection (strips null, HTML, internal table/column & debug keys)
    // ------------------------------------------------------------------

    public DistilledMapResult projectMap(Map<String, Object> raw, boolean distillEnabled) {
        if (raw == null || raw.isEmpty()) {
            return new DistilledMapResult(Map.of(), false);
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
                DistilledMapResult nestedResult = projectMap(typed, distillEnabled);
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
        return new DistilledMapResult(clean, anyTruncated);
    }

    // ------------------------------------------------------------------
    // Sanitization & deterministic prompt rendering
    // ------------------------------------------------------------------

    private List<DistilledSnippet> projectRagSnippets(ConditionalKnowledgeSearchNode.Result ragResult,
                                                      boolean distillEnabled) {
        if (ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()) {
            return List.of();
        }
        List<AiSource> sources = ragResult.sources();
        List<String> rawSnippets = ragResult.snippets();
        List<DistilledSnippet> out = new ArrayList<>(rawSnippets.size());
        for (int i = 0; i < rawSnippets.size(); i++) {
            String raw = rawSnippets.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            AiSource src = i < sources.size() ? sources.get(i) : null;
            TextSanitization clean = sanitizeText(raw, distillEnabled, DEFAULT_MAX_SNIPPET_CODE_POINTS);
            if (!clean.text().isEmpty()) {
                out.add(new DistilledSnippet(
                        src == null ? "" : src.id(),
                        src == null ? "" : src.chapter(),
                        clean.text(),
                        clean.truncated()));
            }
        }
        return List.copyOf(out);
    }

    private List<String> sanitizeCaveats(List<String> rawCaveats, boolean distillEnabled) {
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

    private String sanitizePlain(String raw, boolean distillEnabled) {
        return sanitizeText(raw, distillEnabled, DEFAULT_MAX_TEXT_CODE_POINTS).text();
    }

    private TextSanitization sanitizeText(String raw, boolean distillEnabled, int maxCodePoints) {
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

    private static boolean isStrippedKey(String key) {
        return STRIPPED_KEY_PATTERN.matcher(key.trim()).matches();
    }

    /** Verbatim decimal formatting — strips redundant trailing zeros (e.g. 40.000000 -> 40) without rounding. */
    private static String verbatimDecimal(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal normalized = value.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : value.stripTrailingZeros();
        return normalized.toPlainString();
    }

    /** Verbatim double formatting via BigDecimal.valueOf — strips redundant trailing zeros without rounding. */
    private static String verbatimDouble(double value) {
        BigDecimal bd = BigDecimal.valueOf(value);
        BigDecimal normalized = bd.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : bd.stripTrailingZeros();
        return normalized.toPlainString();
    }

    private static void putIfNotBlank(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private static void putIfNotNull(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private static String renderPromptText(String roleCode,
                                           LocalDateTime cutoff,
                                           Map<String, Object> fields,
                                           List<DistilledSnippet> snippets,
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
                DistilledSnippet s = snippets.get(i);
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

    private static void appendValue(StringBuilder sb, Object value) {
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
