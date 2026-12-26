package com.jiakao.ydt.examai.service;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.QuestionTutorMetaVO;
import com.jiakao.ydt.examai.dto.QuestionTutorRequest;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.DocumentVectorStore;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.RagVectorStore;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionTutorServiceTest {

    private static final SecurityUser STUDENT = new SecurityUser(101L, "stu101", "", "STUDENT", 1L, true);

    @Test
    @SuppressWarnings("unchecked")
    void firstRoundEmitsMetaDeltaDoneStripsThinkEnablesDashScopeIncrementalAndCachesCleanText() throws Exception {
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);
        RagProperties rag = new RagProperties();
        rag.setMinScore(0.25f);

        BizQuestion q1 = question(1024L, 1, 1, "交通违法行为及处罚", "驾驶机动车占用应急车道一次记几分？", "B");
        BizQuestion q2 = question(1088L, 1, 1, "交通违法行为及处罚", "城市快速路占用应急车道记分规定？", "B");

        QuestionQueryService queryService = mock(QuestionQueryService.class);
        when(queryService.mapByIds(any())).thenReturn(Map.of(1024L, q1));
        when(queryService.listBySubject(1)).thenReturn(List.of(q1, q2));

        MockExamService mockExamService = mock(MockExamService.class);
        doNothing().when(mockExamService).validateTutorAccess(any(), anyBoolean(), anyString(), any(), any(), eq(1024L));

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        List<Float> queryVec = List.of(0.5f, 0.5f, 0.0f);
        when(embeddingClient.embedQuery(anyString())).thenReturn(queryVec);

        RagVectorStore ragVectorStore = mock(RagVectorStore.class);
        when(ragVectorStore.search(eq(queryVec), eq(1), anyInt())).thenReturn(List.of(
                new RagSearchHit("q-1088", 1088L, 1, 1, "交通违法行为及处罚", q2.getTitle(), Map.of(), 0.72f)
        ));
        DocumentVectorStore docVectorStore = mock(DocumentVectorStore.class);
        when(docVectorStore.search(eq(queryVec), eq(1), any(), anyInt())).thenReturn(List.of(
                RagSearchHit.documentHit("d-1", 10L, 1, "162号令记分办法", "LAW", 0, "第六条",
                        "驾驶机动车在高速公路或者城市快速路上违法占用应急车道行驶的，一次记6分。", Map.of(), 0.80f)
        ));

        QuestionSimilarityService similarityService = new QuestionSimilarityService(
                aiRag, rag, examAi, queryService, embeddingClient, ragVectorStore, Clock.systemUTC());
        QuestionTutorCache cache = new QuestionTutorCache(examAi, null, Clock.systemUTC());

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                chunk("<thi"),
                chunk("nk>内部推理过程</th"),
                chunk("ink>**错因纠偏**\n占用应急车道记6分。\n"),
                chunk("**速记口诀**\n应急车道乱占记6分。")
        ));

        ResolvedAgentModelConfig modelConfig = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com",
                "qwen3-plus",
                "sk-test-secret",
                "fp",
                "https://dashscope.aliyuncs.com",
                1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(45)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(modelConfig, chatModel));

        QuestionTutorService service = new QuestionTutorService(
                examAi, aiRag, rag, queryService, mockExamService,
                similarityService, cache, modelResolver, embeddingClient, docVectorStore);

        QuestionTutorRequest req = new QuestionTutorRequest();
        req.setQuestionId(1024L);
        req.setSourceContext("PRACTICE_FEEDBACK");
        req.setSessionId("sess-1");
        req.setUserAnswer("C");

        List<QuestionTutorService.SseFrame> frames = new ArrayList<>();
        service.streamTutor(STUDENT, false, req, frames::add, new AtomicBoolean(false));

        // Only 1 embedQuery call shared between doc RAG and question similarity
        verify(embeddingClient, times(1)).embedQuery(anyString());

        // Verify DashScope incrementalOutput=true and enableThinking=false
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(promptCaptor.capture());
        assertThat(promptCaptor.getValue().getOptions()).isInstanceOf(DashScopeChatOptions.class);
        DashScopeChatOptions opts = (DashScopeChatOptions) promptCaptor.getValue().getOptions();
        assertThat(opts.getIncrementalOutput()).isTrue();
        assertThat(opts.getEnableThinking()).isFalse();

        // Verify meta -> deltas -> done sequence and JSON serialization
        assertThat(frames.get(0).event()).isEqualTo("meta");
        QuestionTutorMetaVO meta = (QuestionTutorMetaVO) frames.get(0).data();
        assertThat(meta.questionId()).isEqualTo(1024L);
        assertThat(meta.isCorrect()).isFalse();
        assertThat(meta.cacheHit()).isFalse();
        assertThat(meta.ragEvidence()).hasSize(1);
        assertThat(meta.similarQuestions()).hasSize(1);
        assertThat(meta.remainingFollowUps()).isEqualTo(3);

        String metaJson = new ObjectMapper().writeValueAsString(meta);
        assertThat(metaJson).contains("\"isCorrect\":false").doesNotContain("analysis");

        String streamedText = frames.stream()
                .filter(f -> "delta".equals(f.event()))
                .map(f -> String.valueOf(((Map<String, Object>) f.data()).get("content")))
                .reduce("", String::concat);
        assertThat(streamedText).contains("**错因纠偏**").contains("**速记口诀**").doesNotContain("<think>");

        QuestionTutorService.SseFrame last = frames.get(frames.size() - 1);
        assertThat(last.event()).isEqualTo("done");
        assertThat((Map<String, Object>) last.data())
                .containsEntry("cached", false)
                .containsEntry("degraded", false)
                .containsEntry("remainingFollowUps", 3);

        // Cache now holds clean stripped text -> second call skips LLM & embedQuery completely!
        List<QuestionTutorService.SseFrame> cachedFrames = new ArrayList<>();
        service.streamTutor(STUDENT, false, req, cachedFrames::add, new AtomicBoolean(false));
        verify(chatModel, times(1)).stream(any(Prompt.class));
        verify(embeddingClient, times(1)).embedQuery(anyString());
        QuestionTutorMetaVO cachedMeta = (QuestionTutorMetaVO) cachedFrames.get(0).data();
        assertThat(cachedMeta.cacheHit()).isTrue();
        assertThat((Map<String, Object>) cachedFrames.get(cachedFrames.size() - 1).data())
                .containsEntry("cached", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void followUpTurnsEnforce3TurnCapAndRedactSensitiveText() {
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);

        BizQuestion q1 = question(1024L, 1, 1, "高速公路", "高速能见度低于50米怎么开？", "A");
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        when(queryService.mapByIds(any())).thenReturn(Map.of(1024L, q1));
        when(queryService.listBySubject(1)).thenReturn(List.of(q1));

        MockExamService mockExamService = mock(MockExamService.class);
        QuestionSimilarityService similarityService = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, Clock.systemUTC());
        QuestionTutorCache cache = new QuestionTutorCache(examAi, null, Clock.systemUTC());

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("时速不超过20公里并尽快驶离。")));
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "sk-x",
                "fp", "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(45)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, chatModel));

        QuestionTutorService service = new QuestionTutorService(
                examAi, aiRag, new RagProperties(), queryService, mockExamService,
                similarityService, cache, modelResolver, null, null);

        // Turn 3 (2 prior user turns in history) -> allowed, remaining = 0
        QuestionTutorRequest turn3 = new QuestionTutorRequest();
        turn3.setQuestionId(1024L);
        turn3.setSourceContext("WRONG_BOOK");
        turn3.setFollowUpQuestion("我的手机号13812345678，请问低于100米是多少？");
        turn3.setHistory(List.of(
                new QuestionTutorRequest.HistoryMessage("user", "追问1"),
                new QuestionTutorRequest.HistoryMessage("assistant", "回答1"),
                new QuestionTutorRequest.HistoryMessage("user", "追问2"),
                new QuestionTutorRequest.HistoryMessage("assistant", "回答2")
        ));

        List<QuestionTutorService.SseFrame> frames = new ArrayList<>();
        service.streamTutor(STUDENT, false, turn3, frames::add, new AtomicBoolean(false));
        assertThat(frames.get(frames.size() - 1).event()).isEqualTo("done");
        assertThat((Map<String, Object>) frames.get(frames.size() - 1).data())
                .containsEntry("remainingFollowUps", 0);

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(captor.capture());
        String lastMsg = captor.getValue().getInstructions()
                .get(captor.getValue().getInstructions().size() - 1).getText();
        assertThat(lastMsg).doesNotContain("13812345678").contains("[已隐藏]");

        // Turn 4 (3 prior user turns) -> rejected with EXAM_TUTOR_TURN_LIMIT error frame
        QuestionTutorRequest turn4 = new QuestionTutorRequest();
        turn4.setQuestionId(1024L);
        turn4.setSourceContext("WRONG_BOOK");
        turn4.setFollowUpQuestion("第4次追问");
        turn4.setHistory(List.of(
                new QuestionTutorRequest.HistoryMessage("user", "q1"),
                new QuestionTutorRequest.HistoryMessage("assistant", "a1"),
                new QuestionTutorRequest.HistoryMessage("user", "q2"),
                new QuestionTutorRequest.HistoryMessage("assistant", "a2"),
                new QuestionTutorRequest.HistoryMessage("user", "q3"),
                new QuestionTutorRequest.HistoryMessage("assistant", "a3")
        ));

        List<QuestionTutorService.SseFrame> errFrames = new ArrayList<>();
        service.streamTutor(STUDENT, false, turn4, errFrames::add, new AtomicBoolean(false));
        assertThat(errFrames).hasSize(1);
        assertThat(errFrames.get(0).event()).isEqualTo("error");
        assertThat((Map<String, Object>) errFrames.get(0).data())
                .containsEntry("errorCode", "EXAM_TUTOR_TURN_LIMIT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void antiCheatBlocksActiveSimulationAndHttp400RetriesWithPlainOptionsAndDegradesGracefully() {
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);

        BizQuestion q1 = question(50L, 1, 1, "交通标志", "禁鸣喇叭标志含义？", "A");
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        when(queryService.mapByIds(any())).thenReturn(Map.of(50L, q1));
        when(queryService.listBySubject(1)).thenReturn(List.of(q1));

        MockExamService mockExamService = mock(MockExamService.class);
        doThrow(new BusinessException(400,
                MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题"))
                .when(mockExamService).validateTutorAccess(any(), anyBoolean(), eq("PRACTICE_FEEDBACK"), any(), any(), eq(50L));

        QuestionSimilarityService similarityService = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, Clock.systemUTC());
        QuestionTutorCache cache = new QuestionTutorCache(examAi, null, Clock.systemUTC());

        ChatModel chatModel = mock(ChatModel.class);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "sk-x",
                "fp", "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(45)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, chatModel));

        QuestionTutorService service = new QuestionTutorService(
                examAi, aiRag, new RagProperties(), queryService, mockExamService,
                similarityService, cache, modelResolver, null, null);

        // 1. Active simulation anti-cheat -> emits error frame with EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION
        QuestionTutorRequest simReq = new QuestionTutorRequest();
        simReq.setQuestionId(50L);
        simReq.setSourceContext("PRACTICE_FEEDBACK");
        simReq.setSessionId("sim-token");
        List<QuestionTutorService.SseFrame> simFrames = new ArrayList<>();
        service.streamTutor(STUDENT, false, simReq, simFrames::add, new AtomicBoolean(false));
        assertThat(simFrames).singleElement().satisfies(f -> {
            assertThat(f.event()).isEqualTo("error");
            assertThat((Map<String, Object>) f.data())
                    .containsEntry("errorCode", MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE);
        });

        // 2. HTTP 400 unsupported option retries once with plain options and succeeds
        doNothing().when(mockExamService).validateTutorAccess(any(), anyBoolean(), eq("WRONG_BOOK"), any(), any(), eq(50L));
        AtomicInteger calls = new AtomicInteger(0);
        when(chatModel.stream(any(Prompt.class))).thenAnswer(inv -> {
            if (calls.getAndIncrement() == 0) {
                return Flux.error(new HttpClientErrorException(HttpStatus.BAD_REQUEST, "enable_thinking unsupported"));
            }
            return Flux.just(chunk("**核心考点**\n重试成功解析"));
        });

        QuestionTutorRequest wbReq = new QuestionTutorRequest();
        wbReq.setQuestionId(50L);
        wbReq.setSourceContext("WRONG_BOOK");
        List<QuestionTutorService.SseFrame> retryFrames = new ArrayList<>();
        service.streamTutor(STUDENT, false, wbReq, retryFrames::add, new AtomicBoolean(false));
        assertThat(calls.get()).isEqualTo(2);
        assertThat((Map<String, Object>) retryFrames.get(retryFrames.size() - 1).data())
                .containsEntry("degraded", false);

        // 3. Disabled switch gracefully returns deterministic Chinese fallback without calling LLM or caching
        examAi.setEnabled(false);
        QuestionTutorRequest disabledReq = new QuestionTutorRequest();
        disabledReq.setQuestionId(50L);
        disabledReq.setSourceContext("WRONG_BOOK");
        disabledReq.setUserAnswer("B");
        disabledReq.setRefresh(true);

        List<QuestionTutorService.SseFrame> fallbackFrames = new ArrayList<>();
        service.streamTutor(STUDENT, false, disabledReq, fallbackFrames::add, new AtomicBoolean(false));
        verify(chatModel, times(2)).stream(any(Prompt.class));
        assertThat(fallbackFrames.get(0).event()).isEqualTo("meta");
        String fallbackText = fallbackFrames.stream()
                .filter(f -> "delta".equals(f.event()))
                .map(f -> String.valueOf(((Map<String, Object>) f.data()).get("content")))
                .reduce("", String::concat);
        assertThat(fallbackText).contains("正确答案").contains("原解析");
        assertThat((Map<String, Object>) fallbackFrames.get(fallbackFrames.size() - 1).data())
                .containsEntry("degraded", true);
        assertThat(cache.get(50L, "B")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void realMockExamServiceClosesGuestNoSessionBackdoorAndBlocksActiveStudentSimulationOnPublicEndpoint() {
        ExamAiProperties examAi = new ExamAiProperties();
        examAi.setEnabled(false);
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);

        BizQuestion q1 = question(11L, 1, 1, "交通标志", "标志题1", "A");
        BizQuestion q2 = question(12L, 1, 1, "交通标志", "标志题2", "B");

        QuestionQueryService queryService = mock(QuestionQueryService.class);
        when(queryService.listBySubject(1)).thenReturn(List.of(q1, q2));
        when(queryService.mapByIds(any())).thenReturn(Map.of(11L, q1, 12L, q2));

        var sessionMapper = mock(com.jiakao.ydt.mapper.BizMockExamSessionMapper.class);
        com.jiakao.ydt.entity.BizMockExamSession activeSim = new com.jiakao.ydt.entity.BizMockExamSession();
        activeSim.setId(500L);
        activeSim.setUserId(101L);
        activeSim.setSubject(1);
        activeSim.setMode("SIMULATION");
        activeSim.setStatus("ACTIVE");
        activeSim.setQuestionIdsJson("[11,12]");
        activeSim.setExpiresAt(java.time.LocalDateTime.now().plusMinutes(30));
        when(sessionMapper.selectList(any())).thenReturn(List.of(activeSim));

        MockExamService realMockExamService = new MockExamService(
                queryService,
                mock(com.jiakao.ydt.mapper.BizMockExamMapper.class),
                mock(com.jiakao.ydt.mapper.BizWrongBookMapper.class),
                mock(com.jiakao.ydt.mapper.SysCoachMapper.class),
                mock(com.jiakao.ydt.mapper.SysStudentMapper.class),
                sessionMapper,
                new ObjectMapper());

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        QuestionSimilarityService similarity = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, embeddingClient, null, Clock.systemUTC());
        QuestionTutorCache cache = new QuestionTutorCache(examAi, null, Clock.systemUTC());

        QuestionTutorService service = new QuestionTutorService(
                examAi, aiRag, new RagProperties(), queryService, realMockExamService,
                similarity, cache, null, embeddingClient, null);

        // 1. Guest EXAM_RESULT without sessionId -> strictly rejected (no backdoor)
        QuestionTutorRequest noSession = new QuestionTutorRequest();
        noSession.setQuestionId(11L);
        noSession.setSourceContext("EXAM_RESULT");
        List<QuestionTutorService.SseFrame> noSessionFrames = new ArrayList<>();
        service.streamTutor(null, true, noSession, noSessionFrames::add, new AtomicBoolean(false));
        assertThat(noSessionFrames).singleElement().satisfies(f -> {
            assertThat(f.event()).isEqualTo("error");
            assertThat((Map<String, Object>) f.data()).containsEntry("errorCode", "EXAM_SESSION_NOT_FOUND");
        });

        // 2. Authenticated STUDENT hitting /public/stream while in active SIMULATION -> blocked!
        var guestStart = new com.jiakao.ydt.dto.MockStartRequest();
        guestStart.setSubject(1);
        guestStart.setMode("RANDOM");
        guestStart.setQuestionCount(2);
        var started = realMockExamService.start(null, guestStart);
        var submit = new com.jiakao.ydt.dto.MockSubmitRequest();
        submit.setSessionId(started.getSessionId());
        submit.setSubject(1);
        submit.setDurationSec(60);
        submit.setAnswers(started.getQuestions().stream().map(q -> {
            var a = new com.jiakao.ydt.dto.MockSubmitRequest.AnswerItem();
            a.setQuestionId(q.getId());
            a.setUserAnswer("A");
            return a;
        }).toList());
        realMockExamService.submitGuest(submit);

        QuestionTutorRequest studentBypass = new QuestionTutorRequest();
        studentBypass.setQuestionId(11L);
        studentBypass.setSourceContext("EXAM_RESULT");
        studentBypass.setSessionId(started.getSessionId());
        List<QuestionTutorService.SseFrame> bypassFrames = new ArrayList<>();
        service.streamTutor(STUDENT, true, studentBypass, bypassFrames::add, new AtomicBoolean(false));
        assertThat(bypassFrames).singleElement().satisfies(f -> {
            assertThat(f.event()).isEqualTo("error");
            assertThat((Map<String, Object>) f.data())
                    .containsEntry("errorCode", MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE);
        });

        // 3. True anonymous guest with valid SUBMITTED sessionId -> succeeds with 0 embeddings
        List<QuestionTutorService.SseFrame> guestOk = new ArrayList<>();
        service.streamTutor(null, true, studentBypass, guestOk::add, new AtomicBoolean(false));
        assertThat(guestOk.get(0).event()).isEqualTo("meta");
        assertThat(guestOk.get(guestOk.size() - 1).event()).isEqualTo("done");
        verify(embeddingClient, never()).embedQuery(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentVectorMetaLookupsDoNotDeadlockAndFollowUpSkipsVectorEmbedding() throws Exception {
        ExamAiProperties examAi = new ExamAiProperties();
        examAi.setMetaRagTimeoutMs(1500);
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);
        RagProperties rag = new RagProperties();
        rag.setMinScore(0.25f);

        BizQuestion q1 = question(1024L, 1, 1, "交通违法行为及处罚", "驾驶机动车占用应急车道一次记几分？", "B");
        BizQuestion q2 = question(1088L, 1, 1, "交通违法行为及处罚", "城市快速路占用应急车道记分规定？", "B");

        QuestionQueryService queryService = mock(QuestionQueryService.class);
        when(queryService.mapByIds(any())).thenReturn(Map.of(1024L, q1));
        when(queryService.listBySubject(1)).thenReturn(List.of(q1, q2));

        MockExamService mockExamService = mock(MockExamService.class);
        doNothing().when(mockExamService).validateTutorAccess(any(), anyBoolean(), anyString(), any(), any(), eq(1024L));

        EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
        List<Float> queryVec = List.of(0.5f, 0.5f, 0.0f);
        when(embeddingClient.embedQuery(anyString())).thenReturn(queryVec);

        RagVectorStore ragVectorStore = mock(RagVectorStore.class);
        when(ragVectorStore.search(eq(queryVec), eq(1), anyInt())).thenReturn(List.of(
                new RagSearchHit("q-1088", 1088L, 1, 1, "交通违法行为及处罚", q2.getTitle(), Map.of(), 0.72f)
        ));
        DocumentVectorStore docVectorStore = mock(DocumentVectorStore.class);
        when(docVectorStore.search(eq(queryVec), eq(1), any(), anyInt())).thenReturn(List.of(
                RagSearchHit.documentHit("d-1", 10L, 1, "162号令", "LAW", 0, "第六条",
                        "占用应急车道记6分。", Map.of(), 0.80f)
        ));

        QuestionSimilarityService similarityService = new QuestionSimilarityService(
                aiRag, rag, examAi, queryService, embeddingClient, ragVectorStore, Clock.systemUTC());
        QuestionTutorCache cache = new QuestionTutorCache(examAi, null, Clock.systemUTC());

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.stream(any(Prompt.class))).thenAnswer(inv -> Flux.just(chunk("解析正文")));
        ResolvedAgentModelConfig modelConfig = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.example.com/v1", "qwen-plus", "sk-test", "fp",
                "https://api.example.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(45)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(modelConfig, chatModel));

        QuestionTutorService service = new QuestionTutorService(
                examAi, aiRag, rag, queryService, mockExamService,
                similarityService, cache, modelResolver, embeddingClient, docVectorStore);
        try {
            // 3 concurrent calls > metaExecutor corePoolSize(2) must all succeed without self-deadlock
            java.util.concurrent.ExecutorService callers = java.util.concurrent.Executors.newFixedThreadPool(3);
            try {
                java.util.concurrent.CountDownLatch startGate = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<QuestionTutorMetaVO>> futures = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    final String ans = i == 0 ? "A" : (i == 1 ? "C" : "D");
                    futures.add(callers.submit(() -> {
                        startGate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                        QuestionTutorRequest r = new QuestionTutorRequest();
                        r.setQuestionId(1024L);
                        r.setSourceContext("PRACTICE_FEEDBACK");
                        r.setSessionId("sess-" + ans);
                        r.setUserAnswer(ans);
                        r.setRefresh(true);
                        List<QuestionTutorService.SseFrame> frames = new ArrayList<>();
                        service.streamTutor(STUDENT, false, r, frames::add, new AtomicBoolean(false));
                        return (QuestionTutorMetaVO) frames.get(0).data();
                    }));
                }
                startGate.countDown();
                for (var f : futures) {
                    QuestionTutorMetaVO meta = f.get(5, java.util.concurrent.TimeUnit.SECONDS);
                    assertThat(meta.ragEvidence()).hasSize(1);
                    assertThat(meta.similarQuestions()).hasSize(1);
                }
                assertThat(similarityService.isVectorCircuitOpen()).isFalse();
            } finally {
                callers.shutdownNow();
            }

            // Follow-up turn must skip remote embedQuery completely
            int embedsBeforeFollowUp = org.mockito.Mockito.mockingDetails(embeddingClient).getInvocations().size();
            QuestionTutorRequest followUp = new QuestionTutorRequest();
            followUp.setQuestionId(1024L);
            followUp.setSourceContext("WRONG_BOOK");
            followUp.setUserAnswer("C");
            followUp.setFollowUpQuestion("城市快速路也一样吗？");
            List<QuestionTutorService.SseFrame> fuFrames = new ArrayList<>();
            service.streamTutor(STUDENT, false, followUp, fuFrames::add, new AtomicBoolean(false));
            assertThat(fuFrames.get(fuFrames.size() - 1).event()).isEqualTo("done");
            int embedsAfterFollowUp = org.mockito.Mockito.mockingDetails(embeddingClient).getInvocations().size();
            assertThat(embedsAfterFollowUp).isEqualTo(embedsBeforeFollowUp);
        } finally {
            service.destroy();
        }
    }

    private static ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static BizQuestion question(Long id, int subject, int qType, String chapter, String title, String answer) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(qType);
        q.setChapter(chapter);
        q.setTitle(title);
        q.setOptionA("记3分");
        q.setOptionB("记6分");
        q.setOptionC("记9分");
        q.setOptionD("记12分");
        q.setAnswer(answer);
        q.setAnalysis("原解析内容：占用应急车道一次记6分。");
        return q;
    }
}
