package com.jiakao.ydt.rag;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.DocumentVectorStore;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.rag.service.RagVectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DualCollectionRagSearchTest {

    private AiRagProperties aiRag;
    private RagProperties rag;
    private RagSearchService searchService;
    private RagContextAssembler contextAssembler;

    @BeforeEach
    void setUp() {
        aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);

        rag = new RagProperties();
        rag.setMinScore(0.25f);
        rag.setTopK(5);

        EmbeddingClient embedding = new EmbeddingClient() {
            @Override
            public List<List<Float>> embed(List<String> texts) {
                return texts.stream().map(t -> List.of(0.1f, 0.2f, 0.3f)).toList();
            }

            @Override
            public List<Float> embedQuery(String query) {
                return List.of(0.1f, 0.2f, 0.3f);
            }
        };

        RagVectorStore questionStore = new RagVectorStore() {
            @Override public void ensureReady() {}
            @Override public void deleteAll(Integer subject) {}
            @Override public void deleteByIds(Collection<String> ids) {}
            @Override public void upsert(List<VectorRecord> records) {}
            @Override
            public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
                return List.of(new RagSearchHit(
                        "question:10", 10L, 1, 1, "交通标志", "题目：红圈白底代表什么？答案：禁令标志",
                        Map.of("sourceType", "biz_question"), 0.72f));
            }
        };

        DocumentVectorStore docStore = new DocumentVectorStore() {
            @Override public void ensureReady() {}
            @Override public void upsert(List<DocumentVectorRecord> records) {}
            @Override public void deleteByDocId(Long docId) {}
            @Override
            public List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit) {
                return List.of(RagSearchHit.documentHit(
                        "doc:5:chunk:0", 5L, 0, "新交规扣分手册", "TRAFFIC_LAW", 0,
                        "第 1 章 扣分标准", "酒驾一次记12分并暂扣驾驶证6个月。",
                        Map.of("sourceType", "document"), 0.89f));
            }
        };

        searchService = new RagSearchService(aiRag, rag, embedding, questionStore, docStore);
        contextAssembler = new RagContextAssembler(aiRag, rag, searchService);
    }

    @Test
    void mergesQuestionAndDocumentHitsSortedByScoreAndSupportsScopeFiltering() {
        RagSearchResponse all = searchService.search(new RagSearchRequest("酒驾扣分", 1, 5, "ALL", null));
        assertThat(all.items()).hasSize(2);
        assertThat(all.items().get(0).sourceType()).isEqualTo("DOCUMENT");
        assertThat(all.items().get(0).documentId()).isEqualTo(5L);
        assertThat(all.items().get(0).title()).isEqualTo("新交规扣分手册");
        assertThat(all.items().get(1).id()).isEqualTo("question:10");

        RagSearchResponse docOnly = searchService.search(new RagSearchRequest("酒驾扣分", null, 5, "DOCUMENT", "TRAFFIC_LAW"));
        assertThat(docOnly.items()).extracting(RagSearchItem::sourceType).containsExactly("DOCUMENT");

        RagSearchResponse qOnly = searchService.search(new RagSearchRequest("酒驾扣分", 1, 5, "QUESTION", null));
        assertThat(qOnly.items()).extracting(RagSearchItem::id).containsExactly("question:10");
    }

    @Test
    void contextAssemblerIncludesGeneralSubjectZeroDocumentHitsAndPreservesLegacyQuestionAiSourceEquality() {
        RagContextAssembler.RagContext ctx = contextAssembler.assembleForTool("科目一酒驾扣分", 1);

        assertThat(ctx.promptText()).contains("新交规扣分手册").contains("question:10");
        assertThat(ctx.sources()).hasSize(2);
        assertThat(ctx.sources().get(0).sourceType()).isEqualTo("DOCUMENT");
        assertThat(ctx.sources().get(0).documentId()).isEqualTo(5L);
        assertThat(ctx.sources().get(0).title()).isEqualTo("新交规扣分手册");
        assertThat(ctx.sources().get(1)).isEqualTo(new AiSource("question:10", 10L, 1, "交通标志", 0.72f));
    }
}
