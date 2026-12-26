package com.jiakao.ydt.examai.service;

import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.RagVectorStore;
import com.jiakao.ydt.service.QuestionQueryService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Dual-engine similar question retriever.
 *
 * <p>Engine 1 (VECTOR): single batch {@link EmbeddingClient#embed(List)} + {@link RagVectorStore#search}
 * with {@link RagProperties#getMinScore()} threshold and a bounded 60-second failure cooldown circuit breaker.
 * Engine 2 (CHAPTER_LEXICAL): deterministic normalized-chapter + question-type + Chinese Bigram Jaccard
 * similarity that runs at zero external cost when vector search is disabled, forbidden (guest), or tripped.</p>
 */
@Service
public class QuestionSimilarityService {

    private static final Logger log = LoggerFactory.getLogger(QuestionSimilarityService.class);

    public static final String SOURCE_VECTOR = "VECTOR";
    public static final String SOURCE_CHAPTER_LEXICAL = "CHAPTER_LEXICAL";

    private static final int MAX_VECTOR_SEEDS = 5;
    private static final Set<String> STOP_WORDS = Set.of(
            "机动车", "驾驶人", "驾驶", "以下", "说法", "正确", "错误", "行为",
            "什么", "哪种", "下列", "关于", "应当", "可以", "不得", "的是",
            "图中", "如图所示", "这种", "情况", "时候", "应该", "需要", "如何"
    );

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final ExamAiProperties examAiProperties;
    private final QuestionQueryService questionQueryService;
    @Nullable
    private final EmbeddingClient embeddingClient;
    @Nullable
    private final RagVectorStore ragVectorStore;
    private final Clock clock;
    private final AtomicLong circuitOpenUntilEpochMs = new AtomicLong(0L);
    private final ExecutorService vectorExecutor;

    @Autowired
    public QuestionSimilarityService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            ExamAiProperties examAiProperties,
            QuestionQueryService questionQueryService,
            ObjectProvider<EmbeddingClient> embeddingClientProvider,
            ObjectProvider<RagVectorStore> ragVectorStoreProvider) {
        this(
                aiRagProperties,
                ragProperties,
                examAiProperties,
                questionQueryService,
                embeddingClientProvider == null ? null : embeddingClientProvider.getIfAvailable(),
                ragVectorStoreProvider == null ? null : ragVectorStoreProvider.getIfAvailable(),
                Clock.systemUTC());
    }

    public QuestionSimilarityService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            ExamAiProperties examAiProperties,
            QuestionQueryService questionQueryService,
            @Nullable EmbeddingClient embeddingClient,
            @Nullable RagVectorStore ragVectorStore,
            Clock clock) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.examAiProperties = Objects.requireNonNull(examAiProperties, "examAiProperties");
        this.questionQueryService = Objects.requireNonNull(questionQueryService, "questionQueryService");
        this.embeddingClient = embeddingClient;
        this.ragVectorStore = ragVectorStore;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.vectorExecutor = new ThreadPoolExecutor(
                2,
                4,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "exam-ai-similarity-vector");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        vectorExecutor.shutdownNow();
    }

    public boolean isVectorAvailable() {
        return aiRagProperties.isEnabled()
                && embeddingClient != null
                && ragVectorStore != null
                && !isVectorCircuitOpen();
    }

    public boolean isVectorCircuitOpen() {
        return clock.millis() < circuitOpenUntilEpochMs.get();
    }

    public void tripVectorCircuit(Throwable reason) {
        long cooldownSec = examAiProperties.boundedVectorCircuitCooldownSeconds();
        long until = clock.millis() + cooldownSec * 1000L;
        circuitOpenUntilEpochMs.accumulateAndGet(until, Math::max);
        log.warn("exam_ai_vector_circuit_opened cooldownSec={} errorType={}",
                cooldownSec, reason == null ? "timeout" : reason.getClass().getSimpleName());
    }

    public List<SimilarMatch> findSimilar(
            Integer subject,
            List<BizQuestion> seeds,
            Set<Long> excludeIds,
            int limit,
            boolean allowVector,
            long timeoutMs) {
        List<BizQuestion> pool = questionQueryService.listBySubject(subject);
        return findSimilar(subject, seeds, excludeIds, limit, allowVector, timeoutMs, pool);
    }

    public List<SimilarMatch> findSimilar(
            Integer subject,
            List<BizQuestion> seeds,
            Set<Long> excludeIds,
            int limit,
            boolean allowVector,
            long timeoutMs,
            List<BizQuestion> candidatePool) {
        if (seeds == null || seeds.isEmpty() || limit <= 0 || candidatePool == null || candidatePool.isEmpty()) {
            return List.of();
        }
        Set<Long> excluded = new HashSet<>();
        if (excludeIds != null) {
            excluded.addAll(excludeIds);
        }
        List<BizQuestion> validSeeds = new ArrayList<>();
        for (BizQuestion seed : seeds) {
            if (seed != null && seed.getId() != null) {
                excluded.add(seed.getId());
                validSeeds.add(seed);
            }
        }
        if (validSeeds.isEmpty()) {
            return List.of();
        }

        Map<Long, BizQuestion> poolById = new LinkedHashMap<>();
        List<BizQuestion> candidates = new ArrayList<>();
        for (BizQuestion q : candidatePool) {
            if (q == null || q.getId() == null) {
                continue;
            }
            if (subject != null && !Objects.equals(subject, q.getSubject())) {
                continue;
            }
            poolById.putIfAbsent(q.getId(), q);
            if (!excluded.contains(q.getId())) {
                candidates.add(q);
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<SimilarMatch> selected = new ArrayList<>(limit);
        Set<Long> pickedIds = new LinkedHashSet<>();

        if (allowVector && timeoutMs > 0 && isVectorAvailable()) {
            List<SimilarMatch> vectorMatches = searchVectorBatch(
                    subject, validSeeds, excluded, poolById, limit, timeoutMs);
            for (SimilarMatch match : vectorMatches) {
                if (pickedIds.add(match.question().getId())) {
                    selected.add(match);
                    if (selected.size() >= limit) {
                        return selected;
                    }
                }
            }
        }

        int remaining = limit - selected.size();
        if (remaining > 0) {
            List<BizQuestion> remainingCandidates = pickedIds.isEmpty()
                    ? candidates
                    : candidates.stream().filter(c -> !pickedIds.contains(c.getId())).toList();
            selected.addAll(searchLexical(validSeeds, remainingCandidates, remaining));
        }
        return selected;
    }

    /**
     * Reuses a pre-computed single-question query vector (shared with document RAG in {@code meta})
     * to avoid duplicate embedding calls.
     */
    public List<SimilarMatch> findSimilarFromPrecomputedVector(
            Integer subject,
            BizQuestion seed,
            List<Float> queryVector,
            Set<Long> excludeIds,
            int limit) {
        if (seed == null || seed.getId() == null || limit <= 0) {
            return List.of();
        }
        List<BizQuestion> pool = questionQueryService.listBySubject(subject);
        if (pool == null || pool.isEmpty()) {
            return List.of();
        }
        Set<Long> excluded = new HashSet<>();
        if (excludeIds != null) {
            excluded.addAll(excludeIds);
        }
        excluded.add(seed.getId());

        Map<Long, BizQuestion> poolById = new LinkedHashMap<>();
        List<BizQuestion> candidates = new ArrayList<>();
        for (BizQuestion q : pool) {
            if (q != null && q.getId() != null && (subject == null || Objects.equals(subject, q.getSubject()))) {
                poolById.putIfAbsent(q.getId(), q);
                if (!excluded.contains(q.getId())) {
                    candidates.add(q);
                }
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<SimilarMatch> selected = new ArrayList<>(limit);
        Set<Long> pickedIds = new LinkedHashSet<>();
        if (queryVector != null && !queryVector.isEmpty() && ragVectorStore != null && !isVectorCircuitOpen()) {
            try {
                int searchLimit = Math.max(limit * 3, 12);
                List<RagSearchHit> hits = ragVectorStore.search(queryVector, subject, searchLimit);
                float minScore = ragProperties.getMinScore();
                if (hits != null) {
                    hits.stream()
                            .filter(Objects::nonNull)
                            .filter(h -> h.questionId() != null && !excluded.contains(h.questionId()))
                            .filter(h -> h.score() >= minScore)
                            .sorted(Comparator.comparingDouble(RagSearchHit::score).reversed())
                            .forEach(hit -> {
                                if (selected.size() >= limit) {
                                    return;
                                }
                                BizQuestion q = poolById.get(hit.questionId());
                                if (q != null && pickedIds.add(q.getId())) {
                                    selected.add(new SimilarMatch(q, hit.score(), SOURCE_VECTOR, seed.getId()));
                                }
                            });
                }
            } catch (RuntimeException ex) {
                tripVectorCircuit(ex);
            }
        }

        int remaining = limit - selected.size();
        if (remaining > 0) {
            List<BizQuestion> remainingCandidates = pickedIds.isEmpty()
                    ? candidates
                    : candidates.stream().filter(c -> !pickedIds.contains(c.getId())).toList();
            selected.addAll(searchLexical(List.of(seed), remainingCandidates, remaining));
        }
        return selected;
    }

    private List<SimilarMatch> searchVectorBatch(
            Integer subject,
            List<BizQuestion> seeds,
            Set<Long> excluded,
            Map<Long, BizQuestion> poolById,
            int limit,
            long timeoutMs) {
        List<BizQuestion> activeSeeds = seeds.size() <= MAX_VECTOR_SEEDS
                ? seeds
                : seeds.subList(0, MAX_VECTOR_SEEDS);
        List<String> seedTexts = activeSeeds.stream()
                .map(this::buildSeedText)
                .toList();

        Future<List<SimilarMatch>> future = null;
        try {
            future = vectorExecutor.submit(() -> executeVectorBatch(
                    subject, activeSeeds, seedTexts, excluded, poolById, limit));
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ex) {
            if (future != null) {
                future.cancel(true);
            }
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            tripVectorCircuit(ex);
            return List.of();
        }
    }

    private List<SimilarMatch> executeVectorBatch(
            Integer subject,
            List<BizQuestion> activeSeeds,
            List<String> seedTexts,
            Set<Long> excluded,
            Map<Long, BizQuestion> poolById,
            int limit) {
        List<List<Float>> vectors = embeddingClient.embed(seedTexts);
        if (vectors == null || vectors.size() != activeSeeds.size()) {
            throw new IllegalStateException("Batch embedding size mismatch");
        }
        int expectedDim = aiRagProperties.getVectorDimension();
        float minScore = ragProperties.getMinScore();
        int searchPerSeed = Math.max(limit * 2, 10);

        Map<Long, SimilarMatch> bestByCandidate = new HashMap<>();
        for (int i = 0; i < activeSeeds.size(); i++) {
            List<Float> vector = vectors.get(i);
            if (vector == null || (expectedDim > 0 && vector.size() != expectedDim)) {
                throw new IllegalStateException("Embedding vector dimension mismatch");
            }
            BizQuestion seed = activeSeeds.get(i);
            List<RagSearchHit> hits = ragVectorStore.search(vector, subject, searchPerSeed);
            if (hits == null) {
                continue;
            }
            for (RagSearchHit hit : hits) {
                if (hit == null || hit.questionId() == null || excluded.contains(hit.questionId())) {
                    continue;
                }
                if (hit.score() < minScore) {
                    continue;
                }
                BizQuestion candidate = poolById.get(hit.questionId());
                if (candidate == null) {
                    continue;
                }
                SimilarMatch current = bestByCandidate.get(candidate.getId());
                if (current == null || hit.score() > current.score()) {
                    bestByCandidate.put(
                            candidate.getId(),
                            new SimilarMatch(candidate, hit.score(), SOURCE_VECTOR, seed.getId()));
                }
            }
        }

        return bestByCandidate.values().stream()
                .sorted(Comparator.comparingDouble(SimilarMatch::score).reversed()
                        .thenComparing(m -> m.question().getId()))
                .limit(limit)
                .toList();
    }

    private List<SimilarMatch> searchLexical(
            List<BizQuestion> seeds,
            List<BizQuestion> candidates,
            int limit) {
        if (candidates.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<SeedProfile> seedProfiles = seeds.stream()
                .map(SeedProfile::from)
                .toList();

        List<SimilarMatch> scored = new ArrayList<>(candidates.size());
        for (BizQuestion candidate : candidates) {
            String candChapter = normalizedChapter(candidate.getChapter());
            Set<String> candBigrams = extractBigrams(candidate);
            double bestScore = -1.0;
            Long bestSeedId = seedProfiles.get(0).id();

            for (SeedProfile sp : seedProfiles) {
                double score = 0.0;
                if (sp.chapter() != null && sp.chapter().equals(candChapter)) {
                    score += 0.45;
                }
                if (sp.qType() != null && Objects.equals(sp.qType(), candidate.getQType())) {
                    score += 0.10;
                }
                score += 0.45 * jaccard(sp.bigrams(), candBigrams);
                if (score > bestScore) {
                    bestScore = score;
                    bestSeedId = sp.id();
                }
            }
            scored.add(new SimilarMatch(candidate, bestScore, SOURCE_CHAPTER_LEXICAL, bestSeedId));
        }

        return scored.stream()
                .sorted(Comparator.comparingDouble(SimilarMatch::score).reversed()
                        .thenComparing(m -> m.question().getId()))
                .limit(limit)
                .toList();
    }

    public String buildSeedText(BizQuestion question) {
        StringBuilder sb = new StringBuilder();
        String chapter = normalizedChapter(question.getChapter());
        if (chapter != null) {
            sb.append(chapter).append(' ');
        }
        if (question.getTitle() != null && !question.getTitle().isBlank()) {
            sb.append(question.getTitle().trim());
        }
        appendOption(sb, question.getOptionA());
        appendOption(sb, question.getOptionB());
        appendOption(sb, question.getOptionC());
        appendOption(sb, question.getOptionD());
        String text = sb.toString().trim();
        int maxChars = Math.min(500, Math.max(100, aiRagProperties.getMaxQueryChars()));
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }

    private static void appendOption(StringBuilder sb, String option) {
        if (option != null && !option.isBlank()) {
            sb.append(' ').append(option.trim());
        }
    }

    private static String normalizedChapter(String raw) {
        String normalized = ChapterNameNormalizer.normalize(raw);
        if (normalized != null) {
            return normalized;
        }
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static Set<String> extractBigrams(BizQuestion q) {
        StringBuilder raw = new StringBuilder();
        if (q.getTitle() != null) {
            raw.append(q.getTitle());
        }
        if (q.getOptionA() != null) {
            raw.append(q.getOptionA());
        }
        if (q.getOptionB() != null) {
            raw.append(q.getOptionB());
        }
        String text = raw.toString();
        for (String stop : STOP_WORDS) {
            text = text.replace(stop, "");
        }
        StringBuilder cjk = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '\u4e00' && ch <= '\u9fff') {
                cjk.append(ch);
            }
        }
        if (cjk.length() < 2) {
            return cjk.length() == 1 ? Set.of(cjk.toString()) : Set.of();
        }
        Set<String> bigrams = new HashSet<>(cjk.length());
        for (int i = 0; i < cjk.length() - 1; i++) {
            bigrams.add(cjk.substring(i, i + 2));
        }
        return bigrams;
    }

    private static double jaccard(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        Set<String> smaller = left.size() <= right.size() ? left : right;
        Set<String> larger = left.size() <= right.size() ? right : left;
        int intersection = 0;
        for (String token : smaller) {
            if (larger.contains(token)) {
                intersection++;
            }
        }
        int union = left.size() + right.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    private record SeedProfile(Long id, String chapter, Integer qType, Set<String> bigrams) {
        static SeedProfile from(BizQuestion q) {
            return new SeedProfile(
                    q.getId(),
                    normalizedChapter(q.getChapter()),
                    q.getQType(),
                    extractBigrams(q));
        }
    }

    public record SimilarMatch(
            BizQuestion question,
            double score,
            String matchSource,
            Long seedQuestionId
    ) {
    }
}
