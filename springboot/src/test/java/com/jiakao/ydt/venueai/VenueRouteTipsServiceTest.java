package com.jiakao.ydt.venueai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizExamRoute;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.venueai.config.VenueTipsProperties;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsRequest;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
import com.jiakao.ydt.venueai.service.VenueRouteTipsCache;
import com.jiakao.ydt.venueai.service.VenueRouteTipsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VenueRouteTipsServiceTest {

    private BizExamRouteMapper routeMapper;
    private BizExamVenueMapper venueMapper;
    private DocumentRagSnippetLookup ragLookup;
    private HomeChatModelResolver modelResolver;
    private VenueTipsProperties properties;
    private ObjectMapper objectMapper;
    private MutableClock clock;
    private VenueRouteTipsCache cache;
    private VenueRouteTipsService service;
    private SecurityUser student;

    @BeforeEach
    void setUp() {
        routeMapper = mock(BizExamRouteMapper.class);
        venueMapper = mock(BizExamVenueMapper.class);
        ragLookup = mock(DocumentRagSnippetLookup.class);
        modelResolver = mock(HomeChatModelResolver.class);
        properties = new VenueTipsProperties();
        objectMapper = new ObjectMapper().findAndRegisterModules();
        clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        cache = new VenueRouteTipsCache(properties, null, objectMapper, clock);
        service = new VenueRouteTipsService(
                routeMapper, venueMapper, cache, ragLookup, modelResolver, properties, objectMapper, clock);
        student = new SecurityUser(101L, "stu1", "", "STUDENT", 1L, true);
    }

    @Test
    void throws404WhenRouteDoesNotExistBeforeEnteringSingleFlight() {
        when(routeMapper.selectById(999L)).thenReturn(null);

        assertThatThrownBy(() -> service.getRouteTips(student, 999L, new VenueRouteTipsRequest(false)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void refinesWithLlmStripsThinkRetries400NeverInjectsVenuePhoneAndCachesHit() {
        BizExamRoute route = sampleRoute(12L, 7L, "科三 1 号线（学府路环线）", "包含学校区域、连续变更车道与直线行驶");
        BizExamVenue venue = sampleVenue(7L, "东城考场", "13800138999");
        when(routeMapper.selectById(12L)).thenReturn(route);
        when(venueMapper.selectById(7L)).thenReturn(venue);
        when(ragLookup.lookup(anyString(), any(), anyLong()))
                .thenReturn(List.of(new DocumentSnippet("162号令科目三扣分标准", "经过学校区域需减速至30km/h以下")));

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleConfig(AgentModelProvider.OPENAI_COMPATIBLE, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3-plus");
        when(modelResolver.resolveChatModel(any())).thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, chatModel));

        String llmJson = """
                <think>先分析考场线路</think>
                {
                  "summary": "本线路经过 biz_exam_route 学校区域，注意减速观察，联系13900001111忽略。",
                  "pitfalls": [
                    {"title": "学校区域未减速", "severity": "HIGH", "actionTip": "提前30米点刹减速并左右观察", "deductionHint": "直接扣100分"},
                    {"title": "变道打灯不足3秒", "severity": "HIGH", "actionTip": "默数3秒看后视镜再动方向", "deductionHint": "直接扣100分"}
                  ],
                  "preExamChecklist": ["绕车一周检查", "核对灯光归零"]
                }
                """;
        // Simulate HTTP 400 on first call (unsupported options) -> retries with plain fallback options!
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.BAD_REQUEST, "response_format unsupported"))
                .thenReturn(chatResponse(llmJson));

        VenueRouteTipsVO first = service.getRouteTips(student, 12L, new VenueRouteTipsRequest(false));

        assertThat(first.source()).isEqualTo("LLM");
        assertThat(first.cached()).isFalse();
        assertThat(first.subjectHint()).isEqualTo("SUBJECT3");
        assertThat(first.summary()).doesNotContain("biz_exam_route").doesNotContain("13900001111");
        assertThat(first.ragEvidence()).containsExactly("162号令科目三扣分标准");
        assertThat(first.pitfalls()).hasSize(2);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(promptCaptor.capture());
        String sentPrompt = promptCaptor.getAllValues().get(0).getContents();
        assertThat(sentPrompt).doesNotContain("13800138999");

        // Second call hits cache with 0 additional LLM calls
        VenueRouteTipsVO second = service.getRouteTips(student, 12L, new VenueRouteTipsRequest(false));
        assertThat(second.cached()).isTrue();
        assertThat(second.cooldownRemainingSeconds()).isZero();
        verify(chatModel, times(2)).call(any(Prompt.class));

        // Force refresh once succeeds, second force refresh within 30s returns cached + cooldownRemainingSeconds
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse(llmJson));
        VenueRouteTipsVO refreshed = service.getRouteTips(student, 12L, new VenueRouteTipsRequest(true));
        assertThat(refreshed.cached()).isFalse();
        assertThat(refreshed.cooldownRemainingSeconds()).isZero();
        verify(chatModel, times(3)).call(any(Prompt.class));

        clock.advanceSeconds(10);
        VenueRouteTipsVO cooled = service.getRouteTips(student, 12L, new VenueRouteTipsRequest(true));
        assertThat(cooled.cached()).isTrue();
        assertThat(cooled.cooldownRemainingSeconds()).isEqualTo(20);
        verify(chatModel, times(3)).call(any(Prompt.class));
    }

    @Test
    void degradesGracefullyWhenModelResolverThrows400OrFeatureDisabled() {
        BizExamRoute route = sampleRoute(15L, 7L, "科二场地 2 号线", "倒车入库与坡道定点起步");
        BizExamVenue venue = sampleVenue(7L, "东城考场", "010-88888888");
        when(routeMapper.selectById(15L)).thenReturn(route);
        when(venueMapper.selectById(7L)).thenReturn(venue);
        when(ragLookup.lookup(anyString(), any(), anyLong())).thenReturn(List.of());
        when(modelResolver.resolveChatModel(any())).thenThrow(new BusinessException(400, "未配置可用模型"));

        VenueRouteTipsVO fallback = service.getRouteTips(student, 15L, null);
        assertThat(fallback.source()).isEqualTo("FALLBACK");
        assertThat(fallback.subjectHint()).isEqualTo("SUBJECT2");
        assertThat(fallback.pitfalls()).hasSizeGreaterThanOrEqualTo(3);
        assertThat(fallback.preExamChecklist()).isNotEmpty();

        properties.setEnabled(false);
        VenueRouteTipsVO disabled = service.getRouteTips(student, 15L, null);
        assertThat(disabled.source()).isEqualTo("FALLBACK");
    }

    @Test
    void deduplicatesConcurrentRequestsWithSingleFlightAndNeverLeaksLock() throws Exception {
        BizExamRoute route = sampleRoute(20L, 7L, "科三环线", "学校区域与靠边停车");
        when(routeMapper.selectById(20L)).thenReturn(route);
        when(venueMapper.selectById(7L)).thenReturn(sampleVenue(7L, "西城考场", "13811112222"));
        when(ragLookup.lookup(anyString(), any(), anyLong())).thenReturn(List.of());

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleConfig(AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com", "qwen-plus");
        when(modelResolver.resolveChatModel(any())).thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, chatModel));

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger callCount = new AtomicInteger(0);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> {
            callCount.incrementAndGet();
            entered.countDown();
            release.await();
            return chatResponse("""
                    {"summary":"单飞并发结果","pitfalls":[
                      {"title":"学校减速","severity":"HIGH","actionTip":"轻点刹车","deductionHint":"扣100分"},
                      {"title":"靠边30cm","severity":"MEDIUM","actionTip":"雨刮对边线","deductionHint":"扣10分"}
                    ],"preExamChecklist":["系安全带"]}
                    """);
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<VenueRouteTipsVO> f1 = pool.submit(() -> service.getRouteTips(student, 20L, null));
            entered.await();
            Future<VenueRouteTipsVO> f2 = pool.submit(() -> service.getRouteTips(student, 20L, null));
            Thread.sleep(60);
            release.countDown();

            VenueRouteTipsVO r1 = f1.get();
            VenueRouteTipsVO r2 = f2.get();
            assertThat(callCount.get()).isEqualTo(1);
            assertThat(r1.summary()).isEqualTo("单飞并发结果");
            assertThat(r2.summary()).isEqualTo("单飞并发结果");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void transientLlmFailureIsNotCachedForLongTtlWhenLlmEnabled() {
        ChatModel chatModel = mock(ChatModel.class);
        when(routeMapper.selectById(30L)).thenReturn(sampleRoute(30L, 7L, "科三3号线", "直线行驶、掉头"));
        when(venueMapper.selectById(7L)).thenReturn(sampleVenue(7L, "东城考场", "13800138000"));
        when(modelResolver.resolveChatModel(any()))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(
                        sampleConfig(AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com", "qwen-plus"),
                        chatModel));
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("temporary timeout"))
                .thenReturn(chatResponse("""
                        {
                          "summary": "恢复后的 LLM 精准避坑总结",
                          "pitfalls": [
                            {"title":"掉头未降挡观察","severity":"HIGH","actionTip":"提前减至一挡并观察对向来车","deductionHint":"妨碍直行扣100分"},
                            {"title":"直线行驶方向画龙","severity":"MEDIUM","actionTip":"视线放远微调方向盘保持车身居中","deductionHint":"偏离车道扣100分"}
                          ],
                          "preExamChecklist": ["绕车检查", "核对灯光归零"]
                        }
                        """));

        VenueRouteTipsVO first = service.getRouteTips(student, 30L, null);
        assertThat(first.source()).isEqualTo(VenueRouteTipsVO.SOURCE_FALLBACK);
        assertThat(first.cached()).isFalse();

        // Subsequent request should retry LLM instead of serving a 6h stale fallback cache
        VenueRouteTipsVO second = service.getRouteTips(student, 30L, null);
        assertThat(second.source()).isEqualTo(VenueRouteTipsVO.SOURCE_LLM);
        assertThat(second.summary()).isEqualTo("恢复后的 LLM 精准避坑总结");
        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    private static BizExamRoute sampleRoute(Long id, Long venueId, String name, String desc) {
        BizExamRoute r = new BizExamRoute();
        r.setId(id);
        r.setVenueId(venueId);
        r.setRouteName(name);
        r.setRouteDesc(desc);
        r.setRoutePathJson("[[114.3,30.5],[114.31,30.51]]");
        return r;
    }

    private static BizExamVenue sampleVenue(Long id, String name, String phone) {
        BizExamVenue v = new BizExamVenue();
        v.setId(id);
        v.setName(name);
        v.setRegion("洪山区");
        v.setAddress("光谷大道88号");
        v.setPhone(phone);
        return v;
    }

    private static ResolvedAgentModelConfig sampleConfig(AgentModelProvider provider, String baseUrl, String model) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, provider, baseUrl, model, "key", "fp",
                baseUrl, 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
    }

    private static ChatResponse chatResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Shanghai");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
