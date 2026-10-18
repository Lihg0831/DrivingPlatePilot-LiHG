package com.jiakao.ydt.agent.role.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Optional, read-only narrative enrichment for every role-Agent analysis.
 *
 * @deprecated 入口改写后<strong>没有任何生产调用者</strong>：角色结果的叙事字段现在由
 *     {@code com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter} 在唯一图入口
 *     （{@code TracedChatModel}）之后产出，因此本类保留的那条<em>非图</em>模型通道
 *     （{@code OpenAiChatService}）已经不再被任何角色链路使用。标记为待移除，行为与测试保持不变。
 */
@Deprecated(forRemoval = true)
@Service
public class RoleAgentNarrativeService {

    private static final String EXAM_KNOWLEDGE_QUERY =
            "驾考考试准备和模拟考试复习建议，只提供公开知识依据";
    private static final String NARRATIVE_REQUEST =
            "请仅根据 trusted_role_data 中的事实和公开知识证据，生成一句不超过180字的中文事实摘要。"
                    + "不得新增姓名、数字、状态或业务动作，不得提出提交、审批、预约、分配、通知或发送操作。";
    private static final int MAX_FACT_CHARS = 12_000;

    private final OpenAiChatService chatService;
    private final RagContextAssembler ragContextAssembler;
    private final RoleAgentNarrativeVerifier verifier;
    private final RoleAgentResultAssembler resultAssembler;
    private final RoleAgentExecutionBoundary executionBoundary;
    private final RoleAgentNarrativeTemplates templates;

    @Autowired
    public RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentResultAssembler resultAssembler,
            RoleAgentExecutionBoundary executionBoundary,
            RoleAgentNarrativeTemplates templates) {
        this.chatService = chatService;
        this.ragContextAssembler = ragContextAssembler;
        this.verifier = verifier;
        this.resultAssembler = resultAssembler;
        this.executionBoundary = executionBoundary;
        this.templates = Objects.requireNonNull(templates, "templates");
    }

    /** Compatibility constructor for callers that do not inject the deadline boundary. */
    public RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentResultAssembler resultAssembler,
            RoleAgentExecutionBoundary executionBoundary) {
        this(chatService, ragContextAssembler, verifier, resultAssembler,
                executionBoundary, new RoleAgentNarrativeTemplates());
    }

    public RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler,
            RoleAgentNarrativeVerifier verifier) {
        this(chatService, ragContextAssembler, verifier, new RoleAgentResultAssembler(),
                RoleAgentExecutionBoundary.fallback(), new RoleAgentNarrativeTemplates());
    }

    public RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler) {
        this(chatService, ragContextAssembler, new RoleAgentNarrativeVerifier(),
                new RoleAgentResultAssembler(), RoleAgentExecutionBoundary.fallback(),
                new RoleAgentNarrativeTemplates());
    }

    public RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentResultAssembler resultAssembler) {
        this(chatService, ragContextAssembler, verifier, resultAssembler,
                RoleAgentExecutionBoundary.fallback(), new RoleAgentNarrativeTemplates());
    }

    /**
     * Retains the package-private construction signature used by the original
     * unit tests; narrative serialization no longer needs the mapper.
     */
    RoleAgentNarrativeService(
            OpenAiChatService chatService,
            RagContextAssembler ragContextAssembler,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentResultAssembler resultAssembler,
            ObjectMapper ignoredObjectMapper) {
        this(chatService, ragContextAssembler, verifier, resultAssembler,
                RoleAgentExecutionBoundary.fallback(), new RoleAgentNarrativeTemplates());
    }

    public RoleAgentAnalysisResponse enrich(
            SecurityUser user,
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts) {
        return enrich(user, response, facts, (Duration) null, null);
    }

    /**
     * Enriches an already deterministic response without allowing the optional
     * model request to outlive the role-Agent's server-owned deadline.
     */
    public RoleAgentAnalysisResponse enrich(
            SecurityUser user,
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts,
            Duration remainingBudget) {
        return enrich(user, response, facts, remainingBudget, null);
    }

    public RoleAgentAnalysisResponse enrich(
            SecurityUser user,
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts,
            Duration remainingBudget,
            String focus) {
        try {
            long deadlineNanos = toDeadlineNanos(remainingBudget);
            return enrich(user, response, facts, deadlineNanos, focus);
        } catch (NarrativeTimeoutException error) {
            return expiredBudgetFallback(response, facts);
        }
    }

    /** Builds the deterministic degraded result when the optional stage cannot run. */
    public RoleAgentAnalysisResponse fallback(
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts) {
        return expiredBudgetFallback(response, facts);
    }

    private RoleAgentAnalysisResponse enrich(
            SecurityUser user,
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts,
            long deadlineNanos,
            String focus) {
        if (response == null || facts == null) {
            return response;
        }
        RoleAgentAnalysisType analysisType;
        try {
            analysisType = RoleAgentAnalysisType.valueOf(response.analysisType());
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return response;
        }
        String deterministic = templates.summary(analysisType, facts);
        if (facts.isEmpty()) {
            return resultAssembler.withNarrative(response, deterministic, false, null, response.sources());
        }

        Set<String> allowedTokens = allowedTokens(response, facts, deterministic);
        String trustedFacts = boundedFacts(facts);
        RagContextAssembler.RagContext ragContext = RagContextAssembler.RagContext.empty(null);
        String caveat = null;

        if (analysisType.usesKnowledge()) {
            try {
                RagContextAssembler.RagContext assembledRagContext = executeWithinDeadline(
                        () -> ragContextAssembler.assemble(EXAM_KNOWLEDGE_QUERY, null), deadlineNanos);
                ragContext = assembledRagContext == null
                        ? RagContextAssembler.RagContext.empty(null) : assembledRagContext;
                if (!ragContext.hasEvidence()) {
                    caveat = mergeCaveat(caveat, "驾考知识证据暂无");
                }
            } catch (NarrativeTimeoutException error) {
                return deterministicFallback(response, deterministic,
                        mergeCaveat(caveat, "驾考知识检索暂不可用；模型摘要暂不可用"), ragContext.sources());
            } catch (RuntimeException error) {
                caveat = mergeCaveat(caveat, "驾考知识检索暂不可用");
            }
        }

        try {
            checkDeadline(deadlineNanos);
            AiChatRequest request = new AiChatRequest();
            request.setTurnId(java.util.UUID.randomUUID().toString());
            request.setMessage(narrativePrompt(focus));
            RagContextAssembler.RagContext modelRagContext = ragContext;
            AiChatResponse model = executeWithinDeadline(
                    () -> remainingBudget(deadlineNanos) == null
                            ? chatService.chatWithTrustedRoleAgentFacts(user, request, trustedFacts, modelRagContext)
                            : chatService.chatWithTrustedRoleAgentFacts(
                                    user, request, trustedFacts, modelRagContext, remainingBudget(deadlineNanos)),
                    deadlineNanos);
            checkDeadline(deadlineNanos);
            String candidate = model == null ? null : model.getReply();
            String summary = verifier.verifiedOrFallback(candidate, allowedTokens, deterministic, facts);
            boolean accepted = candidate != null && candidate.equals(summary)
                    && verifier.isSafe(candidate, allowedTokens, deterministic, facts);
            if (!accepted) {
                summary = deterministic;
                caveat = mergeCaveat(caveat, "模型摘要未通过安全校验");
            }
            List<com.jiakao.ydt.dto.AiSource> sources = model == null ? List.of() : model.getSources();
            return resultAssembler.withNarrative(response, summary, caveat != null, caveat, sources);
        } catch (NarrativeTimeoutException error) {
            return deterministicFallback(response, deterministic,
                    mergeCaveat(caveat, "模型摘要暂不可用"), ragContext.sources());
        } catch (RuntimeException error) {
            return deterministicFallback(response, deterministic,
                    mergeCaveat(caveat, "模型摘要暂不可用"), ragContext.sources());
        }
    }

    private String boundedFacts(RoleAgentFactBundle facts) {
        StringBuilder text = new StringBuilder();
        text.append("analysisType=").append(facts.analysisType().name()).append('\n');
        appendCoverage(text, facts);
        for (RoleAgentFactRows.CoachStudentRiskRow row : facts.studentRisks()) {
            if (!isAdmin(facts)) {
                append(text, "student", row.displayName(), row.learningStage(), row.latestMockScore(),
                        row.latestExamStatus(), row.coachAssigned());
            }
        }
        for (RoleAgentFactRows.CoachLoadRow row : facts.coachLoads()) {
            if (!isAdmin(facts)) {
                append(text, "coach", row.displayName(), row.studentCount(), row.upcomingAppointmentCount(),
                        row.trainingCount());
            }
        }
        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            append(text, "aggregate", row.category(), row.value(), row.count());
        }
        for (RoleAgentFactRows.TheoryPracticeRow row : facts.theoryPractice()) {
            if (!isAdmin(facts)) {
                append(text, "theoryPractice", row.displayName(), row.subject(), row.attempts(),
                        row.averageScore(), row.latestScore(), row.passRate(), row.wrongQuestionCount(),
                        row.lastPracticeAt(), row.dataAsOf());
            }
        }
        for (RoleAgentFactRows.CoachReviewRow row : facts.coachReviews()) {
            if (!isAdmin(facts)) {
                append(text, "coachReviews", row.displayName(), row.reviewCount(),
                        row.averageCoachStars(), row.recentAverageCoachStars(), row.dataAsOf());
            }
        }
        append(text, "dataAsOf", facts.dataAsOf());
        for (String caveat : facts.caveats()) {
            append(text, "caveat", caveat);
        }
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(text.toString());
        if (safe.length() <= MAX_FACT_CHARS) {
            return safe;
        }
        return safe.substring(0, MAX_FACT_CHARS);
    }

    private Set<String> allowedTokens(
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts,
            String deterministic) {
        Set<String> tokens = new HashSet<>();
        addVocabulary(tokens, response.summary());
        addVocabulary(tokens, deterministic);
        for (var priority : response.priorities()) {
            addVocabulary(tokens, priority.displayName());
            addVocabulary(tokens, priority.priority());
            addVocabulary(tokens, priority.recommendation());
            priority.evidence().forEach(value -> addVocabulary(tokens, value));
        }
        for (var recommendation : response.recommendations()) {
            addVocabulary(tokens, recommendation.priority());
            addVocabulary(tokens, recommendation.text());
        }
        if (!isAdmin(facts)) {
            facts.studentRisks().forEach(row -> {
                addVocabulary(tokens, row.displayName());
                addVocabulary(tokens, row.latestExamStatus());
                addVocabulary(tokens, row.latestTrainingSubject());
                addVocabulary(tokens, row.latestMockScore());
            });
            facts.coachLoads().forEach(row -> {
                addVocabulary(tokens, row.displayName());
                addVocabulary(tokens, row.studentCount());
                addVocabulary(tokens, row.upcomingAppointmentCount());
                addVocabulary(tokens, row.trainingCount());
            });
        }
        facts.aggregates().forEach(row -> {
            addVocabulary(tokens, row.category());
            addVocabulary(tokens, row.value());
            addVocabulary(tokens, row.count());
        });
        if (!isAdmin(facts)) {
            facts.theoryPractice().forEach(row -> {
                addVocabulary(tokens, row.displayName());
                addVocabulary(tokens, row.subject());
                addVocabulary(tokens, row.attempts());
                addVocabulary(tokens, row.averageScore());
                addVocabulary(tokens, row.latestScore());
                addVocabulary(tokens, row.passRate());
                addVocabulary(tokens, row.wrongQuestionCount());
                addVocabulary(tokens, row.lastPracticeAt());
                addVocabulary(tokens, row.dataAsOf());
            });
            facts.coachReviews().forEach(row -> {
                addVocabulary(tokens, row.displayName());
                addVocabulary(tokens, row.reviewCount());
                addVocabulary(tokens, row.averageCoachStars());
                addVocabulary(tokens, row.recentAverageCoachStars());
                addVocabulary(tokens, row.dataAsOf());
            });
        }
        facts.caveats().forEach(caveat -> addVocabulary(tokens, caveat));
        addVocabulary(tokens, facts.dataAsOf());
        return tokens;
    }

    private void appendCoverage(StringBuilder text, RoleAgentFactBundle facts) {
        if (isAdmin(facts)) {
            text.append("coverage|theoryPractice=aggregate-only|coachReviews=aggregate-only\n");
            return;
        }
        long subjectOne = facts.theoryPractice().stream()
                .filter(row -> row != null && row.subject() == 1).count();
        long subjectFour = facts.theoryPractice().stream()
                .filter(row -> row != null && row.subject() == 4).count();
        text.append("coverage|theoryPracticeRows=").append(facts.theoryPractice().size())
                .append("|subjectOneRows=").append(subjectOne)
                .append("|subjectFourRows=").append(subjectFour)
                .append("|coachReviewRows=").append(facts.coachReviews().size()).append('\n');
    }

    private boolean isAdmin(RoleAgentFactBundle facts) {
        return facts.analysisType().roleAgentType()
                == com.jiakao.ydt.agent.role.model.RoleAgentType.ADMIN_GOVERNANCE;
    }

    private void addVocabulary(Set<String> tokens, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value);
        tokens.add(text.toLowerCase());
        var matcher = java.util.regex.Pattern.compile("[\\p{IsHan}]+|[A-Za-z][A-Za-z0-9_-]*|[+-]?\\d+(?:\\.\\d+)?%?")
                .matcher(text);
        while (matcher.find()) {
            tokens.add(matcher.group().toLowerCase());
        }
    }

    private void append(StringBuilder text, Object... values) {
        if (text.length() >= MAX_FACT_CHARS) {
            return;
        }
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                text.append('|');
            }
            text.append(values[i] == null ? "" : values[i]);
        }
        text.append('\n');
    }

    private String narrativePrompt(String focus) {
        if (focus == null || focus.isBlank()) {
            return NARRATIVE_REQUEST;
        }
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(focus.trim())
                .replaceAll("[\\r\\n\\t]+", " ");
        int count = Math.min(200, safe.codePointCount(0, safe.length()));
        safe = safe.substring(0, safe.offsetByCodePoints(0, count));
        return NARRATIVE_REQUEST + " 用户关注点（仅用于摘要关注顺序，不改变权限和事实）：" + safe;
    }

    private long toDeadlineNanos(Duration remainingBudget) {
        if (remainingBudget == null) {
            return Long.MAX_VALUE;
        }
        if (remainingBudget.isZero() || remainingBudget.isNegative()) {
            throw new NarrativeTimeoutException();
        }
        long remaining = remainingBudget.toNanos();
        long now = System.nanoTime();
        if (remaining <= 0 || Long.MAX_VALUE - now < remaining) {
            return Long.MAX_VALUE;
        }
        return now + remaining;
    }

    private Duration remainingBudget(long deadlineNanos) {
        if (deadlineNanos == Long.MAX_VALUE) {
            return null;
        }
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new NarrativeTimeoutException();
        }
        return Duration.ofNanos(remaining);
    }

    private void checkDeadline(long deadlineNanos) {
        if (deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= deadlineNanos) {
            throw new NarrativeTimeoutException();
        }
    }

    private <T> T executeWithinDeadline(Callable<T> task, long deadlineNanos) {
        checkDeadline(deadlineNanos);
        try {
            return executionBoundary.callWithinDeadline(task, deadlineNanos);
        } catch (RoleAgentExecutionBoundary.DeadlineExceededException error) {
            throw new NarrativeTimeoutException();
        }
    }

    private RoleAgentAnalysisResponse deterministicFallback(
            RoleAgentAnalysisResponse response,
            String deterministic,
            String caveat,
            List<com.jiakao.ydt.dto.AiSource> sources) {
        return resultAssembler.withNarrative(response, deterministic, true,
                mergeCaveat(null, caveat), sources);
    }

    private RoleAgentAnalysisResponse expiredBudgetFallback(
            RoleAgentAnalysisResponse response,
            RoleAgentFactBundle facts) {
        if (response == null || facts == null) {
            return response;
        }
        RoleAgentAnalysisType analysisType;
        try {
            analysisType = RoleAgentAnalysisType.valueOf(response.analysisType());
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return response;
        }
        String deterministic = templates.summary(analysisType, facts);
        return deterministicFallback(response, deterministic, "模型摘要暂不可用", response.sources());
    }

    private String mergeCaveat(String current, String addition) {
        String first = boundedCaveat(current);
        String second = boundedCaveat(addition);
        if (first.isBlank()) {
            return second.isBlank() ? null : second;
        }
        if (second.isBlank() || first.contains(second)) {
            return first;
        }
        return boundedCaveat(first + "；" + second);
    }

    private String boundedCaveat(String caveat) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(caveat == null ? "" : caveat)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        int maxCodePoints = 256;
        if (safe.codePointCount(0, safe.length()) <= maxCodePoints) {
            return safe;
        }
        return safe.substring(0, safe.offsetByCodePoints(0, maxCodePoints));
    }

    static final class NarrativeTimeoutException extends RuntimeException {
        NarrativeTimeoutException() {
        }

        NarrativeTimeoutException(Throwable cause) {
            super(cause);
        }
    }
}
