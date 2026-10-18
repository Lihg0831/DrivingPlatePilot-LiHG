package com.jiakao.ydt.rag;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.rag.service.RagVectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagSearchServiceTest {

    private AiRagProperties aiRagProperties;
    private RagProperties ragProperties;
    private RecordingEmbeddingClient embeddingClient;
    private RecordingVectorStore vectorStore;
    private RagSearchService service;

    @BeforeEach
    void setUp() {
        aiRagProperties = new AiRagProperties();
        aiRagProperties.setEnabled(true);
        aiRagProperties.setVectorDimension(3);
        aiRagProperties.setMaxTopK(20);

        ragProperties = new RagProperties();
        ragProperties.setTopK(5);
        ragProperties.setMinScore(0.8f);

        embeddingClient = new RecordingEmbeddingClient();
        vectorStore = new RecordingVectorStore();
        service = new RagSearchService(aiRagProperties, ragProperties, embeddingClient, vectorStore);
    }

    @Test
    void searchForwardsSubjectAndDropsHitsBelowMinimumScore() {
        RagSearchResponse response = service.search(new RagSearchRequest("酒驾", 1, 5));

        assertThat(embeddingClient.lastQuery()).isEqualTo("酒驾");
        assertThat(vectorStore.lastSubject()).isEqualTo(1);
        assertThat(vectorStore.lastLimit()).isEqualTo(5);
        assertThat(response.items()).extracting(RagSearchItem::score).containsExactly(0.91f);
        assertThat(response.items().get(0).content()).isEqualTo("高相关题目");
    }

    @Test
    void dropsAHitThatDoesNotBelongToTheRequestedSubjectEvenIfTheStoreReturnsIt() {
        RagSearchResponse response = service.search(new RagSearchRequest("酒驾", 1, 5));

        assertThat(response.items()).extracting(RagSearchItem::subject).containsExactly(1);
    }

    @Test
    void capsRequestedTopKAtConfiguredMaximum() {
        service.search(new RagSearchRequest("限速", null, 200));

        assertThat(vectorStore.lastLimit()).isEqualTo(20);
    }

    @Test
    void rejectsNonPositiveTopKBeforeEmbedding() {
        assertThatThrownBy(() -> service.search(new RagSearchRequest("限速", null, 0)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("topK 必须大于 0");
        assertThat(embeddingClient.queryCalls()).isZero();
    }

    @Test
    void blankQueryIsRejectedBeforeEmbedding() {
        assertThatThrownBy(() -> service.search(new RagSearchRequest("  ", null, 5)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("检索内容不能为空");
        assertThat(embeddingClient.queryCalls()).isZero();
    }

    @Test
    void rejectsUnsupportedSubjectBeforeEmbedding() {
        assertThatThrownBy(() -> service.search(new RagSearchRequest("酒驾", 2, 5)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("subject 只能是 1 或 4");
        assertThat(embeddingClient.queryCalls()).isZero();
    }

    @Test
    void rejectsOverlongQueryBeforeEmbedding() {
        aiRagProperties.setMaxQueryChars(3);

        assertThatThrownBy(() -> service.search(new RagSearchRequest("1234", null, 5)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("检索内容过长");
        assertThat(embeddingClient.queryCalls()).isZero();
    }

    @Test
    void calibratedDefaultThresholdKeepsObservedDashScopeScoresAndDropsNoise() {
        RagProperties calibrated = new RagProperties();
        vectorStore.setHits(List.of(
                RecordingVectorStore.hit("question:relevant", 1, "有效证据", 0.30f),
                RecordingVectorStore.hit("question:noise", 1, "低相关噪声", 0.24f)));
        RagSearchService calibratedService = new RagSearchService(
                aiRagProperties, calibrated, embeddingClient, vectorStore);

        RagSearchResponse response = calibratedService.search(new RagSearchRequest("交通标志", 1, 5));

        assertThat(calibrated.getMinScore()).isEqualTo(0.25f);
        assertThat(response.items()).extracting(RagSearchItem::id)
                .containsExactly("question:relevant");
    }

    private static final class RecordingEmbeddingClient implements EmbeddingClient {
        private String lastQuery;
        private int queryCalls;

        @Override
        public List<List<Float>> embed(List<String> texts) {
            return texts.stream().map(text -> List.of(0.1f, 0.2f, 0.3f)).toList();
        }

        @Override
        public List<Float> embedQuery(String query) {
            queryCalls++;
            lastQuery = query;
            return List.of(0.1f, 0.2f, 0.3f);
        }

        private String lastQuery() {
            return lastQuery;
        }

        private int queryCalls() {
            return queryCalls;
        }
    }

    private static final class RecordingVectorStore implements RagVectorStore {
        private Integer lastSubject;
        private int lastLimit;
        private List<RagSearchHit> hits = List.of(
                hit("question:low", 1, "低相关题目", 0.79f),
                hit("question:other-subject", 4, "其他科目题目", 0.99f),
                hit("question:high", 1, "高相关题目", 0.91f));

        @Override
        public void ensureReady() {
        }

        @Override
        public void deleteAll(Integer subject) {
        }

        @Override
        public void deleteByIds(Collection<String> ids) {
        }

        @Override
        public void upsert(List<VectorRecord> records) {
        }

        @Override
        public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
            lastSubject = subject;
            lastLimit = limit;
            return hits;
        }

        private void setHits(List<RagSearchHit> hits) {
            this.hits = List.copyOf(hits);
        }

        private Integer lastSubject() {
            return lastSubject;
        }

        private int lastLimit() {
            return lastLimit;
        }

        private static RagSearchHit hit(String id, int subject, String content, float score) {
            KnowledgeDocument document = new KnowledgeDocument(
                    id, 1L, subject, 1, "道路交通安全", content, Map.of("sourceType", "biz_question"));
            return new RagSearchHit(
                    document.id(),
                    document.questionId(),
                    document.subject(),
                    document.qType(),
                    document.chapter(),
                    document.content(),
                    document.metadata(),
                    score);
        }
    }
}
