package com.jiakao.ydt.feedbackai;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.event.PlatformFeedbackSubmittedEvent;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackReplyMapper;
import com.jiakao.ydt.feedbackai.config.FeedbackCopilotProperties;
import com.jiakao.ydt.feedbackai.dto.FeedbackClusterVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftRequest;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackTriageRequest;
import com.jiakao.ydt.feedbackai.event.FeedbackTriageEventListener;
import com.jiakao.ydt.feedbackai.service.FeedbackAiTriageService;
import com.jiakao.ydt.feedbackai.service.FeedbackClusterCatalog;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FeedbackAiTriageServiceTest {

    private BizPlatformFeedbackMapper feedbackMapper;
    private BizPlatformFeedbackReplyMapper replyMapper;
    private FeedbackCopilotProperties properties;
    private AgentModelResolver modelResolver;
    private AgentModelClientCache clientCache;
    private DocumentRagSnippetLookup ragLookup;
    private ObjectMapper objectMapper;
    private Clock fixedClock;
    private SecurityUser admin;

    @BeforeAll
    static void initMybatisLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                BizPlatformFeedback.class);
    }

    @BeforeEach
    void setUp() {
        feedbackMapper = mock(BizPlatformFeedbackMapper.class);
        replyMapper = mock(BizPlatformFeedbackReplyMapper.class);
        properties = new FeedbackCopilotProperties();
        properties.setEnabled(true);
        properties.setLlmEnabled(true);
        properties.setTriageCooldownSeconds(20);
        modelResolver = mock(AgentModelResolver.class);
        clientCache = mock(AgentModelClientCache.class);
        ragLookup = mock(DocumentRagSnippetLookup.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        fixedClock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneId.of("Asia/Shanghai"));
        admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
    }

    @Test
    void ruleTriageRedactsPiiAndMapsToClosedClusterCatalog() {
        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, null, null, null, null, objectMapper, fixedClock, Runnable::run);

        BizPlatformFeedback fb = sampleFeedback(101L, "STUDENT", "TEACHING_SERVICE", "NORMAL",
                "教练乱收费还态度恶劣", "我要向12315投诉，联系我 13800138000，看 biz_enrollment 表记录");
        FeedbackAiTriageService.TriageResult result = svc.computeRuleTriage(fb);

        assertThat(result.sentiment()).isEqualTo(FeedbackAiTriageVO.SENTIMENT_ANGRY);
        assertThat(result.aiUrgency()).isEqualTo(FeedbackAiTriageVO.URGENCY_CRITICAL);
        assertThat(result.clusterKey()).isIn(FeedbackClusterCatalog.allowedKeysForCategory("TEACHING_SERVICE"));
        assertThat(result.summary())
                .doesNotContain("13800138000")
                .doesNotContain("biz_enrollment");
        assertThat(FeedbackAiTriageVO.computeUrgencyMismatch("NORMAL", result.aiUrgency())).isTrue();
    }

    @Test
    void onSubmittedWritesRuleFirstThenRunsOptimisticAsyncLlmAndListenerSwallowsErrors() {
        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleModelConfig();
        when(modelResolver.resolve(Roles.ADMIN)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        <think>分析中</think>
                        {"sentiment":"FRUSTRATED","aiUrgency":"HIGH","clusterKey":"自由造词:乱写","summary":"学员反映约考名额异常，手机号13912345678需脱敏"}
                        """)))));

        BizPlatformFeedback fb = sampleFeedback(201L, "STUDENT", "EXAM_BOOKING", "NORMAL",
                "科目二约考名额一直失败", "提示名额异常无法报考");
        when(feedbackMapper.selectById(201L)).thenReturn(fb);

        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, modelResolver, clientCache, null, null,
                objectMapper, fixedClock, Runnable::run);
        svc.onFeedbackSubmitted(new PlatformFeedbackSubmittedEvent(
                201L, "STUDENT", "EXAM_BOOKING", "NORMAL", LocalDateTime.now()));

        // Both initial rule update and optimistic async LLM update must use LambdaUpdateWrapper (null entity)
        verify(feedbackMapper, times(2)).update(isNull(), any());

        // Listener must never propagate exceptions
        FeedbackAiTriageService throwingSvc = mock(FeedbackAiTriageService.class);
        doThrow(new RuntimeException("db glitch")).when(throwingSvc).onFeedbackSubmitted(any());
        FeedbackTriageEventListener listener = new FeedbackTriageEventListener(throwingSvc);
        assertThatCode(() -> listener.onFeedbackSubmitted(new PlatformFeedbackSubmittedEvent(
                202L, "STUDENT", "EXAM_BOOKING", "NORMAL", LocalDateTime.now())))
                .doesNotThrowAnyException();
    }

    @Test
    void listClustersLazilyBackfillsHistoricalUntriagedRowsAndRanksByOpenCount() {
        BizPlatformFeedback legacy = sampleFeedback(301L, "STUDENT", "QUESTION_AI", "NORMAL",
                "题目解析有笔误", "第 10 题年份写旧了");
        legacy.setStatus("SUBMITTED");
        legacy.setCreateTime(LocalDateTime.of(2026, 12, 25, 10, 0));

        BizPlatformFeedback triaged = sampleFeedback(302L, "STUDENT", "QUESTION_AI", "URGENT",
                "另一题解析错误", "162号令新规解析没更新");
        triaged.setStatus("IN_PROGRESS");
        triaged.setAiClusterKey("QUESTION_AI:题目解析纠错");
        triaged.setAiUrgency("HIGH");
        triaged.setCreateTime(LocalDateTime.of(2026, 12, 26, 10, 0));

        when(feedbackMapper.selectList(any())).thenReturn(List.of(triaged, legacy));

        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, null, null, null, null, objectMapper, fixedClock, Runnable::run);
        List<FeedbackClusterVO> clusters = svc.listClusters(30, 6);

        assertThat(clusters).hasSize(1);
        assertThat(clusters.get(0).clusterKey()).isEqualTo("QUESTION_AI:题目解析纠错");
        assertThat(clusters.get(0).openCount()).isEqualTo(2);
        assertThat(clusters.get(0).totalCount()).isEqualTo(2);
        verify(feedbackMapper, times(1)).update(isNull(), any());
    }

    @Test
    void manualForceRefreshHonorsAtomicCooldownAndRejectsNonAdmin() {
        SecurityUser student = new SecurityUser(10L, "stu", "", Roles.STUDENT, 1L, true);
        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, null, null, null, null, objectMapper, fixedClock, Runnable::run);

        assertThatThrownBy(() -> svc.triageFeedback(student, 401L, new FeedbackTriageRequest(true)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        BizPlatformFeedback fb = sampleFeedback(401L, "COACH", "SCHEDULE_TRAINING", "NORMAL",
                "排班同步异常", "今天预约时段未同步");
        when(feedbackMapper.selectById(401L)).thenReturn(fb);
        when(feedbackMapper.selectList(any())).thenReturn(List.of());

        FeedbackAiTriageVO first = svc.triageFeedback(admin, 401L, new FeedbackTriageRequest(true));
        assertThat(first.cooldownRemainingSeconds()).isZero();
        assertThat(first.clusterKey()).isEqualTo("SCHEDULE_TRAINING:排班同步异常");

        FeedbackAiTriageVO second = svc.triageFeedback(admin, 401L, new FeedbackTriageRequest(true));
        assertThat(second.cooldownRemainingSeconds()).isEqualTo(20);
    }

    @Test
    void replyDraftSanitizesContextSnapshotIntegratesRagAndFallsBackWhenModelResolveFails() {
        when(modelResolver.resolve(Roles.ADMIN)).thenThrow(new BusinessException(400, "no key"));
        when(ragLookup.lookup(any(), isNull(), anyLong()))
                .thenReturn(List.of(new DocumentSnippet("162号令题库勘误规范", "发现题目解析偏差可于 24 小时内修正")));

        BizPlatformFeedback fb = sampleFeedback(501L, "STUDENT", "QUESTION_AI", "URGENT",
                "科目一限速题解析偏差", "我的电话 13800138000，希望尽快核查");
        fb.setContextSnapshotJson("{\"schoolId\":9,\"schoolName\":\"蓝天驾校\",\"displayName\":\"学员13800138000\"}");
        fb.setAiUrgency("HIGH");
        when(feedbackMapper.selectById(501L)).thenReturn(fb);
        when(replyMapper.selectList(any())).thenReturn(List.of());
        when(feedbackMapper.selectList(any())).thenReturn(List.of());

        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, modelResolver, clientCache, null, ragLookup,
                objectMapper, fixedClock, Runnable::run);

        FeedbackReplyDraftVO draft = svc.generateReplyDraft(admin, 501L, new FeedbackReplyDraftRequest("EMPATHETIC"));
        assertThat(draft.source()).isEqualTo(FeedbackReplyDraftVO.SOURCE_RULE);
        assertThat(draft.draftText()).doesNotContain("13800138000").contains("抱歉");
        assertThat(draft.suggestedStatus()).isEqualTo("IN_PROGRESS");
        assertThat(draft.ragEvidence()).hasSize(1);
        assertThat(draft.checkPoints()).isNotEmpty();

        // Also verify LLM prompt strips raw schoolId, phone, and real displayName (王建国) from contextSnapshotJson
        fb.setContextSnapshotJson("{\"schoolId\":9,\"schoolName\":\"蓝天驾校\",\"displayName\":\"王建国\",\"phone\":\"13800138000\"}");
        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleModelConfig();
        doReturn(cfg).when(modelResolver).resolve(Roles.ADMIN);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("{\"draftText\":\"您好，我们已核查您反馈的科目一限速题解析问题，正在教研复核中。\",\"suggestedStatus\":\"IN_PROGRESS\",\"checkPoints\":[\"核对题号与162号令原文\"]}")))));

        FeedbackReplyDraftVO llmDraft = svc.generateReplyDraft(admin, 501L, new FeedbackReplyDraftRequest("OFFICIAL"));
        assertThat(llmDraft.source()).isEqualTo(FeedbackReplyDraftVO.SOURCE_LLM);
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        String promptText = promptCaptor.getValue().getContents();
        assertThat(promptText)
                .doesNotContain("13800138000")
                .doesNotContain("schoolId")
                .doesNotContain("displayName")
                .doesNotContain("王建国")
                .contains("所属驾校")
                .contains("蓝天驾校");
    }

    @Test
    void truncatesSubSecondTimestampForMysqlDatetimeAndEnforcesCooldownOnRuleNonForceTriage() {
        // P0 #1: clock with .850s sub-second nanos must be truncated to whole seconds
        Clock fractionalClock = Clock.fixed(Instant.parse("2026-12-26T12:00:05.850Z"), ZoneId.of("Asia/Shanghai"));
        FeedbackAiTriageService svc = new FeedbackAiTriageService(
                feedbackMapper, replyMapper, properties, null, null, null, null, objectMapper, fractionalClock, Runnable::run);

        BizPlatformFeedback fb = sampleFeedback(601L, "STUDENT", "EXAM_BOOKING", "NORMAL",
                "约考名额异常", "无法预约科目二");
        when(feedbackMapper.selectById(601L)).thenReturn(fb);
        when(feedbackMapper.selectList(any())).thenReturn(List.of());

        FeedbackAiTriageVO first = svc.triageFeedback(admin, 601L, new FeedbackTriageRequest(false));
        assertThat(first.triagedAt()).isNotNull();
        assertThat(first.triagedAt().getNano()).isZero();
        assertThat(first.triagedAt().getSecond()).isEqualTo(5);
        assertThat(first.cooldownRemainingSeconds()).isZero();

        // P1 #2: repeat forceRefresh=false while still SOURCE_RULE must also be guarded by 20s cooldown
        FeedbackAiTriageVO second = svc.triageFeedback(admin, 601L, new FeedbackTriageRequest(false));
        assertThat(second.cooldownRemainingSeconds()).isEqualTo(20);
    }

    private static BizPlatformFeedback sampleFeedback(
            Long id, String role, String category, String urgency, String title, String content) {
        BizPlatformFeedback fb = new BizPlatformFeedback();
        fb.setId(id);
        fb.setSubmitterUserId(10L);
        fb.setSubmitterRole(role);
        fb.setCategory(category);
        fb.setUrgency(urgency);
        fb.setTitle(title);
        fb.setContent(content);
        fb.setStatus("SUBMITTED");
        fb.setCreateTime(LocalDateTime.of(2026, 12, 26, 11, 0));
        return fb;
    }

    private static ResolvedAgentModelConfig sampleModelConfig() {
        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://example.com/v1",
                "qwen-plus",
                "sk-test-key",
                "fp",
                "https://example.com",
                1,
                1,
                1,
                AgentModelConfigSource.ROLE);
    }
}
