package com.jiakao.ydt.rag;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.dto.RagIndexRequest;
import com.jiakao.ydt.rag.dto.RagIndexResponse;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.QuestionKnowledgeDocumentBuilder;
import com.jiakao.ydt.rag.service.QuestionKnowledgeSource;
import com.jiakao.ydt.rag.service.RagIndexService;
import com.jiakao.ydt.rag.service.RagIndexStateStore;
import com.jiakao.ydt.rag.service.RagVectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagIndexServiceTest {

    private RecordingQuestionSource questionSource;
    private RecordingEmbeddingClient embeddingClient;
    private RecordingVectorStore vectorStore;
    private RecordingStateStore stateStore;
    private RagIndexService service;

    @BeforeEach
    void setUp() {
        AiRagProperties ai = new AiRagProperties();
        ai.setEnabled(true);
        ai.setVectorDimension(3);
        ai.setEmbeddingBatchSize(2);

        RagProperties rag = new RagProperties();
        rag.setCollection("test-driving-knowledge");

        questionSource = new RecordingQuestionSource(List.of(
                question(1L, 1),
                question(2L, 4),
                question(3L, 1)));
        embeddingClient = new RecordingEmbeddingClient();
        vectorStore = new RecordingVectorStore();
        stateStore = new RecordingStateStore();
        service = new RagIndexService(
                ai,
                rag,
                questionSource,
                new QuestionKnowledgeDocumentBuilder(),
                embeddingClient,
                vectorStore,
                stateStore);
    }

    @Test
    void indexesQuestionsInEmbeddingBatchesAndUsesStableIds() {
        RagIndexResponse result = service.index(new RagIndexRequest(null, false));

        assertThat(result.sourceCount()).isEqualTo(3);
        assertThat(result.indexedCount()).isEqualTo(3);
        assertThat(result.failedCount()).isZero();
        assertThat(embeddingClient.batches()).containsExactly(2, 1);
        assertThat(vectorStore.ids()).containsExactly("question:1", "question:2", "question:3");
        assertThat(result.collection()).isEqualTo("test-driving-knowledge");
    }

    @Test
    void rebuildDeletesOnlyTheRequestedSubjectBeforeWritingIt() {
        service.index(new RagIndexRequest(4, true));

        assertThat(questionSource.lastSubject()).isEqualTo(4);
        assertThat(vectorStore.deletedSubjects()).isEmpty();
        assertThat(vectorStore.deletedExceptSubjects()).containsExactly(4);
        assertThat(vectorStore.indexedSubjects()).containsOnly(4);
    }

    @Test
    void failedRebuildKeepsTheExistingVectorsAndDoesNotCleanUpOldData() {
        embeddingClient.failOnBatch(1);

        RagIndexResponse result = service.index(new RagIndexRequest(4, true));

        assertThat(result.failedCount()).isEqualTo(1);
        assertThat(vectorStore.deletedSubjects()).isEmpty();
        assertThat(vectorStore.deletedExceptSubjects()).isEmpty();
    }

    @Test
    void failedEmbeddingBatchIsCountedAndLaterBatchesStillRun() {
        embeddingClient.failOnBatch(1);

        RagIndexResponse result = service.index(new RagIndexRequest(null, false));

        assertThat(result.sourceCount()).isEqualTo(3);
        assertThat(result.indexedCount()).isEqualTo(1);
        assertThat(result.failedCount()).isEqualTo(2);
        assertThat(result.firstFailure()).contains("question:1");
        assertThat(vectorStore.ids()).containsExactly("question:3");
        assertThat(stateStore.current().status()).isEqualTo("PARTIAL");
        assertThat(stateStore.current().failedCount()).isEqualTo(2);
    }

    @Test
    void restoresTheLastPersistedRunAfterServiceReconstruction() {
        Instant started = Instant.parse("2026-07-29T01:00:00Z");
        Instant completed = Instant.parse("2026-07-29T01:00:02Z");
        stateStore.current = new RagIndexStateStore.Snapshot(
                "test-driving-knowledge", "SUCCEEDED", false, 4, true,
                80, 80, 0, 2000L, null, started, completed);

        service = new RagIndexService(
                enabledAi(),
                configuredRag(),
                questionSource,
                new QuestionKnowledgeDocumentBuilder(),
                embeddingClient,
                vectorStore,
                stateStore);

        var status = service.status();

        assertThat(status.status()).isEqualTo("SUCCEEDED");
        assertThat(status.lastSubject()).isEqualTo(4);
        assertThat(status.indexedCount()).isEqualTo(80);
        assertThat(status.lastCompletedAt()).isEqualTo(completed);
    }

    @Test
    void exposesTheLastRunAndDoesNotExposeCredentials() {
        RagIndexResponse result = service.index(new RagIndexRequest(1, true));

        var status = service.status();

        assertThat(status.enabled()).isTrue();
        assertThat(status.collection()).isEqualTo("test-driving-knowledge");
        assertThat(status.status()).isEqualTo("SUCCEEDED");
        assertThat(status.lastSubject()).isEqualTo(1);
        assertThat(status.lastRebuild()).isTrue();
        assertThat(status.sourceCount()).isEqualTo(result.sourceCount());
        assertThat(status.indexedCount()).isEqualTo(result.indexedCount());
        assertThat(status.failedCount()).isZero();
        assertThat(status.durationMs()).isGreaterThanOrEqualTo(0L);
    }

    @Test
    void disabledRagRejectsIndexWithoutTouchingDependencies() {
        AiRagProperties ai = new AiRagProperties();
        RagProperties rag = new RagProperties();
        RecordingQuestionSource source = new RecordingQuestionSource(List.of(question(1L, 1)));
        RecordingVectorStore store = new RecordingVectorStore();
        RagIndexService disabledService = new RagIndexService(
                ai,
                rag,
                source,
                new QuestionKnowledgeDocumentBuilder(),
                new RecordingEmbeddingClient(),
                store);

        assertThatThrownBy(() -> disabledService.index(new RagIndexRequest(null, false)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("RAG 功能未启用");
        assertThat(source.calls()).isZero();
        assertThat(store.ensureReadyCalls()).isZero();
    }

    private static BizQuestion question(Long id, int subject) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        question.setSubject(subject);
        question.setQType(1);
        question.setTitle("题目 " + id);
        question.setAnswer("A");
        return question;
    }

    private AiRagProperties enabledAi() {
        AiRagProperties ai = new AiRagProperties();
        ai.setEnabled(true);
        ai.setVectorDimension(3);
        ai.setEmbeddingBatchSize(2);
        return ai;
    }

    private RagProperties configuredRag() {
        RagProperties rag = new RagProperties();
        rag.setCollection("test-driving-knowledge");
        return rag;
    }

    private static final class RecordingStateStore implements RagIndexStateStore {
        private Snapshot current;

        @Override
        public Optional<Snapshot> load() {
            return Optional.ofNullable(current);
        }

        @Override
        public void save(Snapshot snapshot) {
            current = snapshot;
        }

        private Snapshot current() {
            return current;
        }
    }

    private static final class RecordingQuestionSource implements QuestionKnowledgeSource {
        private final List<BizQuestion> questions;
        private Integer lastSubject;
        private int calls;

        private RecordingQuestionSource(List<BizQuestion> questions) {
            this.questions = questions;
        }

        @Override
        public List<BizQuestion> findAll(Integer subject) {
            calls++;
            lastSubject = subject;
            return questions.stream()
                    .filter(question -> subject == null || subject.equals(question.getSubject()))
                    .toList();
        }

        private Integer lastSubject() {
            return lastSubject;
        }

        private int calls() {
            return calls;
        }
    }

    private static final class RecordingEmbeddingClient implements EmbeddingClient {
        private final List<Integer> batchSizes = new ArrayList<>();
        private int batchNumber;
        private int failingBatch = -1;

        @Override
        public List<List<Float>> embed(List<String> texts) {
            batchNumber++;
            batchSizes.add(texts.size());
            if (batchNumber == failingBatch) {
                throw new BusinessException("模拟 Embedding 失败");
            }
            return texts.stream().map(text -> List.of(0.1f, 0.2f, 0.3f)).toList();
        }

        @Override
        public List<Float> embedQuery(String query) {
            return List.of(0.1f, 0.2f, 0.3f);
        }

        private List<Integer> batches() {
            return batchSizes;
        }

        private void failOnBatch(int batch) {
            failingBatch = batch;
        }
    }

    private static final class RecordingVectorStore implements RagVectorStore {
        private final List<String> ids = new ArrayList<>();
        private final List<Integer> deletedSubjects = new ArrayList<>();
        private final List<Integer> deletedExceptSubjects = new ArrayList<>();
        private final List<Integer> indexedSubjects = new ArrayList<>();
        private int ensureReadyCalls;

        @Override
        public void ensureReady() {
            ensureReadyCalls++;
        }

        @Override
        public void deleteAll(Integer subject) {
            deletedSubjects.add(subject);
        }

        @Override
        public void deleteByIds(Collection<String> ids) {
        }

        @Override
        public void deleteBySubjectExcept(Integer subject, Collection<String> keepIds) {
            deletedExceptSubjects.add(subject);
        }

        @Override
        public void upsert(List<VectorRecord> records) {
            for (VectorRecord record : records) {
                ids.add(record.document().id());
                indexedSubjects.add(record.document().subject());
            }
        }

        @Override
        public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
            return List.of();
        }

        private List<String> ids() {
            return ids;
        }

        private List<Integer> deletedSubjects() {
            return deletedSubjects;
        }

        private List<Integer> deletedExceptSubjects() {
            return deletedExceptSubjects;
        }

        private List<Integer> indexedSubjects() {
            return indexedSubjects;
        }

        private int ensureReadyCalls() {
            return ensureReadyCalls;
        }
    }
}
