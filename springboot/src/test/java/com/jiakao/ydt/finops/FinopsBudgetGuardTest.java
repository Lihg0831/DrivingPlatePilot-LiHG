package com.jiakao.ydt.finops;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentService;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.ai.chatagent.HomeChatToolCatalog;
import com.jiakao.ydt.ai.chatagent.HomeChatToolExecutor;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.QuestionTutorRequest;
import com.jiakao.ydt.examai.service.QuestionSimilarityService;
import com.jiakao.ydt.examai.service.QuestionTutorCache;
import com.jiakao.ydt.examai.service.QuestionTutorService;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.OpenAiChatService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FinopsBudgetGuardTest {

    private FinopsProperties finopsProperties;
    private FinopsUsageService usageService;
    private AlertNotificationService alertService;
    private SysUserMapper userMapper;
    private FinopsBudgetGuard budgetGuard;

    @BeforeEach
    void setUp() {
        finopsProperties = new FinopsProperties();
        usageService = mock(FinopsUsageService.class);
        alertService = mock(AlertNotificationService.class);
        userMapper = mock(SysUserMapper.class);
        budgetGuard = new FinopsBudgetGuard(finopsProperties, usageService, alertService, userMapper);

        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        cfg.setTieringEnabled(1);
        cfg.setGeminiOnlyGuard(1);
        cfg.setDailyBudgetYuan(new BigDecimal("10.0000"));
        cfg.setMonthlyBudgetYuan(new BigDecimal("100.0000"));
        cfg.setSoftWarnRatio(new BigDecimal("0.8000"));
        cfg.setHardCircuitEnabled(1);
        when(usageService.getActiveConfigEntity()).thenReturn(cfg);

        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setRoleCode("ADMIN");
        admin.setStatus(1);
        when(userMapper.selectList(any())).thenReturn(List.of(admin));
    }

    @Test
    void softWarnPushesAdminAlertAndAllowsRequestWhileEmbeddingIsNeverBlocked() {
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 1),
                new BigDecimal("8.500000"),
                new BigDecimal("20.000000")));

        BudgetCheckResult warn = budgetGuard.checkBudget(FinopsFeatureCode.HOME_CHAT, "STUDENT", 10L);
        assertThat(warn.status()).isEqualTo(BudgetCheckResult.Status.SOFT_WARN);
        assertThat(warn.blocked()).isFalse();
        verify(alertService).emitSystemAlert(any());

        // Even at 999 Yuan spent, EMBEDDING is never blocked
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 1),
                new BigDecimal("999.000000"),
                new BigDecimal("999.000000")));
        BudgetCheckResult emb = budgetGuard.checkBudget(FinopsFeatureCode.EMBEDDING, "SYSTEM", null);
        assertThat(emb.blocked()).isFalse();
        assertThat(emb.status()).isEqualTo(BudgetCheckResult.Status.NORMAL);
    }

    @Test
    void hardBlockedEmitsGracefulSseFallbackInHomeChatOpenAiAndQuestionTutorWithoutException() {
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 1),
                new BigDecimal("12.000000"),
                new BigDecimal("50.000000")));

        // 1. HomeChatAgentService.streamResult
        HomeChatModelResolver homeResolver = mock(HomeChatModelResolver.class);
        ChatModel mockChatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig resolved = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://generativelanguage.googleapis.com/v1beta/openai",
                "gemini-2.5-flash",
                "AIza-test",
                "fp",
                "https://generativelanguage.googleapis.com",
                1, 1, 1, AgentModelConfigSource.GLOBAL);
        when(homeResolver.resolveChatModel(any())).thenReturn(
                new HomeChatModelResolver.ResolvedHomeChatClient(resolved, mockChatModel));

        HomeChatToolCatalog catalog = mock(HomeChatToolCatalog.class);
        when(catalog.allowedFor(any())).thenReturn(List.of());
        HomeChatToolExecutor executor = mock(HomeChatToolExecutor.class);
        HomeChatAgentService homeChatService = new HomeChatAgentService(
                homeResolver, catalog, executor, new HomeChatAgentProperties());
        ReflectionTestUtils.setField(homeChatService, "finopsBudgetGuard", budgetGuard);

        AiChatRequest req = new AiChatRequest();
        req.setMessage("科一怎么学最快？");
        List<String> homeDeltas = new ArrayList<>();
        AiChatStreamResult homeRes = homeChatService.streamResult(null, req, null, homeDeltas::add);
        assertThat(homeRes.complete()).isTrue();
        assertThat(homeRes.response().getReply()).contains("预算已达");
        assertThat(homeDeltas).isNotEmpty();
        verifyNoInteractions(mockChatModel);

        // 2. OpenAiChatService.streamResult
        OpenAiProperties openAiProps = new OpenAiProperties();
        openAiProps.setApiKey("sk-test");
        openAiProps.setChatModel("gemini-2.5-flash");
        OpenAiChatService openAiService = new OpenAiChatService(openAiProps, new ObjectMapper());
        ReflectionTestUtils.setField(openAiService, "finopsBudgetGuard", budgetGuard);

        List<String> openAiDeltas = new ArrayList<>();
        AiChatStreamResult openAiRes = openAiService.streamResult(null, req, openAiDeltas::add);
        assertThat(openAiRes.complete()).isTrue();
        assertThat(openAiRes.response().getReply()).contains("预算已达");
        assertThat(openAiDeltas).isNotEmpty();

        // 3. QuestionTutorService.streamPrepared
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        MockExamService mockExamService = mock(MockExamService.class);
        QuestionSimilarityService similarityService = mock(QuestionSimilarityService.class);
        when(similarityService.findSimilar(any(), any(), any(), any(Integer.class), any(Boolean.class), any(Long.class)))
                .thenReturn(List.of());
        QuestionTutorCache tutorCache = mock(QuestionTutorCache.class);
        when(tutorCache.get(any(), any())).thenReturn(Optional.empty());

        QuestionTutorService tutorService = new QuestionTutorService(
                new ExamAiProperties(), new AiRagProperties(), new RagProperties(),
                questionQueryService, mockExamService, similarityService, tutorCache,
                homeResolver, null, null);
        ReflectionTestUtils.setField(tutorService, "finopsBudgetGuard", budgetGuard);

        BizQuestion q = new BizQuestion();
        q.setId(101L);
        q.setSubject(1);
        q.setQType(1);
        q.setChapter("交通标志");
        q.setTitle("红灯亮时应当如何通行？");
        q.setOptionA("停止通行");
        q.setOptionB("加速通过");
        q.setAnswer("A");

        QuestionTutorService.PreparedTutorContext ctx = new QuestionTutorService.PreparedTutorContext(
                q, "B", "A", false, false, 3, false, 88L, "STUDENT", 1L);
        QuestionTutorRequest tutorReq = new QuestionTutorRequest();
        tutorReq.setQuestionId(101L);
        tutorReq.setSourceContext("WRONG_BOOK");

        List<QuestionTutorService.SseFrame> frames = new ArrayList<>();
        tutorService.streamPrepared(ctx, tutorReq, frames::add, new AtomicBoolean(false));
        assertThat(frames.stream().map(QuestionTutorService.SseFrame::event))
                .containsExactly("meta", "delta", "done");
        verify(homeResolver, never()).resolveChatModel(any());
        verify(usageService, org.mockito.Mockito.atLeast(3))
                .recordBlockedCall(any(), any(), any(), any(), any(), any(), any(), any());
    }
}
