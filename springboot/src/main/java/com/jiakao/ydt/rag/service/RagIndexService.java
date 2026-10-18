package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.dto.RagIndexRequest;
import com.jiakao.ydt.rag.dto.RagIndexResponse;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.VectorRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Orchestrates deterministic question documents, embeddings and vector writes.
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
            RagIndexStateStore stateStore) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.questionSource = Objects.requireNonNull(questionSource, "questionSource");
        this.documentBuilder = Objects.requireNonNull(documentBuilder, "documentBuilder");
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.vectorStore = Objects.requireNonNull(vectorStore, "vectorStore");
        this.stateStore = stateStore;
        this.lastRun = restoreLastRun();
    }

    public RagIndexService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            QuestionKnowledgeSource questionSource,
            QuestionKnowledgeDocumentBuilder documentBuilder,
            EmbeddingClient embeddingClient,
            RagVectorStore vectorStore) {
        this(aiRagProperties, ragProperties, questionSource, documentBuilder,
                embeddingClient, vectorStore, null);
    }

    public RagIndexResponse index(RagIndexRequest request) {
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

        if (!running.compareAndSet(false, true)) {
            throw new BusinessException("知识库索引任务正在执行，请稍后再试");
        }

        long startedAt = System.nanoTime();
        Instant startedAtUtc = Instant.now();
        try {
            lastRun = IndexRun.running(actualRequest, startedAtUtc);
            persist(lastRun);
            vectorStore.ensureReady();
            List<BizQuestion> questions = questionSource.findAll(actualRequest.subject());
            if (questions == null) {
                questions = List.of();
            }

            int indexedCount = 0;
            int failedCount = 0;
            String firstFailure = null;
            List<String> indexedIds = new ArrayList<>();
            for (int start = 0; start < questions.size(); start += batchSize) {
                int end = Math.min(start + batchSize, questions.size());
                List<BizQuestion> batch = questions.subList(start, end);
                try {
                    List<KnowledgeDocument> documents = batch.stream()
                            .map(documentBuilder::build)
                            .toList();
                    List<List<Float>> vectors = embeddingClient.embed(
                            documents.stream().map(KnowledgeDocument::content).toList());
                    if (vectors == null || vectors.size() != documents.size()) {
                        throw new BusinessException("Embedding 返回数量与题目数量不一致");
                    }
                    List<VectorRecord> records = new ArrayList<>(documents.size());
                    for (int i = 0; i < documents.size(); i++) {
                        List<Float> vector = vectors.get(i);
                        if (vector == null || vector.size() != aiRagProperties.getVectorDimension()) {
                            throw new BusinessException("Embedding 向量维度不匹配");
                        }
                        records.add(new VectorRecord(documents.get(i), vector));
                    }
                    vectorStore.upsert(records);
                    indexedCount += batch.size();
                    indexedIds.addAll(documents.stream().map(KnowledgeDocument::id).toList());
                } catch (Exception e) {
                    failedCount += batch.size();
                    if (firstFailure == null) {
                        firstFailure = failureMessage(batch.get(0), e);
                    }
                }
            }

            // Rebuild is staged: old vectors stay queryable while embeddings
            // are being calculated. Stale records are removed only after every
            // source question has been embedded and upserted successfully.
            if (actualRequest.rebuild() && failedCount == 0) {
                vectorStore.deleteBySubjectExcept(actualRequest.subject(), indexedIds);
            }

            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
            RagIndexResponse response = new RagIndexResponse(
                    questions.size(),
                    indexedCount,
                    failedCount,
                    ragProperties.getCollection(),
                    durationMs,
                    firstFailure);
            lastRun = IndexRun.completed(actualRequest, startedAtUtc, response);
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
                current.completedAt());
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

    private record IndexRun(
            String status,
            boolean running,
            Integer subject,
            boolean rebuild,
            int sourceCount,
            int indexedCount,
            int failedCount,
            long durationMs,
            String firstFailure,
            Instant startedAt,
            Instant completedAt
    ) {
        private static IndexRun idle() {
            return new IndexRun("IDLE", false, null, false, 0, 0, 0, 0L, null, null, null);
        }

        private static IndexRun running(RagIndexRequest request, Instant startedAt) {
            return new IndexRun("RUNNING", true, request.subject(), request.rebuild(),
                    0, 0, 0, 0L, null, startedAt, null);
        }

        private static IndexRun completed(RagIndexRequest request, Instant startedAt, RagIndexResponse response) {
            String status = response.failedCount() == 0 ? "SUCCEEDED" : "PARTIAL";
            return new IndexRun(status, false, request.subject(), request.rebuild(),
                    response.sourceCount(), response.indexedCount(), response.failedCount(),
                    response.durationMs(), response.firstFailure(), startedAt, Instant.now());
        }

        private static IndexRun failed(RagIndexRequest request, Instant startedAt, long durationMs, String message) {
            return new IndexRun("FAILED", false, request.subject(), request.rebuild(),
                    0, 0, 0, durationMs, message, startedAt, Instant.now());
        }

        private static IndexRun restored(RagIndexStateStore.Snapshot snapshot) {
            if (snapshot.running() || "RUNNING".equalsIgnoreCase(snapshot.status())) {
                return new IndexRun("FAILED", false, snapshot.subject(), snapshot.rebuild(),
                        snapshot.sourceCount(), snapshot.indexedCount(), snapshot.failedCount(),
                        snapshot.durationMs(), "上次索引任务在服务重启前未完成",
                        snapshot.startedAt(), Instant.now());
            }
            return new IndexRun(snapshot.status(), false, snapshot.subject(), snapshot.rebuild(),
                    snapshot.sourceCount(), snapshot.indexedCount(), snapshot.failedCount(),
                    snapshot.durationMs(), snapshot.firstFailure(), snapshot.startedAt(), snapshot.completedAt());
        }

        private RagIndexStateStore.Snapshot snapshot(String collection) {
            return new RagIndexStateStore.Snapshot(
                    collection, status, running, subject, rebuild,
                    sourceCount, indexedCount, failedCount, durationMs,
                    firstFailure, startedAt, completedAt);
        }
    }
}
