package com.jiakao.ydt.rag;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.dto.RagIndexRequest;
import com.jiakao.ydt.rag.dto.RagIndexResponse;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.QuestionIndexMapStore;
import com.jiakao.ydt.rag.service.QuestionKnowledgeDocumentBuilder;
import com.jiakao.ydt.rag.service.QuestionKnowledgeSource;
import com.jiakao.ydt.rag.service.RagIndexService;
import com.jiakao.ydt.rag.service.RagIndexStateStore;
import com.jiakao.ydt.rag.service.RagVectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagIndexServiceV2Test {

    private AiRagProperties ai;
    private RagProperties rag;
    private InMemoryQuestionSource source;
    private InMemoryEmbeddingClient embedding;
    private InMemoryVectorStore vectorStore;
    private InMemoryStateStore stateStore;
    private InMemoryMapStore mapStore;
    private RagIndexService service;

    @BeforeEach
    void setUp() {
        ai = new AiRagProperties();
        ai.setEnabled(true);
        ai.setVectorDimension(3);
        ai.setEmbeddingBatchSize(3);

        rag = new RagProperties();
        rag.setCollection("test_questions");
        rag.setDocCollection("test_documents");

        source = new InMemoryQuestionSource(new ArrayList<>(List.of(
                q(1L, 1, "交规题1"),
                q(2L, 1, "交规题2"),
                q(3L, 4, "安全文明题3"))));
        embedding = new InMemoryEmbeddingClient();
        vectorStore = new InMemoryVectorStore();
        stateStore = new InMemoryStateStore();
        mapStore = new InMemoryMapStore(source);

        service = new RagIndexService(
                ai, rag, source, new QuestionKnowledgeDocumentBuilder(),
                embedding, vectorStore, stateStore, mapStore, null, null);
    }

    @Test
    void incrementalIndexSkipsUnchangedEmbedsOnlyChangedAndDeletesRemovedInBatches() {
        RagIndexResponse first = service.index(new RagIndexRequest(null, false));
        assertThat(first.sourceCount()).isEqualTo(3);
        assertThat(first.indexedCount()).isEqualTo(3);
        assertThat(first.skippedCount()).isZero();
        assertThat(first.deletedCount()).isZero();
        assertThat(embedding.embeddedTexts()).hasSize(3);

        // Second incremental run with no changes -> 0 embedding calls, 3 skipped
        embedding.reset();
        RagIndexResponse second = service.index(new RagIndexRequest(null, false));
        assertThat(second.indexedCount()).isZero();
        assertThat(second.skippedCount()).isEqualTo(3);
        assertThat(second.deletedCount()).isZero();
        assertThat(embedding.embeddedTexts()).isEmpty();

        // Modify question 2, delete question 3, add question 4
        source.setQuestions(List.of(
                q(1L, 1, "交规题1"),
                q(2L, 1, "交规题2-修改版"),
                q(4L, 4, "新增安全文明题4")));
        mapStore.markDirty(2L);

        RagIndexResponse third = service.index(new RagIndexRequest(null, false));
        assertThat(third.sourceCount()).isEqualTo(3);
        assertThat(third.indexedCount()).isEqualTo(2);
        assertThat(third.skippedCount()).isEqualTo(1);
        assertThat(third.deletedCount()).isEqualTo(1);
        assertThat(embedding.embeddedTexts()).hasSize(2);
        assertThat(vectorStore.deletedIds()).containsExactly("question:3");
        assertThat(mapStore.findBySubject(null)).containsOnlyKeys(1L, 2L, 4L);
    }

    @Test
    void singleMalformedQuestionDoesNotFailHealthySiblingsInSameBatch() {
        BizQuestion broken = new BizQuestion();
        broken.setId(2L);
        broken.setSubject(1);
        broken.setQType(1);
        broken.setTitle("   "); // invalid blank title
        broken.setAnswer("A");

        source.setQuestions(List.of(
                q(1L, 1, "正常题1"),
                broken,
                q(3L, 1, "正常题3")));

        RagIndexResponse result = service.index(new RagIndexRequest(1, false));

        assertThat(result.sourceCount()).isEqualTo(3);
        assertThat(result.indexedCount()).isEqualTo(2);
        assertThat(result.failedCount()).isEqualTo(1);
        assertThat(result.firstFailure()).contains("question:2");
        assertThat(vectorStore.upsertedIds()).containsExactlyInAnyOrder("question:1", "question:3");
    }

    @Test
    void startAsyncIndexReturnsRunningImmediatelyRejectsOverlapAndCompletesInBackground() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        embedding.blockOn(gate);

        RagStatusResponse accepted = service.startAsyncIndex(new RagIndexRequest(1, false));
        assertThat(accepted.running()).isTrue();
        assertThat(accepted.status()).isEqualTo("RUNNING");

        assertThatThrownBy(() -> service.startAsyncIndex(new RagIndexRequest(1, false)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("正在执行");

        gate.countDown();

        long deadline = System.currentTimeMillis() + 5000;
        RagStatusResponse latest = service.status();
        while (latest.running() && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
            latest = service.status();
        }
        assertThat(latest.running()).isFalse();
        assertThat(latest.status()).isEqualTo("SUCCEEDED");
        assertThat(latest.processedCount()).isEqualTo(2);
        assertThat(latest.indexedCount()).isEqualTo(2);
        assertThat(latest.questionStats()).isNotNull();
        assertThat(latest.questionStats().subject1IndexedCount()).isEqualTo(2);
    }

    @Test
    void statusReportsMilvusOfflineGracefullyWithoutThrowing500() {
        vectorStore.setHealth(new RagHealthInfo(false, "Milvus 暂不可达，请确认服务已启动", null, null));

        RagStatusResponse status = service.status();

        assertThat(status.milvusConnected()).isFalse();
        assertThat(status.milvusMessage()).contains("Milvus");
        assertThat(status.docCollection()).isEqualTo("test_documents");
        assertThat(status.questionStats().pendingSyncCount()).isEqualTo(3);
    }

    private static BizQuestion q(Long id, int subject, String title) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setTitle(title);
        q.setAnswer("A");
        return q;
    }

    private static final class InMemoryQuestionSource implements QuestionKnowledgeSource {
        private List<BizQuestion> questions;

        private InMemoryQuestionSource(List<BizQuestion> questions) {
            this.questions = new ArrayList<>(questions);
        }

        void setQuestions(List<BizQuestion> next) {
            this.questions = new ArrayList<>(next);
        }

        List<BizQuestion> all() {
            return questions;
        }

        @Override
        public List<BizQuestion> findAll(Integer subject) {
            return questions.stream()
                    .filter(q -> subject == null || subject.equals(q.getSubject()))
                    .toList();
        }
    }

    private static final class InMemoryEmbeddingClient implements EmbeddingClient {
        private final List<String> embedded = new ArrayList<>();
        private volatile CountDownLatch gate;

        void reset() {
            embedded.clear();
        }

        void blockOn(CountDownLatch latch) {
            this.gate = latch;
        }

        List<String> embeddedTexts() {
            return embedded;
        }

        @Override
        public List<List<Float>> embed(List<String> texts) {
            CountDownLatch current = gate;
            if (current != null) {
                try {
                    current.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            embedded.addAll(texts);
            return texts.stream().map(t -> List.of(0.1f, 0.2f, 0.3f)).toList();
        }

        @Override
        public List<Float> embedQuery(String query) {
            return List.of(0.1f, 0.2f, 0.3f);
        }
    }

    private static final class InMemoryVectorStore implements RagVectorStore {
        private final List<String> upserted = new ArrayList<>();
        private final List<String> deleted = new ArrayList<>();
        private RagHealthInfo health = new RagHealthInfo(true, "连接正常", 0L, null);

        void setHealth(RagHealthInfo h) {
            this.health = h;
        }

        List<String> upsertedIds() {
            return upserted;
        }

        List<String> deletedIds() {
            return deleted;
        }

        @Override
        public void ensureReady() {
        }

        @Override
        public RagHealthInfo checkHealth() {
            return health;
        }

        @Override
        public void deleteAll(Integer subject) {
        }

        @Override
        public void deleteByIds(Collection<String> ids) {
            deleted.addAll(ids);
        }

        @Override
        public void upsert(List<VectorRecord> records) {
            for (VectorRecord r : records) {
                upserted.add(r.document().id());
            }
        }

        @Override
        public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
            return List.of();
        }
    }

    private static final class InMemoryStateStore implements RagIndexStateStore {
        private volatile Snapshot snapshot;

        @Override
        public Optional<Snapshot> load() {
            return Optional.ofNullable(snapshot);
        }

        @Override
        public void save(Snapshot snapshot) {
            this.snapshot = snapshot;
        }
    }

    private static final class InMemoryMapStore implements QuestionIndexMapStore {
        private final Map<Long, Entry> rows = new LinkedHashMap<>();
        private final InMemoryQuestionSource source;

        private InMemoryMapStore(InMemoryQuestionSource source) {
            this.source = source;
        }

        @Override
        public Map<Long, Entry> findBySubject(Integer subject) {
            Map<Long, Entry> out = new LinkedHashMap<>();
            for (Entry e : rows.values()) {
                if (subject == null || subject.equals(e.subject())) {
                    out.put(e.questionId(), e);
                }
            }
            return out;
        }

        @Override
        public void upsertAll(List<Entry> entries) {
            for (Entry e : entries) {
                rows.put(e.questionId(), new Entry(e.questionId(), e.subject(), e.vectorId(), e.contentHash(), false));
            }
        }

        @Override
        public void deleteByQuestionIds(Collection<Long> questionIds) {
            for (Long id : questionIds) {
                rows.remove(id);
            }
        }

        @Override
        public void markDirty(Long questionId) {
            Entry existing = rows.get(questionId);
            if (existing != null) {
                rows.put(questionId, new Entry(
                        existing.questionId(), existing.subject(), existing.vectorId(), existing.contentHash(), true));
            }
        }

        @Override
        public Summary summarize() {
            int s1Src = 0;
            int s4Src = 0;
            int pendingAdd = 0;
            int pendingUpdate = 0;
            Map<Long, BizQuestion> live = new LinkedHashMap<>();
            for (BizQuestion q : source.all()) {
                live.put(q.getId(), q);
                if (Integer.valueOf(1).equals(q.getSubject())) s1Src++;
                if (Integer.valueOf(4).equals(q.getSubject())) s4Src++;
                Entry e = rows.get(q.getId());
                if (e == null) pendingAdd++;
                else if (e.dirty()) pendingUpdate++;
            }
            int s1Idx = 0;
            int s4Idx = 0;
            int pendingDel = 0;
            for (Entry e : rows.values()) {
                if (!live.containsKey(e.questionId())) {
                    pendingDel++;
                } else if (Integer.valueOf(1).equals(e.subject())) {
                    s1Idx++;
                } else if (Integer.valueOf(4).equals(e.subject())) {
                    s4Idx++;
                }
            }
            return new Summary(s1Src, s4Src, s1Idx, s4Idx, pendingAdd, pendingUpdate, pendingDel);
        }
    }
}
