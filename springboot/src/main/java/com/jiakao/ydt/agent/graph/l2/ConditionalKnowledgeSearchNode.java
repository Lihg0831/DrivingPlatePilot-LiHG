package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * SPEC-04 FR-04-01 / §8.3 / T4-2：L2 条件 {@code KNOWLEDGE_SEARCH} 节点（0–1 次调用）。
 *
 * <p>确定性判断是否需要检索驾考教材/题库知识：</p>
 * <ul>
 *   <li><b>STUDENT</b>：存在薄弱章节/题型，或用户目标明确涉及交规/标志/灯光/高速/题库等知识点时触发；
 *       否则跳过（{@value #STATUS_SKIPPED_NOT_NEEDED}）。</li>
 *   <li><b>COACH</b>：{@code EXAM_READINESS}（{@code usesKnowledge=true}）或关注点涉及理论/交规/考点时触发；
 *       否则跳过。</li>
 *   <li><b>SCHOOL / ADMIN</b>：运营与平台治理分析不需要驾考教材检索，恒跳过。</li>
 * </ul>
 * <p>检索不可用或异常时优雅降级，绝不中断主流程。</p>
 */
@Slf4j
@Component
public class ConditionalKnowledgeSearchNode {

    public static final String STATUS_SKIPPED_NOT_NEEDED = "SKIPPED_NOT_NEEDED";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_NO_HITS = "NO_HITS";
    public static final String STATUS_RAG_UNAVAILABLE = "RAG_UNAVAILABLE";
    public static final String STATUS_RAG_DISABLED = "RAG_DISABLED";
    public static final String STATUS_RAG_FAILED = "RAG_FAILED";

    private static final int DEFAULT_TOP_K = 3;
    private static final int MAX_QUERY_TERMS = 3;
    private static final int MAX_V2_QUERY_TERMS = 4;
    private static final int MAX_GOAL_KEYWORDS = 2;
    private static final int MAX_QUERY_CHARS = 120;

    private static final Set<String> GENERIC_META_KEYWORDS = Set.of(
            "科目一", "科目四", "科目1", "科目4", "理论", "考点", "题库", "教材", "知识点", "规则");

    private static final List<String> DRIVING_KNOWLEDGE_KEYWORDS = List.of(
            "标志", "标线", "信号", "交规", "法规", "安全法", "高速", "灯光", "夜间",
            "让行", "扣分", "记分", "限速", "酒驾", "超速", "路口", "文明驾驶", "安全行车",
            "事故", "急救", "刹车", "转向", "考点", "题库", "教材", "知识点", "规则", "处罚",
            "违章", "理论", "科目一", "科目四", "科目1", "科目4", "交警", "手势", "车距");

    public record Result(
            boolean triggered,
            String knowledgeStatus,
            String query,
            List<AiSource> sources,
            List<String> snippets,
            String skipReason,
            boolean degraded) {

        public Result {
            knowledgeStatus = (knowledgeStatus == null || knowledgeStatus.isBlank())
                    ? "UNKNOWN" : knowledgeStatus;
            query = query == null ? "" : query;
            sources = List.copyOf(sources == null ? List.of() : sources);
            snippets = List.copyOf(snippets == null ? List.of() : snippets);
            skipReason = skipReason == null ? "" : skipReason;
        }

        public static Result skipped(String reason) {
            return new Result(false, STATUS_SKIPPED_NOT_NEEDED, "", List.of(), List.of(), reason, false);
        }

        public static Result unavailable(String status, String query) {
            return new Result(true, status, query, List.of(), List.of(), "", true);
        }
    }

    /**
     * 学员侧条件知识检索。
     */
    public Result evaluateForStudent(
            SecurityUser user,
            int subject,
            int periodDays,
            int topK,
            String goal,
            DeterministicFactSnapshot.StudentFactsSnapshot facts,
            DrivingKnowledgeTool knowledgeTool,
            RagContextAssembler ragContextAssembler,
            AgentTrajectoryRecorder recorder) {
        return evaluateForStudentTool(user, subject, periodDays, topK, goal, facts,
                knowledgeTool, ragContextAssembler, recorder);
    }

    public Result evaluateForStudentTool(
            SecurityUser user,
            int subject,
            int periodDays,
            int topK,
            String goal,
            DeterministicFactSnapshot.StudentFactsSnapshot facts,
            DrivingAgentTool knowledgeTool,
            RagContextAssembler ragContextAssembler,
            AgentTrajectoryRecorder recorder) {
        return evaluateForStudentTool(user, subject, periodDays, topK, goal, null, null, facts,
                knowledgeTool, ragContextAssembler, recorder);
    }

    public Result evaluateForStudentTool(
            SecurityUser user,
            int subject,
            int periodDays,
            int topK,
            String goal,
            StudentPreferences prefs,
            StudentDiagnosticSummary diagnostic,
            DeterministicFactSnapshot.StudentFactsSnapshot facts,
            DrivingAgentTool knowledgeTool,
            RagContextAssembler ragContextAssembler,
            AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(user, "user");
        int normalizedSubject = (subject == 4) ? 4 : 1;
        int normalizedTopK = (topK < 1 || topK > 10) ? DEFAULT_TOP_K : topK;

        String query = (prefs == null && diagnostic == null)
                ? deriveStudentQuery(facts, goal)
                : deriveStudentQuery(facts, goal, prefs, diagnostic);
        if (query == null || query.isBlank()) {
            String reason = "无薄弱章节/题型且未指定具体交规知识点，跳过知识检索";
            recordSkippedSpan(recorder, reason);
            return Result.skipped(reason);
        }

        if (knowledgeTool == null) {
            recordFailedTool(recorder, query, STATUS_RAG_UNAVAILABLE, "TOOL_ERROR");
            return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
        }

        String parentSpanId = recorder == null ? "" : recorder.currentSpanId();
        AgentTrajectoryRecorder.SpanHandle span = recorder == null ? null : recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, DrivingKnowledgeTool.NAME, parentSpanId,
                "条件知识检索: " + query);
        try {
            DrivingAgentToolContext ctx = new DrivingAgentToolContext(
                    user,
                    new DrivingAgentRequest(normalizedSubject, Math.max(1, Math.min(365, periodDays)),
                            query, normalizedTopK),
                    Map.of("query", query));
            Object rawResult = knowledgeTool.execute(ctx);
            DrivingKnowledgeTool.Result toolResult = rawResult instanceof DrivingKnowledgeTool.Result r ? r : null;
            if (toolResult == null) {
                finishFailedSpan(recorder, span, query, STATUS_RAG_UNAVAILABLE, "TOOL_ERROR");
                return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
            }
            if (!toolResult.available()) {
                String status = toolResult.status().isBlank() ? STATUS_RAG_UNAVAILABLE : toolResult.status();
                finishFailedSpan(recorder, span, query, status, "TOOL_ERROR");
                return Result.unavailable(status, query);
            }
            Result assembled = assembleHits(normalizedSubject, query, toolResult.items(), toolResult.status(),
                    ragContextAssembler);
            finishSucceededSpan(recorder, span, query, assembled.knowledgeStatus(), assembled.sources().size());
            return assembled;
        } catch (RuntimeException ex) {
            log.warn("l2_conditional_rag_student_failed errorType={}", ex.getClass().getSimpleName());
            String errorCategory = DegradedReasonCodeMapper.classifySpanError(ex);
            finishFailedSpan(recorder, span, query, STATUS_RAG_UNAVAILABLE, errorCategory);
            return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
        }
    }

    /**
     * 角色侧（教练 / 驾校 / 管理员）条件知识检索。
     */
    public Result evaluateForRole(
            RoleAgentAnalysisType analysisType,
            String focus,
            RoleAgentFactBundle bundle,
            int topK,
            RagSearchService ragSearchService,
            RagContextAssembler ragContextAssembler,
            AgentTrajectoryRecorder recorder) {
        Objects.requireNonNull(analysisType, "analysisType");

        RoleAgentType roleType = analysisType.roleAgentType();
        if (roleType == RoleAgentType.SCHOOL_OPERATION || roleType == RoleAgentType.ADMIN_GOVERNANCE) {
            String reason = "驾校运营与平台治理分析无需检索驾考教材知识库";
            recordSkippedSpan(recorder, reason);
            return Result.skipped(reason);
        }

        // COACH_TEACHING: trigger for EXAM_READINESS (usesKnowledge=true) or theory/knowledge focus
        boolean requiresKnowledge = analysisType.usesKnowledge() || containsDrivingKnowledgeKeyword(focus);
        if (!requiresKnowledge) {
            String reason = "当前教学分析聚焦常规带教风险，无需检索题库教材";
            recordSkippedSpan(recorder, reason);
            return Result.skipped(reason);
        }

        int subject = resolveCoachSubject(focus, bundle);
        String query = deriveCoachQuery(subject, focus);
        if (query.isBlank()) {
            String reason = "无法派生有效的理论检索词，跳过知识检索";
            recordSkippedSpan(recorder, reason);
            return Result.skipped(reason);
        }

        if (ragSearchService == null) {
            recordFailedTool(recorder, query, STATUS_RAG_UNAVAILABLE, "TOOL_ERROR");
            return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
        }

        int normalizedTopK = (topK < 1 || topK > 10) ? DEFAULT_TOP_K : topK;
        String parentSpanId = recorder == null ? "" : recorder.currentSpanId();
        AgentTrajectoryRecorder.SpanHandle span = recorder == null ? null : recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, DrivingKnowledgeTool.NAME, parentSpanId,
                "条件知识检索: " + query);
        try {
            RagSearchResponse response = ragSearchService.search(
                    new RagSearchRequest(query, subject, normalizedTopK));
            if (response == null) {
                finishFailedSpan(recorder, span, query, STATUS_RAG_UNAVAILABLE, "TOOL_ERROR");
                return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
            }
            List<RagSearchItem> items = response.items() == null ? List.of() : response.items();
            String status = items.isEmpty() ? STATUS_NO_HITS : STATUS_READY;
            Result assembled = assembleHits(subject, query, items, status, ragContextAssembler);
            finishSucceededSpan(recorder, span, query, assembled.knowledgeStatus(), assembled.sources().size());
            return assembled;
        } catch (BusinessException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            String status = message.contains("RAG 功能未启用") ? STATUS_RAG_DISABLED : STATUS_RAG_FAILED;
            log.warn("l2_conditional_rag_role_business_error status={} errorType={}",
                    status, ex.getClass().getSimpleName());
            finishFailedSpan(recorder, span, query, status, DegradedReasonCodeMapper.classifySpanError(ex));
            return Result.unavailable(status, query);
        } catch (RuntimeException ex) {
            log.warn("l2_conditional_rag_role_failed errorType={}", ex.getClass().getSimpleName());
            finishFailedSpan(recorder, span, query, STATUS_RAG_UNAVAILABLE,
                    DegradedReasonCodeMapper.classifySpanError(ex));
            return Result.unavailable(STATUS_RAG_UNAVAILABLE, query);
        }
    }

    // ------------------------------------------------------------------
    // Deterministic trigger & query derivation
    // ------------------------------------------------------------------

    String deriveStudentQuery(DeterministicFactSnapshot.StudentFactsSnapshot facts, String goal) {
        Set<String> weakChapters = new LinkedHashSet<>();
        Set<String> weakTypes = new LinkedHashSet<>();
        if (facts != null) {
            MockExamStatsTool.Stats stats = facts.examStats();
            if (stats != null) {
                addNonBlank(weakChapters, stats.weakChapters());
                addNonBlank(weakTypes, stats.weakQuestionTypes());
            }
            WrongBookTool.Result wrongBook = facts.wrongBook();
            if (wrongBook != null) {
                addNonBlank(weakChapters, wrongBook.chapterCounts().keySet());
                addNonBlank(weakTypes, wrongBook.typeCounts().keySet());
            }
        }
        if (!weakChapters.isEmpty()) {
            return boundQuery(String.join("、", weakChapters.stream().limit(MAX_QUERY_TERMS).toList()));
        }
        if (!weakTypes.isEmpty()) {
            return boundQuery(String.join("、", weakTypes.stream().limit(MAX_QUERY_TERMS).toList()));
        }
        if (containsDrivingKnowledgeKeyword(goal)) {
            return boundQuery(RoleAgentSensitiveDataPolicy.redactModelText(goal).trim());
        }
        return "";
    }

    public String deriveStudentQuery(
            DeterministicFactSnapshot.StudentFactsSnapshot facts,
            String goal,
            StudentPreferences prefs) {
        return deriveStudentQuery(facts, goal, prefs, null);
    }

    public String deriveStudentQuery(
            DeterministicFactSnapshot.StudentFactsSnapshot facts,
            String goal,
            StudentPreferences prefs,
            StudentDiagnosticSummary diagnostic) {
        boolean hasOverlap = diagnostic != null && !diagnostic.highRiskOverlapChapters().isEmpty();
        boolean hasGoalKeyword = containsDrivingKnowledgeKeyword(goal);
        if (prefs == null && !hasOverlap && !hasGoalKeyword) {
            return deriveStudentQuery(facts, goal);
        }

        LinkedHashSet<String> terms = new LinkedHashSet<>();

        // 1. Specific driving knowledge keywords extracted from redacted goal (up to 2)
        List<String> goalKeywords = extractGoalKnowledgeKeywords(goal);
        for (String kw : goalKeywords) {
            addTermBounded(terms, kw, MAX_V2_QUERY_TERMS);
        }

        // 2. TRICKY_RULES preference boost when goal had no specific driving knowledge keyword
        boolean trickyFocus = prefs != null
                && prefs.focusAreas().stream().anyMatch(StudentPreferences.FOCUS_TRICKY_RULES::equalsIgnoreCase);
        if (trickyFocus && goalKeywords.isEmpty()) {
            boolean hasAnyWeakData = hasOverlap || hasWeakChaptersOrTypes(facts);
            addTermBounded(terms, "易错交规", MAX_V2_QUERY_TERMS);
            addTermBounded(terms, "扣分", MAX_V2_QUERY_TERMS);
            if (!hasAnyWeakData) {
                addTermBounded(terms, "标志", MAX_V2_QUERY_TERMS);
            }
        }

        // 3. High-risk overlap chapters (both high-wrong and user-marked/favorited)
        if (hasOverlap) {
            for (String chapter : diagnostic.highRiskOverlapChapters()) {
                addTermBounded(terms, chapter, MAX_V2_QUERY_TERMS);
            }
        }

        // 4. Wrong-book chapters -> exam weak chapters -> weak question types
        if (facts != null) {
            WrongBookTool.Result wrongBook = facts.wrongBook();
            if (wrongBook != null) {
                for (String chapter : wrongBook.chapterCounts().keySet()) {
                    addTermBounded(terms, chapter, MAX_V2_QUERY_TERMS);
                }
            }
            MockExamStatsTool.Stats stats = facts.examStats();
            if (stats != null) {
                for (String chapter : stats.weakChapters()) {
                    addTermBounded(terms, chapter, MAX_V2_QUERY_TERMS);
                }
            }
            if (wrongBook != null) {
                for (String type : wrongBook.typeCounts().keySet()) {
                    addTermBounded(terms, type, MAX_V2_QUERY_TERMS);
                }
            }
            if (stats != null) {
                for (String type : stats.weakQuestionTypes()) {
                    addTermBounded(terms, type, MAX_V2_QUERY_TERMS);
                }
            }
        }

        // 5. Generic meta keywords as fallback only (no specific keywords, no TRICKY_RULES boost, no weak/overlap data)
        if (terms.isEmpty()) {
            for (String meta : extractGenericMetaKeywords(goal)) {
                addTermBounded(terms, meta, MAX_V2_QUERY_TERMS);
            }
        }

        if (terms.isEmpty()) {
            return "";
        }
        return boundQuery(String.join("、", terms));
    }

    private static List<String> extractGoalKnowledgeKeywords(String goal) {
        return extractGoalKeywords(goal, false);
    }

    private static List<String> extractGenericMetaKeywords(String goal) {
        return extractGoalKeywords(goal, true);
    }

    private static List<String> extractGoalKeywords(String goal, boolean genericOnly) {
        if (goal == null || goal.isBlank()) {
            return List.of();
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(goal).replace(" ", "");
        if (redacted.isBlank()) {
            return List.of();
        }
        record KeywordMatch(String keyword, int position) {
        }
        List<KeywordMatch> matches = new ArrayList<>();
        for (String keyword : DRIVING_KNOWLEDGE_KEYWORDS) {
            boolean isGeneric = GENERIC_META_KEYWORDS.contains(keyword);
            if (isGeneric != genericOnly) {
                continue;
            }
            int pos = redacted.indexOf(keyword);
            if (pos >= 0) {
                matches.add(new KeywordMatch(keyword, pos));
            }
        }
        if (matches.isEmpty()) {
            return List.of();
        }
        matches.sort(Comparator.comparingInt(KeywordMatch::position)
                .thenComparing(Comparator.comparingInt((KeywordMatch m) -> m.keyword().length()).reversed()));
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        for (KeywordMatch match : matches) {
            selected.add(match.keyword());
            if (selected.size() >= MAX_GOAL_KEYWORDS) {
                break;
            }
        }
        return List.copyOf(selected);
    }

    private static boolean hasWeakChaptersOrTypes(DeterministicFactSnapshot.StudentFactsSnapshot facts) {
        if (facts == null) {
            return false;
        }
        WrongBookTool.Result wb = facts.wrongBook();
        if (wb != null && (!wb.chapterCounts().isEmpty() || !wb.typeCounts().isEmpty())) {
            return true;
        }
        MockExamStatsTool.Stats stats = facts.examStats();
        return stats != null && (!stats.weakChapters().isEmpty() || !stats.weakQuestionTypes().isEmpty());
    }

    private static void addTermBounded(Set<String> target, String candidate, int maxTerms) {
        if (target.size() >= maxTerms || candidate == null || candidate.isBlank()) {
            return;
        }
        target.add(candidate.trim());
    }

    private int resolveCoachSubject(String focus, RoleAgentFactBundle bundle) {
        if (focus != null) {
            String normalized = focus.replace(" ", "");
            if (normalized.contains("科目四") || normalized.contains("科目4")) {
                return 4;
            }
            if (normalized.contains("科目一") || normalized.contains("科目1")) {
                return 1;
            }
        }
        if (bundle != null && !bundle.theoryPractice().isEmpty()) {
            boolean hasSubject1 = false;
            boolean hasSubject4 = false;
            for (RoleAgentFactRows.TheoryPracticeRow row : bundle.theoryPractice()) {
                if (Integer.valueOf(1).equals(row.subject())) {
                    hasSubject1 = true;
                } else if (Integer.valueOf(4).equals(row.subject())) {
                    hasSubject4 = true;
                }
            }
            if (hasSubject4 && !hasSubject1) {
                return 4;
            }
        }
        return 1;
    }

    private String deriveCoachQuery(int subject, String focus) {
        if (containsDrivingKnowledgeKeyword(focus)) {
            return boundQuery(RoleAgentSensitiveDataPolicy.redactModelText(focus).trim());
        }
        return "科目" + (subject == 4 ? "四" : "一") + "考试准备度易错知识点与交规重点";
    }

    static boolean containsDrivingKnowledgeKeyword(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.replace(" ", "");
        for (String keyword : DRIVING_KNOWLEDGE_KEYWORDS) {
            if (normalized.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private Result assembleHits(int subject,
                                String query,
                                List<RagSearchItem> items,
                                String rawStatus,
                                RagContextAssembler ragContextAssembler) {
        List<RagSearchItem> safeItems = items == null ? List.of() : items;
        List<AiSource> sources;
        if (ragContextAssembler != null) {
            RagContextAssembler.RagContext ctx = ragContextAssembler.assembleFromItems(subject, safeItems);
            sources = ctx.sources();
        } else {
            List<AiSource> directSources = new ArrayList<>();
            for (RagSearchItem item : safeItems) {
                if (item != null && item.content() != null && !item.content().isBlank()) {
                    directSources.add(new AiSource(
                            item.id(), item.questionId(), item.subject(), item.chapter(), item.score()));
                }
            }
            sources = List.copyOf(directSources);
        }

        List<String> snippets = new ArrayList<>();
        for (RagSearchItem item : safeItems) {
            if (item != null && item.content() != null && !item.content().isBlank()) {
                snippets.add(item.content().trim());
            }
        }
        String status = (rawStatus == null || rawStatus.isBlank())
                ? (snippets.isEmpty() ? STATUS_NO_HITS : STATUS_READY)
                : rawStatus;
        return new Result(true, status, query, sources, snippets, "", false);
    }

    // ------------------------------------------------------------------
    // Span / tool telemetry helpers
    // ------------------------------------------------------------------

    private static void recordSkippedSpan(AgentTrajectoryRecorder recorder, String skipReason) {
        if (recorder == null) {
            return;
        }
        String parentSpanId = recorder.currentSpanId();
        AgentTrajectoryRecorder.SpanHandle span = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, DrivingKnowledgeTool.NAME, parentSpanId,
                "条件跳过知识检索: " + skipReason);
        recorder.endSpan(span, AgentTrajectoryEvent.SPAN_SKIPPED, "", skipReason);
    }

    private static void recordFailedTool(AgentTrajectoryRecorder recorder, String query,
                                         String status, String errorCategory) {
        if (recorder == null) {
            return;
        }
        String parentSpanId = recorder.currentSpanId();
        AgentTrajectoryRecorder.SpanHandle span = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_TOOL, DrivingKnowledgeTool.NAME, parentSpanId,
                "条件知识检索: " + query);
        finishFailedSpan(recorder, span, query, status, errorCategory);
    }

    private static void finishSucceededSpan(AgentTrajectoryRecorder recorder,
                                            AgentTrajectoryRecorder.SpanHandle span,
                                            String query,
                                            String status,
                                            int hitCount) {
        if (recorder == null) {
            return;
        }
        String summary = "状态=" + status + "，命中=" + hitCount;
        recorder.recordTool(DrivingKnowledgeTool.NAME, "{\"query\":\"" + escapeJson(query) + "\"}", true, summary);
        recorder.endSpan(span, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", summary);
    }

    private static void finishFailedSpan(AgentTrajectoryRecorder recorder,
                                         AgentTrajectoryRecorder.SpanHandle span,
                                         String query,
                                         String status,
                                         String errorCategory) {
        if (recorder == null) {
            return;
        }
        recorder.recordTool(DrivingKnowledgeTool.NAME, "{\"query\":\"" + escapeJson(query) + "\"}", false, status);
        recorder.endSpan(span, AgentTrajectoryEvent.SPAN_FAILED, errorCategory, status);
    }

    private static void addNonBlank(Set<String> target, Iterable<String> values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                target.add(value.trim());
            }
        }
    }

    private static String boundQuery(String text) {
        if (text == null) {
            return "";
        }
        String collapsed = text.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (collapsed.codePointCount(0, collapsed.length()) <= MAX_QUERY_CHARS) {
            return collapsed;
        }
        return collapsed.substring(0, collapsed.offsetByCodePoints(0, MAX_QUERY_CHARS));
    }

    private static String escapeJson(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
