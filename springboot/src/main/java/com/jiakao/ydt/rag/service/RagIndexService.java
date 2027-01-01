package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.dto.RagDocumentStats;
import com.jiakao.ydt.rag.dto.RagEmbeddingInfo;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.dto.RagIndexRequest;
import com.jiakao.ydt.rag.dto.RagIndexResponse;
import com.jiakao.ydt.rag.dto.RagQuestionStats;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.VectorRecord;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Orchestrates deterministic question documents, SHA-256 incremental diffing,
 * per-item fault isolation, bounded async execution, and live operational status.
 */
@Service
public class RagIndexService {

    private static final Logger log = LoggerFactory.getLogger(RagIndexService.class);

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final QuestionKnowledgeSource questionSource;
    private final QuestionKnowledgeDocumentBuilder documentBuilder;
    private final EmbeddingClient embeddingClient;
    private final RagVectorStore vectorStore;
    private final RagIndexStateStore stateStore;
    private final QuestionIndexMapStore mapStore;
    private final Supplier<RagDocumentStats> documentStatsSupplier;
    private final Supplier<RagEmbeddingInfo> embeddingInfoSupplier;
    private final ExecutorService indexExecutor;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile IndexRun lastRun;

    @Autowired
    public RagIndexService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionKnowledgeSource questionSource,
            QuestionKnowledgeDocumentBuilder documentBuilder,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore,
            RagIndexStateStore stateStore,
            ObjectProvider<QuestionIndexMapStore> mapStoreProvider,
            ObjectProvider<RagDocumentStatsProvider> docStatsProvider,
            ObjectProvider<RagEmbeddingInfoProvider> embeddingInfoProvider) {
        this(
                aiRagProperties,
                ragProperties,
                questionSource,
                documentBuilder,
                embeddingClient,
                vectorStore,
                stateStore,
                mapStoreProvider != null ? mapStoreProvider.getIfAvailable() : null,
                () -> {
                    RagDocumentStatsProvider p = docStatsProvider != null ? docStatsProvider.getIfAvailable() : null;
                    return p != null ? p.summarize() : null;
                },
                () -> {
                    RagEmbeddingInfoProvider p = embeddingInfoProvider != null ? embeddingInfoProvider.getIfAvailable() : null;
                    return p != null ? p.describeActive() : null;
                });
    }

    public RagIndexService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionKnowledgeSource questionSource,
            QuestionKnowledgeDocumentBuilder documentBuilder,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore,
            RagIndexStateStore stateStore) {
        this(aiRagProperties, ragProperties, questionSource, documentBuilder,
                embeddingClient, vectorStore, stateStore,
                (QuestionIndexMapStore) null, (Supplier<RagDocumentStats>) null, (Supplier<RagEmbeddingInfo>) null);
    }

    public RagIndexService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionKnowledgeSource questionSource,
            QuestionKnowledgeDocumentBuilder documentBuilder,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore) {
        this(aiRagProperties, ragProperties, questionSource, documentBuilder,
                embeddingClient, vectorStore, null,
                (QuestionIndexMapStore) null, (Supplier<RagDocumentStats>) null, (Supplier<RagEmbeddingInfo>) null);
    }

    public RagIndexService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionKnowledgeSource questionSource,
            QuestionKnowledgeDocumentBuilder documentBuilder,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore,
            RagIndexStateStore stateStore,
            QuestionIndexMapStore mapStore,
            Supplier<RagDocumentStats> documentStatsSupplier,
            Supplier<RagEmbeddingInfo> embeddingInfoSupplier) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.questionSource = Objects.requireNonNull(questionSource, "questionSource");
        this.documentBuilder = Objects.requireNonNull(documentBuilder, "documentBuilder");
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.vectorStore = Objects.requireNonNull(vectorStore, "vectorStore");
        this.stateStore = stateStore;
        this.mapStore = mapStore;
        this.documentStatsSupplier = documentStatsSupplier;
        this.embeddingInfoSupplier = embeddingInfoSupplier;
        AtomicInteger threadSeq = new AtomicInteger(1);
        this.indexExecutor = new ThreadPoolExecutor(
                1,
                2,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4),
                r -> {
                    Thread t = new Thread(r, "rag-question-index-" + threadSeq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                });
        this.lastRun = restoreLastRun();
    }

    @PreDestroy
    public void shutdownExecutor() {
        indexExecutor.shutdownNow();
    }

    public RagIndexResponse index(RagIndexRequest request) {
        RagIndexRequest actualRequest = normalizeAndValidate(request);
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException("知识库索引任务正在执行，请稍后再试");
        }
        return executeLocked(actualRequest);
    }

    /**
     * Accepts a question indexing task asynchronously so large question banks
     * never hit HTTP timeouts and the UI can poll live batch progress.
     */
    public RagStatusResponse startAsyncIndex(RagIndexRequest request) {
        RagIndexRequest actualRequest = normalizeAndValidate(request);
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException("知识库索引任务正在执行，请稍后再试");
        }
        Instant startedAtUtc = Instant.now();
        lastRun = IndexRun.running(actualRequest, startedAtUtc, 0, 0, 0, 0, 0, 0);
        persistBestEffort(lastRun);
        try {
            indexExecutor.submit(() -> {
                try {
                    executeLocked(actualRequest, startedAtUtc);
                } catch (RuntimeException ex) {
                    log.warn("rag_async_index_failed subject={} rebuild={} errorType={}",
                            actualRequest.subject(), actualRequest.rebuild(), ex.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException ex) {
            running.set(false);
            lastRun = IndexRun.failed(actualRequest, startedAtUtc, 0L, "索引任务队列已满，请稍后重试");
            persistBestEffort(lastRun);
            throw new BusinessException("索引任务队列已满，请稍后重试");
        }
        return status();
    }

    private RagIndexRequest normalizeAndValidate(RagIndexRequest request) {
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用");
        }
        RagIndexRequest actualRequest = request == null
                ? new RagIndexRequest(null, false)
                : request;
        validateSubject(actualRequest.subject());
        int batchSize = aiRagProperties.getEmbeddingBatchSize();
        if (batchSize < 1) {
            throw new BusinessException("Embedding 批大小必须大于 0");
        }
        return actualRequest;
    }

    private RagIndexResponse executeLocked(RagIndexRequest actualRequest) {
        return executeLocked(actualRequest, Instant.now());
    }

    private RagIndexResponse executeLocked(RagIndexRequest actualRequest, Instant startedAtUtc) {
        long startedAt = System.nanoTime();
        int batchSize = aiRagProperties.getEmbeddingBatchSize();
        try {
            lastRun = IndexRun.running(actualRequest, startedAtUtc, 0, 0, 0, 0, 0, 0);
            persist(lastRun);
            vectorStore.ensureReady();

            List<BizQuestion> questions = questionSource.findAll(actualRequest.subject());
            if (questions == null) {
                questions = List.of();
            }
            int sourceCount = questions.size();
            Map<Long, QuestionIndexMapStore.Entry> existingMap = mapStore == null
                    ? Map.of()
                    : mapStore.findBySubject(actualRequest.subject());

            int processedCount = 0;
            int indexedCount = 0;
            int skippedCount = 0;
            int deletedCount = 0;
            int failedCount = 0;
            String firstFailure = null;

            List<String> validCurrentVectorIds = new ArrayList<>(sourceCount);
            Set<Long> liveQuestionIds = new LinkedHashSet<>(sourceCount);
            List<PreparedQuestion> toEmbed = new ArrayList<>();

            for (BizQuestion question : questions) {
                if (question != null && question.getId() != null) {
                    liveQuestionIds.add(question.getId());
                }
                try {
                    KnowledgeDocument document = documentBuilder.build(question);
                    String contentHash = stringMetadata(document.metadata(), "contentHash");
                    validCurrentVectorIds.add(document.id());

                    if (!actualRequest.rebuild() && mapStore != null) {
                        QuestionIndexMapStore.Entry prev = existingMap.get(document.questionId());
                        if (prev != null
                                && !prev.dirty()
                                && Objects.equals(prev.subject(), document.subject())
                                && Objects.equals(prev.contentHash(), contentHash)) {
                            skippedCount++;
                            processedCount++;
                            continue;
                        }
                    }
                    toEmbed.add(new PreparedQuestion(question, document, contentHash));
                } catch (Exception ex) {
                    failedCount++;
                    processedCount++;
                    if (firstFailure == null) {
                        firstFailure = failureMessage(question, ex);
                    }
                }
            }

            lastRun = IndexRun.running(actualRequest, startedAtUtc,
                    sourceCount, processedCount, indexedCount, skippedCount, deletedCount, failedCount);
            persistBestEffort(lastRun);

            for (int start = 0; start < toEmbed.size(); start += batchSize) {
                int end = Math.min(start + batchSize, toEmbed.size());
                List<PreparedQuestion> batch = toEmbed.subList(start, end);
                try {
                    List<KnowledgeDocument> documents = batch.stream()
                            .map(PreparedQuestion::document)
                            .toList();
                    List<List<Float>> vectors = embeddingClient.embed(
                            documents.stream().map(KnowledgeDocument::content).toList());
                    if (vectors == null || vectors.size() != documents.size()) {
                        throw new BusinessException("Embedding 返回数量与题目数量不一致");
                    }
                    List<VectorRecord> records = new ArrayList<>(documents.size());
                    List<QuestionIndexMapStore.Entry> mapEntries = new ArrayList<>(documents.size());
                    for (int i = 0; i < documents.size(); i++) {
                        List<Float> vector = vectors.get(i);
                        if (vector == null || vector.size() != aiRagProperties.getVectorDimension()) {
                            throw new BusinessException("Embedding 向量维度不匹配");
                        }
                        PreparedQuestion pq = batch.get(i);
                        records.add(new VectorRecord(pq.document(), vector));
                        mapEntries.add(new QuestionIndexMapStore.Entry(
                                pq.document().questionId(),
                                pq.document().subject(),
                                pq.document().id(),
                                pq.contentHash(),
                                false));
                    }
                    vectorStore.upsert(records);
                    if (mapStore != null) {
                        mapStore.upsertAll(mapEntries);
                    }
                    indexedCount += batch.size();
                } catch (Exception e) {
                    failedCount += batch.size();
                    if (firstFailure == null) {
                        firstFailure = failureMessage(batch.get(0).question(), e);
                    }
                }
                processedCount += batch.size();
                lastRun = IndexRun.running(actualRequest, startedAtUtc,
                        sourceCount, processedCount, indexedCount, skippedCount, deletedCount, failedCount);
                persistBestEffort(lastRun);
            }

            // Cleanup removed questions:
            // - With mapStore: precise batched deleteByIds for questions removed from biz_question
            //   (both incremental and rebuild), plus subject fallback on rebuild when map was empty.
            // - Without mapStore (legacy callers/tests): preserve rebuild deleteBySubjectExcept.
            if (mapStore != null) {
                List<Long> removedQuestionIds = new ArrayList<>();
                List<String> removedVectorIds = new ArrayList<>();
                for (Map.Entry<Long, QuestionIndexMapStore.Entry> entry : existingMap.entrySet()) {
                    if (!liveQuestionIds.contains(entry.getKey())) {
                        removedQuestionIds.add(entry.getKey());
                        if (entry.getValue().vectorId() != null && !entry.getValue().vectorId().isBlank()) {
                            removedVectorIds.add(entry.getValue().vectorId());
                        }
                    }
                }
                if (!removedVectorIds.isEmpty()) {
                    vectorStore.deleteByIds(removedVectorIds);
                    mapStore.deleteByQuestionIds(removedQuestionIds);
                    deletedCount = removedVectorIds.size();
                }
                if (actualRequest.rebuild() && failedCount == 0 && existingMap.isEmpty()) {
                    vectorStore.deleteBySubjectExcept(actualRequest.subject(), validCurrentVectorIds);
                }
            } else if (actualRequest.rebuild() && failedCount == 0) {
                vectorStore.deleteBySubjectExcept(actualRequest.subject(), validCurrentVectorIds);
            }

            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
            int pendingAfter = computePendingSyncCountSafe();
            RagIndexResponse response = new RagIndexResponse(
                    sourceCount,
                    indexedCount,
                    failedCount,
                    ragProperties.getCollection(),
                    durationMs,
                    firstFailure,
                    skippedCount,
                    deletedCount);
            lastRun = IndexRun.completed(actualRequest, startedAtUtc, response, processedCount, pendingAfter);
            persist(lastRun);
            return response;
        } catch (RuntimeException e) {
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
            lastRun = IndexRun.failed(actualRequest, startedAtUtc, durationMs, safeMessage(e));
            persistFailureBestEffort(lastRun, e);
            throw e;
        } finally {
            running.set(false);
        }
    }

    public RagStatusResponse status() {
        IndexRun current = lastRun;
        RagHealthInfo health = safeHealthCheck();
        RagQuestionStats questionStats = safeQuestionStats();
        RagDocumentStats documentStats = safeDocumentStats();
        RagEmbeddingInfo embeddingInfo = safeEmbeddingInfo();

        return new RagStatusResponse(
                aiRagProperties.isEnabled(),
                ragProperties.getCollection(),
                current.status(),
                current.running(),
                current.subject(),
                current.rebuild(),
                current.sourceCount(),
                current.indexedCount(),
                current.failedCount(),
                current.durationMs(),
                current.firstFailure(),
                current.startedAt(),
                current.completedAt(),
                current.processedCount(),
                current.skippedCount(),
                current.deletedCount(),
                health.connected(),
                health.message(),
                questionStats,
                documentStats,
                embeddingInfo,
                ragProperties.getDocCollection(),
                vectorStore.providerName());
    }

    private RagHealthInfo safeHealthCheck() {
        if (!aiRagProperties.isEnabled()) {
            return new RagHealthInfo(false, "RAG 未启用", null, null);
        }
        try {
            RagHealthInfo info = vectorStore.checkHealth();
            return info != null ? info : new RagHealthInfo(true, "已就绪", null, null);
        } catch (RuntimeException ex) {
            log.warn("rag_status_health_failed errorType={}", ex.getClass().getSimpleName());
            String providerLabel = "qdrant".equalsIgnoreCase(vectorStore.providerName()) ? "Qdrant" : "Milvus";
            return new RagHealthInfo(false, providerLabel + " 暂不可达", null, null);
        }
    }

    private RagQuestionStats safeQuestionStats() {
        if (mapStore == null) {
            return null;
        }
        try {
            QuestionIndexMapStore.Summary s = mapStore.summarize();
            if (s == null) {
                return null;
            }
            return new RagQuestionStats(
                    s.subject1SourceCount(),
                    s.subject4SourceCount(),
                    s.subject1IndexedCount(),
                    s.subject4IndexedCount(),
                    s.pendingAddCount(),
                    s.pendingUpdateCount(),
                    s.pendingDeleteCount(),
                    s.pendingSyncCount());
        } catch (RuntimeException ex) {
            log.warn("rag_status_question_stats_failed errorType={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private RagDocumentStats safeDocumentStats() {
        if (documentStatsSupplier == null) {
            return null;
        }
        try {
            return documentStatsSupplier.get();
        } catch (RuntimeException ex) {
            log.warn("rag_status_doc_stats_failed errorType={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private RagEmbeddingInfo safeEmbeddingInfo() {
        if (embeddingInfoSupplier == null) {
            return null;
        }
        try {
            return embeddingInfoSupplier.get();
        } catch (RuntimeException ex) {
            log.warn("rag_status_embedding_info_failed errorType={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private int computePendingSyncCountSafe() {
        if (mapStore == null) {
            return 0;
        }
        try {
            QuestionIndexMapStore.Summary s = mapStore.summarize();
            return s == null ? 0 : s.pendingSyncCount();
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private void validateSubject(Integer subject) {
        if (subject != null && !Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
    }

    private IndexRun restoreLastRun() {
        if (stateStore == null) {
            return IndexRun.idle();
        }
        try {
            return stateStore.load()
                    .filter(snapshot -> Objects.equals(ragProperties.getCollection(), snapshot.collection()))
                    .map(IndexRun::restored)
                    .orElseGet(IndexRun::idle);
        } catch (RuntimeException e) {
            log.warn("rag_index_state restore=failed collection={}", ragProperties.getCollection(), e);
            return IndexRun.idle();
        }
    }

    private void persist(IndexRun run) {
        if (stateStore == null) {
            return;
        }
        stateStore.save(run.snapshot(ragProperties.getCollection()));
    }

    private void persistBestEffort(IndexRun run) {
        try {
            persist(run);
        } catch (RuntimeException e) {
            log.warn("rag_index_state save=failed status={}", run.status(), e);
        }
    }

    private void persistFailureBestEffort(IndexRun run, RuntimeException original) {
        try {
            persist(run);
        } catch (RuntimeException persistenceFailure) {
            if (persistenceFailure != original) {
                original.addSuppressed(persistenceFailure);
            }
            log.warn("rag_index_state save=failed status={}", run.status(), persistenceFailure);
        }
    }

    private String failureMessage(BizQuestion firstQuestion, Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getSimpleName();
        }
        return "批次 " + questionId(firstQuestion) + " 索引失败：" + message;
    }

    private String safeMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        String normalized = message.replaceAll("[\\r\\n\\t]+", " ").trim();
        return normalized.length() <= 200 ? normalized : normalized.substring(0, 200);
    }

    private String questionId(BizQuestion question) {
        return question == null || question.getId() == null
                ? "unknown"
                : "question:" + question.getId();
    }

    private static String stringMetadata(Map<String, Object> metadata, String key) {
        Object val = metadata == null ? null : metadata.get(key);
        return val == null ? "" : String.valueOf(val);
    }

    /** Optional hook implemented by KnowledgeDocumentService in Task 5. */
    public interface RagDocumentStatsProvider {
        RagDocumentStats summarize();
    }

    /** Optional hook implemented by RagEmbeddingModelResolver in Task 3. */
    public interface RagEmbeddingInfoProvider {
        RagEmbeddingInfo describeActive();
    }

    private record PreparedQuestion(BizQuestion question, KnowledgeDocument document, String contentHash) {
    }

    private record IndexRun(
            String status,
            boolean running,
            Integer subject,
            boolean rebuild,
            int sourceCount,
            int processedCount,
            int indexedCount,
            int skippedCount,
            int deletedCount,
            int pendingSyncCount,
            int failedCount,
            long durationMs,
            String firstFailure,
            Instant startedAt,
            Instant completedAt
    ) {
        private static IndexRun idle() {
            return new IndexRun("IDLE", false, null, false, 0, 0, 0, 0, 0, 0, 0, 0L, null, null, null);
        }

        private static IndexRun running(
                RagIndexRequest request,
                Instant startedAt,
                int sourceCount,
                int processedCount,
                int indexedCount,
                int skippedCount,
                int deletedCount,
                int failedCount) {
            return new IndexRun("RUNNING", true, request.subject(), request.rebuild(),
                    sourceCount, processedCount, indexedCount, skippedCount, deletedCount, 0,
                    failedCount, 0L, null, startedAt, null);
        }

        private static IndexRun completed(
                RagIndexRequest request,
                Instant startedAt,
                RagIndexResponse response,
                int processedCount,
                int pendingSyncCount) {
            String status = response.failedCount() == 0 ? "SUCCEEDED" : "PARTIAL";
            return new IndexRun(status, false, request.subject(), request.rebuild(),
                    response.sourceCount(), processedCount, response.indexedCount(),
                    response.skippedCount(), response.deletedCount(), pendingSyncCount,
                    response.failedCount(), response.durationMs(), response.firstFailure(),
                    startedAt, Instant.now());
        }

        private static IndexRun failed(RagIndexRequest request, Instant startedAt, long durationMs, String message) {
            return new IndexRun("FAILED", false, request.subject(), request.rebuild(),
                    0, 0, 0, 0, 0, 0, 0, durationMs, message, startedAt, Instant.now());
        }

        private static IndexRun restored(RagIndexStateStore.Snapshot snapshot) {
            if (snapshot.running() || "RUNNING".equalsIgnoreCase(snapshot.status())) {
                return new IndexRun("FAILED", false, snapshot.subject(), snapshot.rebuild(),
                        snapshot.sourceCount(), snapshot.processedCount(), snapshot.indexedCount(),
                        snapshot.skippedCount(), snapshot.deletedCount(), snapshot.pendingSyncCount(),
                        snapshot.failedCount(), snapshot.durationMs(), "上次索引任务在服务重启前未完成",
                        snapshot.startedAt(), Instant.now());
            }
            return new IndexRun(snapshot.status(), false, snapshot.subject(), snapshot.rebuild(),
                    snapshot.sourceCount(), snapshot.processedCount(), snapshot.indexedCount(),
                    snapshot.skippedCount(), snapshot.deletedCount(), snapshot.pendingSyncCount(),
                    snapshot.failedCount(), snapshot.durationMs(), snapshot.firstFailure(),
                    snapshot.startedAt(), snapshot.completedAt());
        }

        private RagIndexStateStore.Snapshot snapshot(String collection) {
            return new RagIndexStateStore.Snapshot(
                    collection, status, running, subject, rebuild,
                    sourceCount, indexedCount, failedCount, durationMs,
                    firstFailure, startedAt, completedAt,
                    processedCount, skippedCount, deletedCount, pendingSyncCount);
        }
    }
}
