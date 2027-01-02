package com.jiakao.ydt.examai.service;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.QuestionTutorMetaVO;
import com.jiakao.ydt.examai.dto.QuestionTutorRequest;
import com.jiakao.ydt.examai.dto.SimilarQuestionPreviewVO;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.observability.AiObservabilityMetrics;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.DocumentVectorStore;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single-question streaming AI tutor and bounded 3-turn follow-up orchestrator.
 *
 * <p>Emits 0-LLM {@code meta} first (with optional shared single-embedding RAG evidence + answer-free
 * similar question previews), streams dual-protocol LLM output through {@link StreamingThinkTagFilter}
 * with {@link CountDownLatch} hard timeout and HTTP 400 plain-options retry, and smoothly degrades to
 * deterministic Chinese explanations whenever the model or flag is unavailable.</p>
 */
@Service
public class QuestionTutorService {

    private static final Logger log = LoggerFactory.getLogger(QuestionTutorService.class);

    public static final Duration CANONICAL_STREAM_TIMEOUT = Duration.ofSeconds(45);
    private static final int MAX_FOLLOW_UP_CODE_POINTS = 200;
    private static final int MAX_HISTORY_ITEM_CODE_POINTS = 800;
    private static final int MAX_RAG_EVIDENCE = 2;
    private static final int MAX_SIMILAR_QUESTIONS = 3;
    private static final int MAX_RAG_SNIPPET_CHARS = 180;
    private static final int TUTOR_MAX_TOKENS = 900;
    private static final double TUTOR_TEMPERATURE = 0.3d;
    private static final Pattern ERROR_CODE_PREFIX = Pattern.compile("^([A-Z][A-Z0-9_]{2,64}):\\s*(.+)$");

    private final ExamAiProperties examAiProperties;
    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final QuestionQueryService questionQueryService;
    private final MockExamService mockExamService;
    private final QuestionSimilarityService questionSimilarityService;
    private final QuestionTutorCache tutorCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    @Nullable
    private final EmbeddingClient embeddingClient;
    @Nullable
    private final DocumentVectorStore documentVectorStore;
    private final ExecutorService metaExecutor;
    private final ExecutorService metaDocExecutor;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;
    @Autowired(required = false)
    private AiObservabilityMetrics observabilityMetrics;

    @Autowired
    public QuestionTutorService(
            ExamAiProperties examAiProperties,
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionQueryService questionQueryService,
            MockExamService mockExamService,
            QuestionSimilarityService questionSimilarityService,
            QuestionTutorCache tutorCache,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ObjectProvider<EmbeddingClient> embeddingClientProvider,
            ObjectProvider<DocumentVectorStore> documentVectorStoreProvider) {
        this(
                examAiProperties,
                aiRagProperties,
                ragProperties,
                questionQueryService,
                mockExamService,
                questionSimilarityService,
                tutorCache,
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                embeddingClientProvider == null ? null : embeddingClientProvider.getIfAvailable(),
                documentVectorStoreProvider == null ? null : documentVectorStoreProvider.getIfAvailable());
    }

    public QuestionTutorService(
            ExamAiProperties examAiProperties,
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionQueryService questionQueryService,
            MockExamService mockExamService,
            QuestionSimilarityService questionSimilarityService,
            QuestionTutorCache tutorCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            @Nullable EmbeddingClient embeddingClient,
            @Nullable DocumentVectorStore documentVectorStore) {
        this.examAiProperties = Objects.requireNonNull(examAiProperties, "examAiProperties");
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.questionQueryService = Objects.requireNonNull(questionQueryService, "questionQueryService");
        this.mockExamService = Objects.requireNonNull(mockExamService, "mockExamService");
        this.questionSimilarityService = Objects.requireNonNull(questionSimilarityService, "questionSimilarityService");
        this.tutorCache = Objects.requireNonNull(tutorCache, "tutorCache");
        this.homeChatModelResolver = homeChatModelResolver;
        this.embeddingClient = embeddingClient;
        this.documentVectorStore = documentVectorStore;
        this.metaExecutor = new ThreadPoolExecutor(
                2,
                6,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "exam-ai-tutor-meta");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
        this.metaDocExecutor = new ThreadPoolExecutor(
                2,
                4,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "exam-ai-tutor-meta-doc");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        metaExecutor.shutdownNow();
        metaDocExecutor.shutdownNow();
    }

    /**
     * Synchronously validates request shape, follow-up limits, anti-cheat rules, and question existence.
     * Controllers call this before launching async streaming so validation failures never return HTTP 406.
     */
    public PreparedTutorContext validateAndPrepare(
            SecurityUser user,
            boolean publicEndpoint,
            QuestionTutorRequest req) {
        if (req == null) {
            throw new BusinessException(400, "EXAM_TUTOR_INVALID_REQUEST: 讲题请求不能为空");
        }
        if (req.getQuestionId() == null) {
            throw new BusinessException(400, "EXAM_TUTOR_INVALID_REQUEST: 题目编号不能为空");
        }
        if (req.getSourceContext() == null || req.getSourceContext().isBlank()) {
            throw new BusinessException(400, "EXAM_TUTOR_INVALID_REQUEST: 讲题场景不能为空");
        }

        int maxTurns = examAiProperties.boundedMaxFollowUpTurns();
        boolean isFollowUp = req.getFollowUpQuestion() != null && !req.getFollowUpQuestion().isBlank();
        if (isFollowUp) {
            String trimmedFollowUp = req.getFollowUpQuestion().trim();
            if (trimmedFollowUp.codePointCount(0, trimmedFollowUp.length()) > MAX_FOLLOW_UP_CODE_POINTS) {
                throw new BusinessException(400,
                        "EXAM_TUTOR_INPUT_TOO_LONG: 追问内容不能超过 " + MAX_FOLLOW_UP_CODE_POINTS + " 字");
            }
        }

        List<QuestionTutorRequest.HistoryMessage> history = req.getHistory();
        int priorUserTurns = 0;
        if (history != null) {
            if (history.size() > maxTurns * 2) {
                throw new BusinessException(400,
                        "EXAM_TUTOR_TURN_LIMIT: 本题追问已达上限（最多 " + maxTurns + " 轮）");
            }
            for (QuestionTutorRequest.HistoryMessage item : history) {
                if (item == null) {
                    continue;
                }
                if (item.getContent() != null
                        && item.getContent().codePointCount(0, item.getContent().length()) > MAX_HISTORY_ITEM_CODE_POINTS) {
                    throw new BusinessException(400,
                            "EXAM_TUTOR_INPUT_TOO_LONG: 历史追问单条不能超过 " + MAX_HISTORY_ITEM_CODE_POINTS + " 字");
                }
                if ("user".equalsIgnoreCase(item.getRole())) {
                    priorUserTurns++;
                }
            }
        }
        if (isFollowUp && priorUserTurns >= maxTurns) {
            throw new BusinessException(400,
                    "EXAM_TUTOR_TURN_LIMIT: 本题追问已达上限（最多 " + maxTurns + " 轮）");
        }

        mockExamService.validateTutorAccess(
                user, publicEndpoint, req.getSourceContext(),
                req.getSessionId(), req.getExamId(), req.getQuestionId());

        Map<Long, BizQuestion> map = questionQueryService.mapByIds(List.of(req.getQuestionId()));
        BizQuestion question = QuestionQueryService.questionById(map, req.getQuestionId());
        if (question == null) {
            throw new BusinessException(400, "EXAM_QUESTION_NOT_FOUND: 题目不存在");
        }

        String normalizedUserAnswer = normalizeAnswerDisplay(req.getUserAnswer());
        String normalizedCorrectAnswer = normalizeAnswerDisplay(question.getAnswer());
        boolean isCorrect = !normalizedUserAnswer.isEmpty() && normalizedUserAnswer.equals(normalizedCorrectAnswer);
        int remainingFollowUps = isFollowUp ? Math.max(0, maxTurns - priorUserTurns - 1) : maxTurns;

        return new PreparedTutorContext(
                question,
                normalizedUserAnswer,
                normalizedCorrectAnswer,
                isCorrect,
                isFollowUp,
                remainingFollowUps,
                publicEndpoint,
                user == null ? null : user.getId(),
                user == null ? (publicEndpoint ? "GUEST" : "STUDENT") : user.getRoleCode(),
                user == null ? null : user.getSchoolId());
    }

    /**
     * Convenience entry point that validates first and emits {@code event: error} on any
     * {@link BusinessException} instead of letting an exception escape.
     */
    public void streamTutor(
            SecurityUser user,
            boolean publicEndpoint,
            QuestionTutorRequest req,
            Consumer<SseFrame> sink,
            AtomicBoolean cancelled) {
        PreparedTutorContext ctx;
        try {
            ctx = validateAndPrepare(user, publicEndpoint, req);
        } catch (BusinessException ex) {
            sink.accept(new SseFrame("error", buildErrorPayload(ex)));
            return;
        }
        streamPrepared(ctx, req, sink, cancelled);
    }

    public void streamPrepared(
            PreparedTutorContext ctx,
            QuestionTutorRequest req,
            Consumer<SseFrame> sink,
            AtomicBoolean cancelled) {
        BizQuestion question = ctx.question();
        Optional<String> cached = (!ctx.isFollowUp() && !req.isRefresh())
                ? tutorCache.get(question.getId(), ctx.normalizedUserAnswer())
                : Optional.empty();

        // Single-question meta: skip remote embedding on guest, follow-up turns, or cache hit
        boolean allowVectorMeta = !ctx.publicEndpoint() && !ctx.isFollowUp() && cached.isEmpty();
        MetaLookupResult metaLookup = ctx.isFollowUp()
                ? new MetaLookupResult(List.of(), List.of())
                : buildMetaEvidence(question, allowVectorMeta);

        QuestionTutorMetaVO meta = new QuestionTutorMetaVO(
                question.getId(),
                question.getSubject(),
                displayChapter(question.getChapter()),
                ctx.normalizedCorrectAnswer(),
                ctx.normalizedUserAnswer(),
                ctx.isCorrect(),
                cached.isPresent(),
                metaLookup.ragEvidence(),
                metaLookup.similarQuestions(),
                ctx.remainingFollowUps());

        if (isCancelled(cancelled)) {
            return;
        }
        sink.accept(new SseFrame("meta", meta));

        if (cached.isPresent()) {
            if (!isCancelled(cancelled)) {
                sink.accept(new SseFrame("delta", Map.of("content", cached.get())));
                sink.accept(new SseFrame("done", donePayload(true, false, ctx.remainingFollowUps())));
            }
            return;
        }

        if (!examAiProperties.isEnabled() || homeChatModelResolver == null) {
            emitFallback(ctx, metaLookup.ragEvidence(), sink, cancelled);
            return;
        }

        if (finopsBudgetGuard != null) {
            String roleCode = ctx.roleCode() != null ? ctx.roleCode() : (ctx.publicEndpoint() ? "GUEST" : "STUDENT");
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.EXAM_TUTOR,
                    roleCode,
                    ctx.userId(),
                    ctx.schoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                emitFallback(ctx, metaLookup.ragEvidence(), sink, cancelled);
                return;
            }
        }

        HomeChatModelResolver.ResolvedHomeChatClient client;
        try {
            client = homeChatModelResolver.resolveChatModel(CANONICAL_STREAM_TIMEOUT);
        } catch (RuntimeException ex) {
            log.warn("exam_tutor_model_resolve_failed questionId={} errorType={}",
                    question.getId(), ex.getClass().getSimpleName());
            emitFallback(ctx, metaLookup.ragEvidence(), sink, cancelled);
            return;
        }

        ResolvedAgentModelConfig baseConfig = client.config();
        ResolvedAgentModelConfig effectiveConfig = finopsModelTierRouter != null
                ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.EXAM_TUTOR)
                : baseConfig;
        boolean routedByTiering = effectiveConfig != null && baseConfig != null
                && !Objects.equals(effectiveConfig.modelName(), baseConfig.modelName());
        ChatModel effectiveChatModel = (routedByTiering && finopsClientCache != null)
                ? finopsClientCache.getOrCreate(effectiveConfig, CANONICAL_STREAM_TIMEOUT)
                : client.chatModel();

        List<Message> messages = ctx.isFollowUp()
                ? buildFollowUpMessages(ctx, req)
                : buildFirstRoundMessages(ctx, metaLookup.ragEvidence());

        long streamStartNanos = System.nanoTime();
        long deadlineNanos = streamStartNanos
                + TimeUnit.MILLISECONDS.toNanos(examAiProperties.boundedStreamTimeoutMs());
        ChatOptions primaryOptions = buildStreamOptions(effectiveConfig, false);
        Prompt activePrompt = new Prompt(messages, primaryOptions);
        AtomicBoolean ttftRecorded = new AtomicBoolean(false);

        StreamAttemptResult attempt = consumeStreamOnce(
                effectiveChatModel, activePrompt, deadlineNanos, sink, cancelled,
                streamStartNanos, effectiveConfig.modelName(), ttftRecorded);

        // Retry once with plain options if provider returned HTTP 400 before emitting any delta
        if (!isCancelled(cancelled)
                && attempt.error() != null
                && attempt.emittedText().isEmpty()
                && FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(attempt.error())
                && System.nanoTime() < deadlineNanos) {
            log.warn("exam_tutor_http400_retry_plain model={} errorType={}",
                    effectiveConfig.modelName(), attempt.error().getClass().getSimpleName());
            ChatOptions plainOptions = buildStreamOptions(effectiveConfig, true);
            activePrompt = new Prompt(messages, plainOptions);
            attempt = consumeStreamOnce(
                    effectiveChatModel, activePrompt, deadlineNanos, sink, cancelled,
                    streamStartNanos, effectiveConfig.modelName(), ttftRecorded);
        }

        if (isCancelled(cancelled)) {
            return;
        }

        String emitted = attempt.emittedText().trim();
        if (finopsUsageService != null && (!emitted.isEmpty() || attempt.usage() != null)) {
            String roleCode = ctx.roleCode() != null ? ctx.roleCode() : (ctx.publicEndpoint() ? "GUEST" : "STUDENT");
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - streamStartNanos));
            finopsUsageService.recordStreamCall(
                    roleCode,
                    ctx.userId(),
                    ctx.schoolId(),
                    FinopsFeatureCode.EXAM_TUTOR,
                    null,
                    effectiveConfig,
                    baseConfig,
                    FinopsTierLevel.STANDARD.name(),
                    activePrompt,
                    attempt.usage(),
                    emitted,
                    durationMs);
        }
        if (emitted.isEmpty()) {
            if (attempt.error() != null || attempt.timedOut()) {
                log.warn("exam_tutor_stream_fallback questionId={} timedOut={} errorType={}",
                        question.getId(), attempt.timedOut(),
                        attempt.error() == null ? "timeout" : attempt.error().getClass().getSimpleName());
            }
            emitFallback(ctx, metaLookup.ragEvidence(), sink, cancelled);
            return;
        }

        if (attempt.error() != null || attempt.timedOut()) {
            log.warn("exam_tutor_stream_partial questionId={} timedOut={} errorType={}",
                    question.getId(), attempt.timedOut(),
                    attempt.error() == null ? "timeout" : attempt.error().getClass().getSimpleName());
            sink.accept(new SseFrame("done", donePayload(false, true, ctx.remainingFollowUps())));
            return;
        }

        if (!ctx.isFollowUp()) {
            tutorCache.put(question.getId(), ctx.normalizedUserAnswer(), emitted);
        }
        sink.accept(new SseFrame("done", donePayload(false, false, ctx.remainingFollowUps())));
    }

    private StreamAttemptResult consumeStreamOnce(
            ChatModel chatModel,
            Prompt prompt,
            long deadlineNanos,
            Consumer<SseFrame> sink,
            AtomicBoolean cancelled,
            long streamStartNanos,
            String modelName,
            AtomicBoolean ttftRecorded) {
        StreamingThinkTagFilter thinkFilter = new StreamingThinkTagFilter();
        StringBuilder emitted = new StringBuilder();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        AtomicReference<Usage> lastUsageRef = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Object lock = new Object();
        AtomicBoolean closed = new AtomicBoolean(false);

        Flux<ChatResponse> flux;
        try {
            flux = chatModel.stream(prompt);
        } catch (RuntimeException ex) {
            return new StreamAttemptResult("", ex, false, null);
        }
        if (flux == null) {
            return new StreamAttemptResult("", new IllegalStateException("empty stream"), false, null);
        }

        AtomicReference<Disposable> subRef = new AtomicReference<>();
        Disposable sub = flux.subscribe(
                chunk -> {
                    if (isCancelled(cancelled)) {
                        Disposable d = subRef.get();
                        if (d != null) {
                            d.dispose();
                        }
                        latch.countDown();
                        return;
                    }
                    if (chunk != null && chunk.getMetadata() != null) {
                        Usage u = chunk.getMetadata().getUsage();
                        if (u != null && !(u instanceof EmptyUsage)) {
                            Integer p = u.getPromptTokens();
                            Integer c = u.getCompletionTokens();
                            if ((p != null && p > 0) || (c != null && c > 0)) {
                                lastUsageRef.set(u);
                            }
                        }
                    }
                    String text = extractChunkText(chunk);
                    if (text == null || text.isEmpty()) {
                        return;
                    }
                    synchronized (lock) {
                        if (closed.get()) {
                            return;
                        }
                        String filtered = thinkFilter.accept(text);
                        if (!filtered.isEmpty()) {
                            String safe = sanitizeChunk(filtered);
                            if (!safe.isEmpty()) {
                                if (observabilityMetrics != null && ttftRecorded.compareAndSet(false, true)) {
                                    long ttftMs = TimeUnit.NANOSECONDS.toMillis(
                                            Math.max(0L, System.nanoTime() - streamStartNanos));
                                    observabilityMetrics.recordLlmTtft("EXAM_TUTOR", modelName, ttftMs);
                                }
                                emitted.append(safe);
                                sink.accept(new SseFrame("delta", Map.of("content", safe)));
                            }
                        }
                    }
                },
                err -> {
                    errorRef.set(err);
                    latch.countDown();
                },
                latch::countDown);
        subRef.set(sub);

        boolean timedOut = false;
        try {
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            boolean completed = latch.await(remainingMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                timedOut = true;
                sub.dispose();
            }
        } catch (InterruptedException ex) {
            sub.dispose();
            Thread.currentThread().interrupt();
            errorRef.compareAndSet(null, ex);
        }

        synchronized (lock) {
            closed.set(true);
            if (!timedOut && errorRef.get() == null && !isCancelled(cancelled)) {
                String tail = thinkFilter.flush();
                if (!tail.isEmpty()) {
                    String safeTail = sanitizeChunk(tail);
                    if (!safeTail.isEmpty()) {
                        emitted.append(safeTail);
                        sink.accept(new SseFrame("delta", Map.of("content", safeTail)));
                    }
                }
            }
        }

        return new StreamAttemptResult(emitted.toString(), errorRef.get(), timedOut, lastUsageRef.get());
    }

    private MetaLookupResult buildMetaEvidence(BizQuestion question, boolean allowVector) {
        if (allowVector
                && aiRagProperties.isEnabled()
                && embeddingClient != null
                && !questionSimilarityService.isVectorCircuitOpen()) {
            long timeoutMs = examAiProperties.boundedMetaRagTimeoutMs();
            long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            Future<MetaLookupResult> future = null;
            try {
                future = metaExecutor.submit(TraceMdcSupport.wrapCallable(
                        () -> executeSharedVectorMetaLookup(question, deadlineNanos)));
                return future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (Throwable ex) {
                if (future != null) {
                    future.cancel(true);
                }
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                questionSimilarityService.tripVectorCircuit(ex);
            }
        }

        List<SimilarQuestionPreviewVO> lexicalSimilar = questionSimilarityService
                .findSimilar(question.getSubject(), List.of(question), Set.of(question.getId()),
                        MAX_SIMILAR_QUESTIONS, false, 0L)
                .stream()
                .map(SimilarQuestionPreviewVO::from)
                .toList();
        return new MetaLookupResult(List.of(), lexicalSimilar);
    }

    private MetaLookupResult executeSharedVectorMetaLookup(BizQuestion question, long deadlineNanos) throws Exception {
        String queryText = questionSimilarityService.buildSeedText(question);
        List<Float> queryVector = embeddingClient.embedQuery(queryText);
        int expectedDim = aiRagProperties.getVectorDimension();
        if (queryVector == null || (expectedDim > 0 && queryVector.size() != expectedDim)) {
            throw new IllegalStateException("Meta query vector dimension mismatch");
        }

        Future<List<QuestionTutorMetaVO.RagEvidenceItem>> docFuture = null;
        try {
            if (documentVectorStore != null) {
                try {
                    docFuture = metaDocExecutor.submit(TraceMdcSupport.wrapCallable(
                            () -> searchDocumentEvidence(queryVector, question.getSubject())));
                } catch (RuntimeException rejected) {
                    log.debug("exam_tutor_doc_evidence_rejected errorType={}", rejected.getClass().getSimpleName());
                }
            }

            List<SimilarQuestionPreviewVO> similar = questionSimilarityService
                    .findSimilarFromPrecomputedVector(
                            question.getSubject(), question, queryVector,
                            Set.of(question.getId()), MAX_SIMILAR_QUESTIONS)
                    .stream()
                    .map(SimilarQuestionPreviewVO::from)
                    .toList();

            List<QuestionTutorMetaVO.RagEvidenceItem> evidence = List.of();
            if (docFuture != null) {
                long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
                try {
                    evidence = docFuture.get(remainingMs, TimeUnit.MILLISECONDS);
                } catch (Throwable ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    log.debug("exam_tutor_doc_evidence_skipped errorType={}", ex.getClass().getSimpleName());
                }
            }
            return new MetaLookupResult(evidence, similar);
        } finally {
            if (docFuture != null) {
                docFuture.cancel(true);
            }
        }
    }

    private List<QuestionTutorMetaVO.RagEvidenceItem> searchDocumentEvidence(
            List<Float> queryVector, Integer subject) {
        if (documentVectorStore == null) {
            return List.of();
        }
        List<RagSearchHit> hits = documentVectorStore.search(queryVector, subject, null, MAX_RAG_EVIDENCE * 2);
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        float minScore = ragProperties.getMinScore();
        return hits.stream()
                .filter(Objects::nonNull)
                .filter(h -> h.score() >= minScore)
                .filter(h -> h.subject() == null || Integer.valueOf(0).equals(h.subject())
                        || Objects.equals(subject, h.subject()))
                .sorted(Comparator.comparingDouble(RagSearchHit::score).reversed())
                .limit(MAX_RAG_EVIDENCE)
                .map(h -> new QuestionTutorMetaVO.RagEvidenceItem(
                        h.title() != null && !h.title().isBlank() ? h.title().trim() : "交规知识文档",
                        truncateSnippet(h.content(), MAX_RAG_SNIPPET_CHARS),
                        "DOCUMENT"))
                .toList();
    }

    private ChatOptions buildStreamOptions(ResolvedAgentModelConfig config, boolean plainFallback) {
        AgentModelProvider provider = config.provider() == null
                ? AgentModelProvider.DASHSCOPE_NATIVE
                : config.provider();
        String modelName = config.modelName() == null ? "" : config.modelName().trim();
        boolean reasoning = FactGroundedAuthorOptions.isReasoningModel(modelName);
        boolean dashScopeCompatible = provider == AgentModelProvider.OPENAI_COMPATIBLE
                && config.baseUrl() != null
                && config.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");

        if (provider == AgentModelProvider.DASHSCOPE_NATIVE) {
            DashScopeChatOptions options = new DashScopeChatOptions();
            if (!modelName.isEmpty()) {
                options.setModel(modelName);
            }
            options.setIncrementalOutput(Boolean.TRUE);
            if (!plainFallback) {
                if (reasoning) {
                    options.setMaxTokens(FactGroundedAuthorOptions.REASONING_MAX_TOKENS);
                } else {
                    options.setEnableThinking(Boolean.FALSE);
                    options.setTemperature(TUTOR_TEMPERATURE);
                    options.setMaxTokens(TUTOR_MAX_TOKENS);
                }
            }
            return options;
        }

        OpenAiChatOptions options = new OpenAiChatOptions();
        if (!modelName.isEmpty()) {
            options.setModel(modelName);
        }
        if (!plainFallback) {
            if (reasoning) {
                options.setMaxTokens(FactGroundedAuthorOptions.REASONING_MAX_TOKENS);
            } else {
                options.setTemperature(TUTOR_TEMPERATURE);
                options.setMaxTokens(TUTOR_MAX_TOKENS);
                if (dashScopeCompatible) {
                    Map<String, Object> extra = new LinkedHashMap<>();
                    extra.put("enable_thinking", false);
                    options.setExtraBody(extra);
                }
            }
        }
        return options;
    }

    private List<Message> buildFirstRoundMessages(
            PreparedTutorContext ctx,
            List<QuestionTutorMetaVO.RagEvidenceItem> ragEvidence) {
        BizQuestion q = ctx.question();
        String firstHeading = (!ctx.isCorrect() && !ctx.normalizedUserAnswer().isEmpty())
                ? "**错因纠偏**"
                : "**核心考点**";

        String systemPrompt = "你是「驾考直通车」专属 AI 理论讲题老师。请用通俗、精准、直接的中文讲解这道驾考题，总字数严格控制在 500 字以内。\n"
                + "必须严格按以下 3 节 Markdown 输出：\n"
                + "1. " + firstHeading + "：直接对比正确答案与学员所选干扰项（若未作答或答对则直击核心交规依据）；\n"
                + "2. **速记口诀**：给出一句不超过 36 字、朗朗上口的记忆口诀；\n"
                + "3. **易混对比**：给出 1–2 条考试中最容易混淆的相近情形对比。\n"
                + "严禁输出任何英文内部字段名、数据库表名或 <think> 思考过程。";

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("科目：").append(Integer.valueOf(4).equals(q.getSubject()) ? "科目四" : "科目一")
                .append(" | 题型：").append(qTypeLabel(q.getQType()))
                .append(" | 章节：").append(displayChapter(q.getChapter())).append("\n");
        userPrompt.append("题干：").append(safeText(q.getTitle())).append("\n");
        appendOptionLine(userPrompt, "A", q.getOptionA());
        appendOptionLine(userPrompt, "B", q.getOptionB());
        appendOptionLine(userPrompt, "C", q.getOptionC());
        appendOptionLine(userPrompt, "D", q.getOptionD());
        userPrompt.append("正确答案：").append(ctx.normalizedCorrectAnswer())
                .append(optionTextSummary(q, ctx.normalizedCorrectAnswer())).append("\n");
        if (!ctx.normalizedUserAnswer().isEmpty()) {
            userPrompt.append("学员作答：").append(ctx.normalizedUserAnswer())
                    .append(optionTextSummary(q, ctx.normalizedUserAnswer()))
                    .append(ctx.isCorrect() ? "（答对）" : "（答错）").append("\n");
        }
        if (q.getAnalysis() != null && !q.getAnalysis().isBlank()) {
            userPrompt.append("题库原解析：").append(q.getAnalysis().trim()).append("\n");
        }
        boolean hasImage = q.getImageUrl() != null && !q.getImageUrl().isBlank();
        if (hasImage) {
            userPrompt.append("注意：本题附带图片，请仅围绕题干文字、选项与原解析讲解，切勿臆测图片中未给出的细节。\n");
        } else if (isImageDependentStem(q.getTitle())) {
            userPrompt.append("重要约束：本题属于看图/标志题，但当前题库配图暂缺！请先在开头温和说明「本题原配图暂缺」，然后仅依据题干文字、选项与原解析讲解核心交规考点，严禁臆测或虚构图片中的限速值、道路标线、标志颜色或车辆位置。\n");
        }
        if (ragEvidence != null && !ragEvidence.isEmpty()) {
            userPrompt.append("参考交规条文：\n");
            for (QuestionTutorMetaVO.RagEvidenceItem item : ragEvidence) {
                userPrompt.append("- ").append(item.title()).append("：").append(item.snippet()).append("\n");
            }
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt.toString()));
    }

    private List<Message> buildFollowUpMessages(PreparedTutorContext ctx, QuestionTutorRequest req) {
        BizQuestion q = ctx.question();
        String systemPrompt = "你是「驾考直通车」AI 理论讲题老师。请严格围绕当前这道驾考题回答学员的追问，回答控制在 150 字以内，简明实用、不跑题。若题目配图暂缺，严禁臆测图片中的具体画面细节。";

        StringBuilder context = new StringBuilder();
        context.append("当前题目（").append(displayChapter(q.getChapter())).append("）：")
                .append(safeText(q.getTitle())).append("\n");
        appendOptionLine(context, "A", q.getOptionA());
        appendOptionLine(context, "B", q.getOptionB());
        appendOptionLine(context, "C", q.getOptionC());
        appendOptionLine(context, "D", q.getOptionD());
        context.append("正确答案：").append(ctx.normalizedCorrectAnswer())
                .append(optionTextSummary(q, ctx.normalizedCorrectAnswer())).append("\n");
        if (q.getAnalysis() != null && !q.getAnalysis().isBlank()) {
            context.append("原解析：").append(q.getAnalysis().trim()).append("\n");
        }
        if ((q.getImageUrl() == null || q.getImageUrl().isBlank()) && isImageDependentStem(q.getTitle())) {
            context.append("注意：本题题库配图暂缺，请勿虚构图片内容，仅结合文字考点和原解析回答。\n");
        }

        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemPrompt));
        messages.add(new UserMessage(context.toString()));

        if (req.getHistory() != null) {
            for (QuestionTutorRequest.HistoryMessage item : req.getHistory()) {
                if (item == null || item.getContent() == null || item.getContent().isBlank()) {
                    continue;
                }
                String clean = RoleAgentSensitiveDataPolicy.redactModelText(item.getContent().trim());
                if ("assistant".equalsIgnoreCase(item.getRole())) {
                    messages.add(new AssistantMessage(clean));
                } else if ("user".equalsIgnoreCase(item.getRole())) {
                    messages.add(new UserMessage(clean));
                }
            }
        }

        String sanitizedFollowUp = RoleAgentSensitiveDataPolicy.redactModelText(req.getFollowUpQuestion().trim());
        messages.add(new UserMessage(sanitizedFollowUp));
        return messages;
    }

    private void emitFallback(
            PreparedTutorContext ctx,
            List<QuestionTutorMetaVO.RagEvidenceItem> ragEvidence,
            Consumer<SseFrame> sink,
            AtomicBoolean cancelled) {
        if (isCancelled(cancelled)) {
            return;
        }
        String fallback = buildDeterministicFallback(ctx, ragEvidence);
        sink.accept(new SseFrame("delta", Map.of("content", fallback)));
        sink.accept(new SseFrame("done", donePayload(false, true, ctx.remainingFollowUps())));
    }

    private String buildDeterministicFallback(
            PreparedTutorContext ctx,
            List<QuestionTutorMetaVO.RagEvidenceItem> ragEvidence) {
        BizQuestion q = ctx.question();
        String chapter = displayChapter(q.getChapter());
        StringBuilder sb = new StringBuilder();
        if (!ctx.isCorrect() && !ctx.normalizedUserAnswer().isEmpty()) {
            sb.append("**错因纠偏**\n");
            sb.append("本题正确答案是 **").append(ctx.normalizedCorrectAnswer()).append("**")
                    .append(optionTextSummary(q, ctx.normalizedCorrectAnswer()))
                    .append("，你选择了 **").append(ctx.normalizedUserAnswer()).append("**")
                    .append(optionTextSummary(q, ctx.normalizedUserAnswer())).append("。\n");
        } else {
            sb.append("**核心考点**\n");
            sb.append("本题正确答案是 **").append(ctx.normalizedCorrectAnswer()).append("**")
                    .append(optionTextSummary(q, ctx.normalizedCorrectAnswer())).append("。\n");
        }

        if (q.getAnalysis() != null && !q.getAnalysis().isBlank()) {
            sb.append("原解析：").append(q.getAnalysis().trim()).append("\n\n");
        } else {
            sb.append("本题属于「").append(chapter).append("」高频考点，请结合题干关键词核对正确答案。\n\n");
        }

        sb.append("**速记口诀**\n");
        sb.append("牢记「").append(chapter).append("」核心规则，审题先找限定条件再选答案。\n\n");

        sb.append("**易混对比**\n");
        if (ragEvidence != null && !ragEvidence.isEmpty()) {
            sb.append("- 法规依据（").append(ragEvidence.get(0).title()).append("）：")
                    .append(ragEvidence.get(0).snippet());
        } else {
            sb.append("- 建议结合上方「同类相似题」对比同章节相近题干，避免因关键词差异再次误选。");
        }
        return sb.toString();
    }

    public static Map<String, Object> buildErrorPayload(BusinessException ex) {
        int code = ex == null ? 400 : ex.getCode();
        String raw = ex == null || ex.getMessage() == null ? "请求参数无效" : ex.getMessage().trim();
        String errorCode;
        String message;
        Matcher matcher = ERROR_CODE_PREFIX.matcher(raw);
        if (matcher.matches()) {
            errorCode = matcher.group(1);
            message = matcher.group(2).trim();
        } else {
            errorCode = code == 429 ? "RATE_LIMITED" : (code == 403 ? "FORBIDDEN" : "BAD_REQUEST");
            message = raw;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code);
        payload.put("errorCode", errorCode);
        payload.put("message", message);
        return payload;
    }

    private static Map<String, Object> donePayload(boolean cached, boolean degraded, int remainingFollowUps) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("cached", cached);
        payload.put("degraded", degraded);
        payload.put("remainingFollowUps", remainingFollowUps);
        return payload;
    }

    private static String extractChunkText(ChatResponse chunk) {
        if (chunk == null || chunk.getResult() == null || chunk.getResult().getOutput() == null) {
            return null;
        }
        return chunk.getResult().getOutput().getText();
    }

    private static String sanitizeChunk(String chunk) {
        return RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(chunk));
    }

    private static String normalizeAnswerDisplay(String raw) {
        String field = QuestionTutorCache.normalizeAnswerField(raw);
        return "NONE".equals(field) ? "" : field;
    }

    private static String displayChapter(String raw) {
        String normalized = ChapterNameNormalizer.normalize(raw);
        if (normalized != null) {
            return normalized;
        }
        return raw == null || raw.isBlank() ? "综合考点" : raw.trim();
    }

    private static String qTypeLabel(Integer qType) {
        if (Integer.valueOf(1).equals(qType)) {
            return "单选题";
        }
        if (Integer.valueOf(2).equals(qType)) {
            return "判断题";
        }
        if (Integer.valueOf(3).equals(qType)) {
            return "多选题";
        }
        return "理论题";
    }

    private static void appendOptionLine(StringBuilder sb, String letter, String text) {
        if (text != null && !text.isBlank()) {
            sb.append(letter).append(". ").append(text.trim()).append("\n");
        }
    }

    private static String optionTextSummary(BizQuestion q, String answerLetters) {
        if (answerLetters == null || answerLetters.isBlank()) {
            return "";
        }
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < answerLetters.length(); i++) {
            char ch = answerLetters.charAt(i);
            String opt = switch (ch) {
                case 'A' -> q.getOptionA();
                case 'B' -> q.getOptionB();
                case 'C' -> q.getOptionC();
                case 'D' -> q.getOptionD();
                default -> null;
            };
            if (opt != null && !opt.isBlank()) {
                texts.add(opt.trim());
            }
        }
        return texts.isEmpty() ? "" : "（" + String.join("；", texts) + "）";
    }

    private static String truncateSnippet(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = raw.replaceAll("\\s+", " ").trim();
        return clean.length() <= maxChars ? clean : clean.substring(0, maxChars) + "…";
    }

    private static final java.util.regex.Pattern IMAGE_DEPENDENT_STEM_PATTERN =
            java.util.regex.Pattern.compile("如图|图中|下图|上图|图中所示|图示|这种(?:情况|情形|路段|路口|现象|标志|标线)|这条|这辆|这个(?:标志|标线|仪表|指示灯|图标|手势)|(?:上方|下方|前方|右侧|左侧|路侧|路边|路口|隧道|地面|路面)的?(?:标志|标线|标记)|哪种(?:标志|标线|灯光|手势)|交警手势|仪表板.*(?:亮|指示灯)|指示灯(?:亮|表示)");

    private static boolean isImageDependentStem(String title) {
        return title != null && IMAGE_DEPENDENT_STEM_PATTERN.matcher(title).find();
    }

    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static boolean isCancelled(AtomicBoolean cancelled) {
        return cancelled != null && cancelled.get();
    }

    public record SseFrame(String event, Object data) {
    }

    public record PreparedTutorContext(
            BizQuestion question,
            String normalizedUserAnswer,
            String normalizedCorrectAnswer,
            boolean isCorrect,
            boolean isFollowUp,
            int remainingFollowUps,
            boolean publicEndpoint,
            @Nullable Long userId,
            @Nullable String roleCode,
            @Nullable Long schoolId
    ) {
        public PreparedTutorContext(
                BizQuestion question,
                String normalizedUserAnswer,
                String normalizedCorrectAnswer,
                boolean isCorrect,
                boolean isFollowUp,
                int remainingFollowUps,
                boolean publicEndpoint) {
            this(question, normalizedUserAnswer, normalizedCorrectAnswer, isCorrect,
                    isFollowUp, remainingFollowUps, publicEndpoint, null, null, null);
        }
    }

    private record MetaLookupResult(
            List<QuestionTutorMetaVO.RagEvidenceItem> ragEvidence,
            List<SimilarQuestionPreviewVO> similarQuestions
    ) {
    }

    private record StreamAttemptResult(
            String emittedText,
            Throwable error,
            boolean timedOut,
            @Nullable Usage usage
    ) {
    }
}
