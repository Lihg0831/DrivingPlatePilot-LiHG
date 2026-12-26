package com.jiakao.ydt.ai.chatagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.copilot.service.HomeChatActionCardDeriver;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HomeChatAgentServiceTest {

    private HomeChatModelResolver modelResolver;
    private HomeChatToolCatalog toolCatalog;
    private HomeChatReadRepository readRepository;
    private HomeChatToolExecutor toolExecutor;
    private HomeChatAgentProperties properties;
    private ChatModel chatModel;
    private HomeChatAgentService service;

    @BeforeEach
    void setUp() {
        modelResolver = mock(HomeChatModelResolver.class);
        toolCatalog = new HomeChatToolCatalog();
        readRepository = mock(HomeChatReadRepository.class);
        properties = new HomeChatAgentProperties();
        properties.setAgentEnabled(true);
        properties.setMaxToolRounds(2);
        properties.setMaxTotalToolCalls(4);
        properties.setMaxTokens(1500);
        properties.setRequestTimeoutSeconds(30);
        toolExecutor = new HomeChatToolExecutor(toolCatalog, readRepository, properties, new ObjectMapper());
        chatModel = mock(ChatModel.class);

        ResolvedAgentModelConfig config = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1",
                "deepseek-chat",
                "sk-test",
                "fp-test",
                "https://api.deepseek.com",
                1,
                2,
                1,
                AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(any(Duration.class)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(config, chatModel));

        service = new HomeChatAgentService(modelResolver, toolCatalog, toolExecutor, properties);
    }

    @AfterEach
    void tearDown() {
        toolExecutor.destroy();
    }

    @Test
    void streamsDirectlyOnFirstRoundWhenNoToolCallsOccurWithoutRagOrStatus() {
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                textChunk("科目一满分100分，"),
                textChunk("90分及以上合格。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("科目一多少分及格？");
        req.setTurnId("turn-direct");

        List<String> statuses = new ArrayList<>();
        List<String> deltas = new ArrayList<>();
        AiChatStreamResult result = service.streamResult(null, req, statuses::add, deltas::add);

        assertThat(result.complete()).isTrue();
        assertThat(statuses).isEmpty();
        assertThat(deltas).containsExactly("科目一满分100分，", "90分及以上合格。");
        assertThat(result.response().getReply()).isEqualTo("科目一满分100分，90分及以上合格。");
        assertThat(result.response().getModel()).isEqualTo("deepseek-chat");
        assertThat(result.response().getRoleCode()).isEqualTo("GUEST");
        assertThat(result.response().getDataSources()).isEmpty();
        assertThat(result.response().getCapabilities()).doesNotContain(AiChatResponse.CAPABILITY_RAG_UNAVAILABLE);
        verifyNoInteractions(readRepository);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(promptCaptor.capture());
        ToolCallingChatOptions opts = (ToolCallingChatOptions) promptCaptor.getValue().getOptions();
        assertThat(opts.getMaxTokens()).isEqualTo(1500);
        assertThat(opts.getInternalToolExecutionEnabled()).isFalse();
        assertThat(opts.getToolCallbacks()).hasSize(3); // GUEST gets exactly 3 public tools
    }

    @Test
    void executesReadOnlyToolRoundEmitsChineseStatusAndStreamsFinalReplyWithDataSources() {
        SecurityUser student = new SecurityUser(77L, "stu77", "", "STUDENT", 1L, true);
        when(readRepository.execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text(
                        "{\"subject\":\"科目一\",\"wrongQuestionCount\":6,\"topWeakChapters\":{\"交通标志\":4}}"));

        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("c1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{\"subject\":1}")))))
                .thenReturn(Flux.just(
                        textChunk("你目前科目一有 6 道错题，"),
                        textChunk("其中交通标志章节错了 4 道。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("看看我最近的科目一错题");
        req.setSubject(1);
        req.setTurnId("turn-tool-1");

        List<String> statuses = new ArrayList<>();
        List<String> deltas = new ArrayList<>();
        AiChatStreamResult result = service.streamResult(student, req, statuses::add, deltas::add);

        assertThat(result.complete()).isTrue();
        assertThat(statuses).containsExactly("正在查询你的错题本记录…");
        assertThat(deltas).containsExactly("你目前科目一有 6 道错题，", "其中交通标志章节错了 4 道。");
        assertThat(result.response().getDataSources()).containsExactly("个人错题本");
        assertThat(result.response().getRoleCode()).isEqualTo("STUDENT");
        assertThat(result.response().getCapabilities()).doesNotContain(AiChatResponse.CAPABILITY_RAG_UNAVAILABLE);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).stream(promptCaptor.capture());
        List<Prompt> prompts = promptCaptor.getAllValues();
        assertThat(prompts.get(1).getInstructions())
                .anySatisfy(msg -> assertThat(msg).isInstanceOf(ToolResponseMessage.class));
    }

    @Test
    void removesToolCallbacksOnFinalRoundWhenMaxToolRoundsReached() {
        SecurityUser student = new SecurityUser(78L, "stu78", "", "STUDENT", 1L, true);
        when(readRepository.execute(any(), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text("{\"ok\":true}"));

        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("r1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}")))))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("r2", "function", HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS, "{}")))))
                .thenReturn(Flux.just(textChunk("综合错题与模考结果，建议优先复习薄弱章节。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("全面分析我的备考情况");
        AiChatStreamResult result = service.streamResult(student, req, s -> {}, d -> {});

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getReply()).contains("综合错题与模考结果");
        assertThat(result.response().getDataSources()).containsExactly("个人错题本", "模拟考试记录");

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(3)).stream(captor.capture());
        ToolCallingChatOptions finalRoundOpts = (ToolCallingChatOptions) captor.getAllValues().get(2).getOptions();
        assertThat(finalRoundOpts.getToolCallbacks()).isEmpty();
    }

    @Test
    void propagatesRagSourcesAndMarksRagUnavailableOnlyWhenKnowledgeToolFails() {
        AiSource src = new AiSource("doc-1", 201L, 1, "交通标志", 0.91f);
        when(readRepository.execute(eq(HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE), any(), any(), any(), any()))
                .thenReturn(new HomeChatReadRepository.ReadResult("证据文本", List.of(src), false))
                .thenReturn(new HomeChatReadRepository.ReadResult("{\"ragUnavailable\":true}", List.of(), true));

        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("k1", "function", HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE, "{\"query\":\"超速\"}")))))
                .thenReturn(Flux.just(textChunk("根据题库解析，超速按比例扣分。")))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("k2", "function", HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE, "{\"query\":\"酒驾\"}")))))
                .thenReturn(Flux.just(textChunk("酒驾直接吊销驾驶证。")));

        AiChatRequest req1 = new AiChatRequest();
        req1.setMessage("高速超速怎么扣分？");
        AiChatResponse res1 = service.chat(null, req1);
        assertThat(res1.getSources()).containsExactly(src);
        assertThat(res1.getDataSources()).containsExactly("题库法规知识");
        assertThat(res1.getCapabilities()).doesNotContain(AiChatResponse.CAPABILITY_RAG_UNAVAILABLE);

        AiChatRequest req2 = new AiChatRequest();
        req2.setMessage("酒驾怎么处罚？");
        AiChatResponse res2 = service.chat(null, req2);
        assertThat(res2.getSources()).isEmpty();
        assertThat(res2.getCapabilities()).contains(AiChatResponse.CAPABILITY_RAG_UNAVAILABLE);
    }

    @Test
    void rejectsDisabledUserEarlyWithoutCallingModel() {
        SecurityUser disabled = new SecurityUser(88L, "disabled", "", "STUDENT", 1L, false);
        AiChatRequest req = new AiChatRequest();
        req.setMessage("看看我的错题");
        req.setTurnId("turn-disabled");

        AiChatStreamResult result = service.streamResult(disabled, req, s -> {}, d -> {});

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getRoleCode()).isEqualTo("UNKNOWN");
        assertThat(result.response().getReply()).contains("未被授权");
        verifyNoInteractions(chatModel);
    }

    @Test
    void resetsRoundZeroPreambleBeforeToolRoundAndSanitizesLiveDeltas() {
        SecurityUser student = new SecurityUser(79L, "stu79", "", "STUDENT", 1L, true);
        when(readRepository.execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text("{\"wrongQuestionCount\":3}"));

        // Round 0 emits preamble then tool call; Round 1 fails -> must NOT treat Round-0 preamble as partial answer!
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(
                        textChunk("好的，我来帮你查一下。"),
                        toolChunk(List.of(new AssistantMessage.ToolCall("p1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}")))))
                .thenReturn(Flux.error(new RuntimeException("upstream error")));

        AiChatRequest req1 = new AiChatRequest();
        req1.setMessage("查我的错题");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.streamResult(student, req1, s -> {}, d -> {}))
                .isInstanceOf(com.jiakao.ydt.common.exception.BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用");

        // Live deltas must sanitize phone numbers, table names, and internal tool names
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                textChunk("联系13812345678，查询biz_wrong_book和get_my_wrong_book。")));
        List<String> liveDeltas = new ArrayList<>();
        AiChatRequest req2 = new AiChatRequest();
        req2.setMessage("说明");
        AiChatStreamResult res2 = service.streamResult(student, req2, s -> {}, liveDeltas::add);

        String streamed = String.join("", liveDeltas);
        assertThat(streamed).doesNotContain("13812345678").doesNotContain("biz_wrong_book").doesNotContain("get_my_wrong_book");
        assertThat(res2.response().getReply()).doesNotContain("13812345678").doesNotContain("biz_wrong_book").doesNotContain("get_my_wrong_book");
    }

    @Test
    void disposesReactorSubscriptionWhenInterruptedMidStream() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean disposed = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.CountDownLatch subscribed = new java.util.concurrent.CountDownLatch(1);
        Flux<ChatResponse> slowFlux = Flux.<ChatResponse>never()
                .doOnSubscribe(s -> subscribed.countDown())
                .doOnCancel(() -> disposed.set(true));
        when(chatModel.stream(any(Prompt.class))).thenReturn(slowFlux);

        AiChatRequest req = new AiChatRequest();
        req.setMessage("慢响应测试");
        java.util.concurrent.atomic.AtomicReference<Throwable> thrown = new java.util.concurrent.atomic.AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                service.streamResult(null, req, s -> {}, d -> {});
            } catch (Throwable ex) {
                thrown.set(ex);
            }
        });
        worker.start();
        assertThat(subscribed.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        worker.interrupt();
        worker.join(2000);

        assertThat(disposed.get()).isTrue();
        assertThat(thrown.get()).isInstanceOf(com.jiakao.ydt.common.exception.BusinessException.class);
    }

    @Test
    void retriesOnceWhenPreChunkTransientIoErrorOccursAndSucceedsOnSecondAttempt() {
        WebClientRequestException staleConnError = new WebClientRequestException(
                new IOException("HTTP/1.1 header parser received no bytes"),
                HttpMethod.POST,
                URI.create("https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"),
                HttpHeaders.EMPTY);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.error(staleConnError))
                .thenReturn(Flux.just(textChunk("最近模考均值92分，"), textChunk("可以预约正式考试。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("我最近的模拟考成绩怎么样，能约正式考试吗？");
        req.setTurnId("turn-retry-io");

        List<String> deltas = new ArrayList<>();
        AiChatStreamResult result = service.streamResult(null, req, s -> {}, deltas::add);

        assertThat(result.complete()).isTrue();
        assertThat(deltas).containsExactly("最近模考均值92分，", "可以预约正式考试。");
        assertThat(result.response().getReply()).isEqualTo("最近模考均值92分，可以预约正式考试。");
        verify(chatModel, times(2)).stream(any(Prompt.class));
    }

    @Test
    void retriesOnceOnTransient503BeforeAnyChunkAndFailsFastOn401() {
        WebClientResponseException serviceUnavailable = WebClientResponseException.create(
                503, "Service Unavailable", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.error(serviceUnavailable))
                .thenReturn(Flux.just(textChunk("恢复正常。")));

        AiChatRequest req1 = new AiChatRequest();
        req1.setMessage("测试瞬时 503 重试");
        AiChatStreamResult res1 = service.streamResult(null, req1, s -> {}, d -> {});

        assertThat(res1.complete()).isTrue();
        assertThat(res1.response().getReply()).isEqualTo("恢复正常。");
        verify(chatModel, times(2)).stream(any(Prompt.class));

        WebClientResponseException unauthorized = WebClientResponseException.create(
                401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
        ChatModel freshModel = mock(ChatModel.class);
        when(freshModel.stream(any(Prompt.class))).thenReturn(Flux.error(unauthorized));
        ResolvedAgentModelConfig config = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1",
                "deepseek-chat",
                "sk-test",
                "fp-test",
                "https://api.deepseek.com",
                1,
                2,
                1,
                AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(any(Duration.class)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(config, freshModel));

        AiChatRequest req2 = new AiChatRequest();
        req2.setMessage("测试 401 快速失败");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.streamResult(null, req2, s -> {}, d -> {}))
                .isInstanceOf(com.jiakao.ydt.common.exception.BusinessException.class)
                .hasMessage("AI 服务暂时不可用，请稍后重试");
        verify(freshModel, times(1)).stream(any(Prompt.class));
    }

    @Test
    void doesNotRetryWhenTransientErrorOccursAfterDeltaWasAlreadyEmitted() {
        Flux<ChatResponse> partialThenDrop = Flux.concat(
                Flux.just(textChunk("前半句已输出")),
                Flux.error(new IOException("Connection reset")));
        when(chatModel.stream(any(Prompt.class))).thenReturn(partialThenDrop);

        AiChatRequest req = new AiChatRequest();
        req.setMessage("测试半截中断不重试");
        List<String> deltas = new ArrayList<>();
        AiChatStreamResult result = service.streamResult(null, req, s -> {}, deltas::add);

        assertThat(result.complete()).isFalse();
        assertThat(result.response().isRetryable()).isTrue();
        assertThat(result.response().getReply()).isEqualTo("前半句已输出");
        assertThat(deltas).containsExactly("前半句已输出");
        verify(chatModel, times(1)).stream(any(Prompt.class));
    }

    @Test
    void systemPromptAndWrongBookToolGuardPracticalSubjectsAgainstTheoryWrongBookAndFabricatedCoachLogs() {
        SecurityUser student = new SecurityUser(88L, "stu88", "", "STUDENT", 1L, true);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                textChunk("倒车入库压线主要源于后视镜基准点偏差与打方向时机过早或过晚。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("倒库压线和坡停熄火的具体问题有哪些？");
        req.setTurnId("turn-practical");

        service.streamResult(student, req, s -> {}, d -> {});

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(promptCaptor.capture());
        String sysText = promptCaptor.getValue().getInstructions().get(0).getText();
        assertThat(sysText)
                .contains("科目一、科目四理论")
                .contains("科目二、科目三")
                .contains("严禁虚构");

        HomeChatToolDefinition wrongBookDef = toolCatalog.find(HomeChatToolCatalog.GET_MY_WRONG_BOOK).orElseThrow();
        assertThat(wrongBookDef.description())
                .contains("仅限科目一、科目四理论")
                .contains("科目二、科目三");
    }

    @Test
    void attachesDerivedActionCardsFromSideChannelAndIncludesPromptSynergyInstruction() {
        HomeChatActionCardDeriver deriver = mock(HomeChatActionCardDeriver.class);
        HomeChatAgentService serviceWithCards = new HomeChatAgentService(
                modelResolver, toolCatalog, toolExecutor, properties, deriver);

        SchoolPublicCardVO school = new SchoolPublicCardVO();
        school.setId(1L);
        school.setName("星辰驾校");
        when(readRepository.execute(eq(HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS), any(), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.withSchools("{\"schools\":[{\"name\":\"星辰驾校\"}]}", List.of(school)));

        AiActionCardVO expectedCard = AiActionCardVO.schoolCompare(
                "为你整理了 1 家在营驾校横向对比", "副标题",
                List.of(new AiActionCardVO.SchoolOption(
                        1L, "星辰驾校", "武汉", java.math.BigDecimal.valueOf(3200), java.math.BigDecimal.valueOf(3500),
                        java.math.BigDecimal.valueOf(4.9), 10L, List.of("教学耐心"), List.of(), "口碑优良")));
        when(deriver.derive(eq(null), eq("推荐武汉驾校"), eq(null), any(HomeChatToolContext.class)))
                .thenAnswer(inv -> {
                    HomeChatToolContext ctx = inv.getArgument(3);
                    assertThat(ctx.queriedSchools()).hasSize(1);
                    return List.of(expectedCard);
                });

        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(toolChunk(List.of(
                        new AssistantMessage.ToolCall("s1", "function", HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS, "{\"city\":\"武汉\"}")))))
                .thenReturn(Flux.just(textChunk("为你筛选了星辰驾校，可在下方卡片直接对比或预选报名。")));

        AiChatRequest req = new AiChatRequest();
        req.setMessage("推荐武汉驾校");
        req.setTurnId("turn-cards-1");

        AiChatStreamResult result = serviceWithCards.streamResult(null, req, s -> {}, d -> {});

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getActionCards()).hasSize(1);
        assertThat(result.response().getActionCards().get(0).getType()).isEqualTo(AiActionCardVO.TYPE_SCHOOL_COMPARE);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).stream(promptCaptor.capture());
        String sysText = promptCaptor.getAllValues().get(0).getInstructions().get(0).getText();
        assertThat(sysText).contains("确认卡片");
    }

    private static ChatResponse textChunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse toolChunk(List<AssistantMessage.ToolCall> calls) {
        AssistantMessage msg = AssistantMessage.builder()
                .content("")
                .properties(Map.of())
                .toolCalls(calls)
                .build();
        return new ChatResponse(List.of(new Generation(msg)));
    }
}
