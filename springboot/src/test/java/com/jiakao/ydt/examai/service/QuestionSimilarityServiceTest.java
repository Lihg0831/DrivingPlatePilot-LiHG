package com.jiakao.ydt.examai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.SimilarQuestionPreviewVO;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.RagVectorStore;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionSimilarityServiceTest {

    @Test
    void usesSingleBatchEmbeddingCallAppliesMinScoreAndNeverExposesAnswerInPreview() throws Exception {
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);
        RagProperties rag = new RagProperties();
        rag.setMinScore(0.30f);
        ExamAiProperties examAi = new ExamAiProperties();

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        RagVectorStore vectorStore = mock(RagVectorStore.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);

        BizQuestion s1 = question(1L, 1, 1, "高速公路", "高速公路能见度小于100米最高车速多少？");
        BizQuestion s2 = question(2L, 1, 1, "交通标志", "禁令标志通常采用什么颜色？");
        BizQuestion c3 = question(3L, 1, 1, "高速公路", "高速公路雾天能见度低于50米应如何行驶？");
        BizQuestion c4 = question(4L, 1, 1, "交通标志", "禁止通行标志的形状和颜色是什么？");
        BizQuestion c5 = question(5L, 1, 1, "安全行车", "低分干扰题");

        List<BizQuestion> pool = List.of(s1, s2, c3, c4, c5);
        when(queryService.listBySubject(1)).thenReturn(pool);

        List<Float> v1 = List.of(1.0f, 0.0f, 0.0f);
        List<Float> v2 = List.of(0.0f, 1.0f, 0.0f);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(v1, v2));
        when(vectorStore.search(eq(v1), eq(1), anyInt())).thenReturn(List.of(
                new RagSearchHit("q-1", 1L, 1, 1, "高速公路", s1.getTitle(), Map.of(), 0.99f),
                new RagSearchHit("q-3", 3L, 1, 1, "高速公路", c3.getTitle(), Map.of(), 0.78f),
                new RagSearchHit("q-5", 5L, 1, 1, "安全行车", c5.getTitle(), Map.of(), 0.20f)
        ));
        when(vectorStore.search(eq(v2), eq(1), anyInt())).thenReturn(List.of(
                new RagSearchHit("q-4", 4L, 1, 1, "交通标志", c4.getTitle(), Map.of(), 0.65f)
        ));

        QuestionSimilarityService service = new QuestionSimilarityService(
                aiRag, rag, examAi, queryService, embeddingClient, vectorStore, Clock.systemUTC());

        List<QuestionSimilarityService.SimilarMatch> matches = service.findSimilar(
                1, List.of(s1, s2), Set.of(), 2, true, 2500L);

        // Single batch embed call for both seeds
        verify(embeddingClient, times(1)).embed(anyList());
        assertThat(matches).hasSize(2);
        assertThat(matches.get(0).question().getId()).isEqualTo(3L);
        assertThat(matches.get(0).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_VECTOR);
        assertThat(matches.get(1).question().getId()).isEqualTo(4L);
        assertThat(matches.get(1).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_VECTOR);

        // Preview DTO strictly omits answer & analysis
        SimilarQuestionPreviewVO preview = SimilarQuestionPreviewVO.from(matches.get(0));
        String json = new ObjectMapper().writeValueAsString(preview);
        assertThat(json)
                .contains("\"id\":3")
                .contains("\"matchSource\":\"VECTOR\"")
                .doesNotContain("answer")
                .doesNotContain("analysis");
    }

    @Test
    void trips60SecondCircuitBreakerOnVectorErrorAndFallsBackToChapterLexical() {
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);
        RagProperties rag = new RagProperties();
        ExamAiProperties examAi = new ExamAiProperties();
        examAi.setVectorCircuitCooldownSeconds(60L);

        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-26T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        RagVectorStore vectorStore = mock(RagVectorStore.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);

        BizQuestion seed = question(10L, 1, 1, "高速路", "高速公路应急车道停车应当开启危险报警闪光灯");
        BizQuestion sameChapter = question(11L, 1, 1, "高速公路", "高速公路发生故障在应急车道停车如何摆放警告标志");
        BizQuestion unrelated = question(12L, 1, 2, "交通信号", "绿灯亮时车辆可以直行");
        when(queryService.listBySubject(1)).thenReturn(List.of(seed, sameChapter, unrelated));

        when(embeddingClient.embed(anyList())).thenThrow(new RuntimeException("Milvus/Embedding unavailable"));

        QuestionSimilarityService service = new QuestionSimilarityService(
                aiRag, rag, examAi, queryService, embeddingClient, vectorStore, mutableClock);

        // First call trips circuit and falls back to CHAPTER_LEXICAL
        List<QuestionSimilarityService.SimilarMatch> first = service.findSimilar(
                1, List.of(seed), Set.of(), 2, true, 2500L);
        assertThat(first).isNotEmpty();
        assertThat(first.get(0).question().getId()).isEqualTo(11L);
        assertThat(first.get(0).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_CHAPTER_LEXICAL);
        verify(embeddingClient, times(1)).embed(anyList());

        // Second call within 60s skips embedding entirely
        now.set(now.get().plusSeconds(30));
        List<QuestionSimilarityService.SimilarMatch> second = service.findSimilar(
                1, List.of(seed), Set.of(), 2, true, 2500L);
        assertThat(second.get(0).question().getId()).isEqualTo(11L);
        assertThat(second.get(0).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_CHAPTER_LEXICAL);
        verify(embeddingClient, times(1)).embed(anyList());

        // After 61s cooldown expires, circuit closes and vector is attempted again
        now.set(now.get().plusSeconds(35));
        org.mockito.Mockito.doReturn(List.of(List.of(1.0f, 0.0f, 0.0f)))
                .when(embeddingClient).embed(anyList());
        when(vectorStore.search(any(), eq(1), anyInt())).thenReturn(List.of(
                new RagSearchHit("q-11", 11L, 1, 1, "高速公路", sameChapter.getTitle(), Map.of(), 0.85f)
        ));

        List<QuestionSimilarityService.SimilarMatch> third = service.findSimilar(
                1, List.of(seed), Set.of(), 1, true, 2500L);
        verify(embeddingClient, times(2)).embed(anyList());
        assertThat(third.get(0).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_VECTOR);
    }

    @Test
    void allowVectorFalseSkipsEmbeddingCompletely() {
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        RagProperties rag = new RagProperties();
        ExamAiProperties examAi = new ExamAiProperties();

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        RagVectorStore vectorStore = mock(RagVectorStore.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);

        BizQuestion seed = question(1L, 1, 1, "交通标志", "黄色三角形标志表示警告含义");
        BizQuestion match = question(2L, 1, 1, "交通标志", "黄色三角形警告标志提示前方注意危险");
        BizQuestion other = question(3L, 1, 2, "安全行车", "夜间灯光使用规则");
        when(queryService.listBySubject(1)).thenReturn(List.of(seed, match, other));

        QuestionSimilarityService service = new QuestionSimilarityService(
                aiRag, rag, examAi, queryService, embeddingClient, vectorStore, Clock.systemUTC());

        List<QuestionSimilarityService.SimilarMatch> results = service.findSimilar(
                1, List.of(seed), Set.of(), 2, false, 2500L);

        verify(embeddingClient, never()).embed(anyList());
        verify(vectorStore, never()).search(any(), any(), anyInt());
        assertThat(results).hasSize(2);
        assertThat(results.get(0).question().getId()).isEqualTo(2L);
        assertThat(results.get(0).matchSource()).isEqualTo(QuestionSimilarityService.SOURCE_CHAPTER_LEXICAL);
    }

    private static BizQuestion question(Long id, int subject, int qType, String chapter, String title) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(qType);
        q.setChapter(chapter);
        q.setTitle(title);
        q.setOptionA("选项A");
        q.setOptionB("选项B");
        q.setAnswer("A");
        q.setAnalysis("严禁泄露的原解析");
        return q;
    }
}
