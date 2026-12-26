package com.jiakao.ydt.reviewinsight;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.alert.event.CoachReviewSubmittedEvent;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.config.ReviewInsightProperties;
import com.jiakao.ydt.reviewinsight.dto.CoachInsightBriefVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.dto.WorkspaceReviewInsightVO;
import com.jiakao.ydt.reviewinsight.entity.BizAiReviewInsight;
import com.jiakao.ydt.reviewinsight.event.ReviewInsightEventListener;
import com.jiakao.ydt.reviewinsight.mapper.BizAiReviewInsightMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightLlmRefiner;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.reviewinsight.service.ReviewLexiconAnalyzer;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReviewInsightServiceTest {

    private BizAiReviewInsightMapper insightMapper;
    private BizReviewMapper reviewMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private ReviewLexiconAnalyzer lexiconAnalyzer;
    private ReviewInsightLlmRefiner llmRefiner;
    private ReviewInsightProperties properties;
    private ObjectMapper objectMapper;
    private MutableClock clock;
    private ReviewInsightService service;

    @BeforeAll
    static void initMybatisPlusTables() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "review-insight-service-test");
        assistant.setCurrentNamespace(ReviewInsightServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiReviewInsight.class);
        TableInfoHelper.initTableInfo(assistant, BizReview.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @BeforeEach
    void setUp() {
        insightMapper = mock(BizAiReviewInsightMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        lexiconAnalyzer = new ReviewLexiconAnalyzer();
        llmRefiner = mock(ReviewInsightLlmRefiner.class);
        properties = new ReviewInsightProperties();
        objectMapper = new ObjectMapper().findAndRegisterModules();
        clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new ReviewInsightService(
                insightMapper, reviewMapper, schoolMapper, coachMapper, userMapper,
                lexiconAnalyzer, llmRefiner, properties, objectMapper, clock, Runnable::run);
    }

    @Test
    void coldStartPublicInsightPersistsDeterministicBaselineAndTriggersSingleFlightLlmRefinement() {
        when(schoolMapper.selectById(1L)).thenReturn(school(1L, "光谷星辰驾校", 1));
        List<BizReview> reviews = List.of(
                review(1L, 1L, 10L, 5, 5, "教学耐心讲解清晰"),
                review(2L, 1L, 10L, 4, 5, "约车响应快，周末稍微排队"));
        when(reviewMapper.selectList(any())).thenReturn(reviews);
        when(insightMapper.selectOne(any())).thenReturn(null);
        when(llmRefiner.refine(eq("SCHOOL"), any(), eq(reviews))).thenReturn(Optional.of(
                new ReviewInsightLlmRefiner.RefinedResult(
                        "学员认可教学耐心与约车效率，周末略有排队。",
                        List.of(new InsightTagVO("教学耐心", 1), new InsightTagVO("服务细致", null)),
                        List.of(new InsightTagVO("周末排队", null)),
                        "qwen-plus")));

        ReviewInsightVO vo = service.getPublicInsight("SCHOOL", 1L);

        assertThat(vo.status()).isEqualTo("READY");
        assertThat(vo.reviewCount()).isEqualTo(2);
        assertThat(vo.aiGenerated()).isFalse(); // immediate deterministic response on cold start

        ArgumentCaptor<BizAiReviewInsight> upsertCaptor = ArgumentCaptor.forClass(BizAiReviewInsight.class);
        verify(insightMapper, times(2)).upsertInsight(upsertCaptor.capture());
        assertThat(upsertCaptor.getAllValues().get(0).getAiGenerated()).isEqualTo(0);
        assertThat(upsertCaptor.getAllValues().get(1).getAiGenerated()).isEqualTo(1);
        assertThat(upsertCaptor.getAllValues().get(1).getModelName()).isEqualTo("qwen-plus");
        verify(llmRefiner, times(1)).refine(eq("SCHOOL"), any(), eq(reviews));
    }

    @Test
    void singleFlightLockDeduplicatesConcurrentAsyncRefinementsForSameTarget() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        ReviewInsightService asyncService = new ReviewInsightService(
                insightMapper, reviewMapper, schoolMapper, coachMapper, userMapper,
                lexiconAnalyzer, llmRefiner, properties, objectMapper, clock, pool);
        try {
            when(schoolMapper.selectById(2L)).thenReturn(school(2L, "东湖驾校", 1));
            List<BizReview> reviews = List.of(
                    review(1L, 2L, 11L, 5, 5, "教练耐心讲解细致"),
                    review(2L, 2L, 11L, 5, 5, "场地大车况新"));
            when(reviewMapper.selectList(any())).thenReturn(reviews);
            when(insightMapper.selectOne(any())).thenReturn(null);

            CountDownLatch llmEntered = new CountDownLatch(1);
            CountDownLatch releaseLlm = new CountDownLatch(1);
            AtomicInteger llmCalls = new AtomicInteger();
            when(llmRefiner.refine(eq("SCHOOL"), any(), any())).thenAnswer(inv -> {
                llmCalls.incrementAndGet();
                llmEntered.countDown();
                releaseLlm.await(3, TimeUnit.SECONDS);
                return Optional.of(new ReviewInsightLlmRefiner.RefinedResult(
                        "口碑优良", List.of(new InsightTagVO("教学耐心", 1)), List.of(), "qwen-plus"));
            });

            asyncService.getPublicInsight("SCHOOL", 2L);
            assertThat(llmEntered.await(2, TimeUnit.SECONDS)).isTrue();
            // Concurrent second & third requests while first LLM refinement is still in flight
            asyncService.getPublicInsight("SCHOOL", 2L);
            asyncService.getPublicInsight("SCHOOL", 2L);
            releaseLlm.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(3, TimeUnit.SECONDS)).isTrue();

            assertThat(llmCalls.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void publicBatchReturnsActiveTargetsWithZeroLlmCalls() {
        when(schoolMapper.selectBatchIds(any())).thenReturn(List.of(
                school(1L, "活跃驾校", 1),
                school(2L, "停用驾校", 0)));
        when(insightMapper.selectList(any())).thenReturn(List.of());
        when(reviewMapper.selectList(any())).thenReturn(List.of(
                review(1L, 1L, 10L, 5, 5, "教学耐心，收费透明")));

        Map<Long, ReviewInsightVO> batch = service.getPublicBatch("SCHOOL", List.of(1L, 2L, 1L));

        assertThat(batch).containsOnlyKeys(1L);
        assertThat(batch.get(1L).status()).isEqualTo("READY");
        assertThat(batch.get(1L).pros()).extracting(InsightTagVO::label).contains("教学耐心", "收费透明");
        verifyNoInteractions(llmRefiner);
    }

    @Test
    void schoolWorkspaceSeparatesHighlightAndAttentionCoachesMutuallyExclusivelyWithZeroBatchLlm() {
        SecurityUser schoolAdmin = new SecurityUser(20L, "school1", "", "SCHOOL", 1L, true);
        when(schoolMapper.selectById(1L)).thenReturn(school(1L, "星辰驾校", 1));
        when(insightMapper.selectOne(any())).thenReturn(null);
        when(insightMapper.selectList(any())).thenReturn(List.of());

        // 4 coaches in school 1:
        // coach 101: enabled, avg 4.8, no cons -> highlight
        // coach 102: enabled, avg 4.5, HAS con ("约车排队久") -> attention (mutually exclusive!)
        // coach 103: enabled, avg 3.0, no text -> attention (avg < 4.0)
        // coach 104: enabled, 0 reviews -> excluded
        // coach 105: disabled (status=0), avg 5.0 -> excluded
        when(coachMapper.selectList(any())).thenReturn(List.of(
                coach(101L, 1001L, 1L),
                coach(102L, 1002L, 1L),
                coach(103L, 1003L, 1L),
                coach(104L, 1004L, 1L),
                coach(105L, 1005L, 1L)));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(
                user(1001L, "张教练", 1),
                user(1002L, "李教练", 1),
                user(1003L, "王教练", 1),
                user(1004L, "赵教练", 1),
                user(1005L, "停用教练", 0)));

        BizReview r1 = review(1L, 1L, 101L, 5, 5, "教学耐心讲解清晰");
        BizReview r2 = review(2L, 1L, 102L, 4, 5, "讲解细致，就是周末约车排队久");
        BizReview r3 = review(3L, 1L, 103L, 3, 3, "");
        BizReview r4 = review(4L, 1L, 105L, 5, 5, "非常好");
        when(reviewMapper.selectList(any())).thenReturn(List.of(r1, r2, r3, r4));

        // Disable LLM for this test to assert coach list never invokes LLM anyway
        properties.setLlmEnabled(false);

        WorkspaceReviewInsightVO ws = service.getWorkspaceInsight(schoolAdmin);

        assertThat(ws.primary().targetType()).isEqualTo("SCHOOL");
        assertThat(ws.primary().targetId()).isEqualTo(1L);
        assertThat(ws.highlightCoaches()).extracting(CoachInsightBriefVO::coachId).containsExactly(101L);
        assertThat(ws.attentionCoaches()).extracting(CoachInsightBriefVO::coachId).containsExactly(103L, 102L);
        assertThat(ws.highlightCoaches().get(0).topTags()).contains("教学耐心");
        assertThat(ws.attentionCoaches().stream()
                .filter(c -> c.coachId().equals(102L)).findFirst().orElseThrow().topTags())
                .contains("约车排队久");
        verifyNoInteractions(llmRefiner);
    }

    @Test
    void manualRefreshHonors30SecondCooldownWithoutCallingLlmDuringCooldown() {
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        List<BizReview> reviews = List.of(
                review(1L, 1L, 10L, 5, 5, "教学耐心，约车响应快"),
                review(2L, 1L, 10L, 4, 4, "场地很大车况新"));
        when(reviewMapper.selectList(any())).thenReturn(reviews);
        AtomicReference<BizAiReviewInsight> stored = new AtomicReference<>();
        when(insightMapper.upsertInsight(any())).thenAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return 1;
        });
        when(insightMapper.selectOne(any())).thenAnswer(inv -> stored.get());
        when(llmRefiner.refine(eq("PLATFORM"), any(), eq(reviews))).thenReturn(Optional.of(
                new ReviewInsightLlmRefiner.RefinedResult(
                        "全平台口碑稳健。",
                        List.of(new InsightTagVO("教学耐心", 1)),
                        List.of(),
                        "qwen-plus")));

        // 1st refresh executes synchronously
        WorkspaceReviewInsightVO first = service.refreshWorkspaceInsight(admin);
        assertThat(first.cooldownRemainingSeconds()).isZero();
        assertThat(first.primary().aiGenerated()).isTrue();
        assertThat(first.primary().summaryText()).isEqualTo("全平台口碑稳健。");
        verify(llmRefiner, times(1)).refine(eq("PLATFORM"), any(), eq(reviews));

        // 2nd refresh 10 seconds later returns cached data with cooldownRemainingSeconds=20 and 0 new LLM calls
        clock.advanceSeconds(10);
        WorkspaceReviewInsightVO second = service.refreshWorkspaceInsight(admin);
        assertThat(second.cooldownRemainingSeconds()).isEqualTo(20);
        assertThat(second.primary().summaryText()).isEqualTo("全平台口碑稳健。");
        verify(llmRefiner, times(1)).refine(eq("PLATFORM"), any(), eq(reviews));

        // 3rd refresh after 31 total seconds runs LLM again
        clock.advanceSeconds(21);
        WorkspaceReviewInsightVO third = service.refreshWorkspaceInsight(admin);
        assertThat(third.cooldownRemainingSeconds()).isZero();
        verify(llmRefiner, times(2)).refine(eq("PLATFORM"), any(), eq(reviews));
    }

    @Test
    void llmRefinerResolvesRoleModelClampedTo10sAndFallsBackToHomeChatAndStripsThinkAndRedactsPii() {
        AgentModelResolver agentResolver = mock(AgentModelResolver.class);
        AgentModelClientCache clientCache = mock(AgentModelClientCache.class);
        HomeChatModelResolver homeResolver = mock(HomeChatModelResolver.class);
        ChatModel chatModel = mock(ChatModel.class);

        properties.setLlmTimeoutMs(25_000L); // exceeds 10s -> must be clamped <= 10_000ms for 0-retry
        ResolvedAgentModelConfig schoolCfg = new ResolvedAgentModelConfig(
                AgentModelScope.SCHOOL, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "sk-secret", "fp",
                "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.ROLE);
        when(agentResolver.resolve("SCHOOL")).thenReturn(schoolCfg);
        when(clientCache.getOrCreate(eq(schoolCfg), any(Duration.class))).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("<think>internal reasoning</think>```json\n"
                        + "{\"summaryText\":\"学员认可教学耐心，联系13900139000\",\"pros\":[\"教学耐心\",\"态度温和\"],\"cons\":[\"周末排队\"]}\n"
                        + "```")))));

        ReviewInsightLlmRefiner refiner = new ReviewInsightLlmRefiner(
                agentResolver, clientCache, homeResolver, properties, objectMapper);
        List<BizReview> reviews = List.of(
                review(1L, 1L, 10L, 5, 5, "教练很有耐心，电话13800138000"),
                review(2L, 1L, 10L, 4, 4, "教学耐心，周末稍微排队"));
        ReviewLexiconAnalyzer.AnalysisResult baseline = lexiconAnalyzer.analyze("SCHOOL", 1L, reviews);

        Optional<ReviewInsightLlmRefiner.RefinedResult> refined = refiner.refine("SCHOOL", baseline, reviews);

        assertThat(refined).isPresent();
        assertThat(refined.get().summaryText()).doesNotContain("<think>").doesNotContain("13900139000");
        // Matched lexicon tag keeps real count, new LLM tag has count=null
        assertThat(refined.get().pros()).anySatisfy(tag -> {
            assertThat(tag.label()).isEqualTo("教学耐心");
            assertThat(tag.count()).isEqualTo(2);
        });
        assertThat(refined.get().pros()).anySatisfy(tag -> {
            assertThat(tag.label()).isEqualTo("态度温和");
            assertThat(tag.count()).isNull();
        });

        ArgumentCaptor<Duration> timeoutCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(clientCache).getOrCreate(eq(schoolCfg), timeoutCaptor.capture());
        assertThat(timeoutCaptor.getValue().toMillis()).isLessThanOrEqualTo(10_000L);

        // Prompt must NOT contain student phone number
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        assertThat(promptCaptor.getValue().getContents()).doesNotContain("13800138000");

        // When AgentModelResolver throws, explicitly falls back to HomeChatModelResolver
        when(agentResolver.resolve("ADMIN")).thenThrow(new RuntimeException("no admin key"));
        ResolvedAgentModelConfig homeCfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-home", "fp2",
                "https://api.deepseek.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(homeResolver.resolveChatModel(any(Duration.class)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(homeCfg, chatModel));

        Optional<ReviewInsightLlmRefiner.RefinedResult> fallbackRes = refiner.refine("PLATFORM", baseline, reviews);
        assertThat(fallbackRes).isPresent();
        assertThat(fallbackRes.get().modelName()).isEqualTo("deepseek-chat");
        verify(homeResolver).resolveChatModel(any(Duration.class));
    }

    @Test
    void reviewEventListenerDeclaresAfterCommitAndRefreshesSchoolCoachAndPlatform() throws Exception {
        Method m = ReviewInsightEventListener.class.getMethod("onCoachReviewSubmitted", CoachReviewSubmittedEvent.class);
        TransactionalEventListener ann = m.getAnnotation(TransactionalEventListener.class);
        assertThat(ann).isNotNull();
        assertThat(ann.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(ann.fallbackExecution()).isTrue();

        ReviewInsightService svcMock = mock(ReviewInsightService.class);
        ReviewInsightEventListener listener = new ReviewInsightEventListener(svcMock, properties, Runnable::run);
        CoachReviewSubmittedEvent event = new CoachReviewSubmittedEvent(99L, 1L, 10L, 5, 5, "很好");
        listener.onCoachReviewSubmitted(event);

        verify(svcMock, atLeastOnce()).handleReviewSubmitted(event);
    }

    @Test
    void featureFlagDisabledReturnsEmptyInsightWithoutDbOrLlmCalls() {
        properties.setEnabled(false);
        ReviewInsightVO vo = service.getPublicInsight("SCHOOL", 1L);
        assertThat(vo.status()).isEqualTo("EMPTY");
        verifyNoInteractions(reviewMapper, insightMapper, llmRefiner);
    }

    @Test
    void rejectedAsyncSubmissionReleasesSingleFlightLockSoLaterCallsCanStillRefine() {
        SysSchool school = school(1L, "星辰驾校", 1);
        when(schoolMapper.selectById(1L)).thenReturn(school);
        List<BizReview> reviews = List.of(
                review(1L, 1L, 10L, 5, 5, "教练耐心讲解清楚"),
                review(2L, 1L, 10L, 4, 4, "场地不错约车快"));
        when(reviewMapper.selectList(any())).thenReturn(reviews);
        when(insightMapper.selectOne(any())).thenReturn(null);
        when(insightMapper.upsertInsight(any())).thenReturn(1);

        java.util.concurrent.atomic.AtomicInteger submitCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.Executor flakyExecutor = task -> {
            if (submitCount.incrementAndGet() == 1) {
                throw new java.util.concurrent.RejectedExecutionException("queue full");
            }
            task.run();
        };
        ReviewInsightService flakyService = new ReviewInsightService(
                insightMapper, reviewMapper, schoolMapper, coachMapper, userMapper,
                lexiconAnalyzer, llmRefiner, properties, objectMapper, clock, flakyExecutor);

        when(llmRefiner.refine(eq("SCHOOL"), any(), eq(reviews))).thenReturn(Optional.of(
                new ReviewInsightLlmRefiner.RefinedResult("口碑稳健", List.of(new InsightTagVO("教学耐心", 1)), List.of(), "qwen-plus")));

        // 1st call rejected -> lock must be released, never leaked
        flakyService.getPublicInsight("SCHOOL", 1L);
        verify(llmRefiner, never()).refine(any(), any(), any());

        // 2nd call acquires single-flight lock and refines
        flakyService.getPublicInsight("SCHOOL", 1L);
        verify(llmRefiner, times(1)).refine(eq("SCHOOL"), any(), eq(reviews));
    }

    @Test
    void getPlatformInsightReadOnlyPerformsZeroDbWritesAndZeroLlmCalls() {
        List<BizReview> reviews = List.of(
                review(1L, 1L, 10L, 5, 5, "教学耐心细致，收费透明"),
                review(2L, 2L, 20L, 4, 4, "练车场地宽敞"));
        when(reviewMapper.selectList(any())).thenReturn(reviews);
        when(insightMapper.selectOne(any())).thenReturn(null);

        ReviewInsightVO vo = service.getPlatformInsightReadOnly();

        assertThat(vo.targetType()).isEqualTo("PLATFORM");
        assertThat(vo.targetId()).isEqualTo(0L);
        assertThat(vo.reviewCount()).isEqualTo(2);
        assertThat(vo.aiGenerated()).isFalse();
        verify(insightMapper, never()).upsertInsight(any());
        verify(llmRefiner, never()).refine(any(), any(), any());
    }

    private static SysSchool school(Long id, String name, int status) {
        SysSchool s = new SysSchool();
        s.setId(id);
        s.setName(name);
        s.setStatus(status);
        return s;
    }

    private static SysCoach coach(Long id, Long userId, Long schoolId) {
        SysCoach c = new SysCoach();
        c.setId(id);
        c.setUserId(userId);
        c.setSchoolId(schoolId);
        return c;
    }

    private static SysUser user(Long id, String nickname, int status) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setNickname(nickname);
        u.setStatus(status);
        return u;
    }

    private static BizReview review(Long id, Long schoolId, Long coachId, int schoolStars, int coachStars, String content) {
        BizReview r = new BizReview();
        r.setId(id);
        r.setSchoolId(schoolId);
        r.setCoachId(coachId);
        r.setSchoolStars(schoolStars);
        r.setCoachStars(coachStars);
        r.setContent(content);
        r.setCreateTime(LocalDateTime.of(2026, 12, 26, 10, 0));
        return r;
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        private MutableClock(Instant initial, ZoneId zone) {
            this.current = initial;
            this.zone = zone;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(current, zone);
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
