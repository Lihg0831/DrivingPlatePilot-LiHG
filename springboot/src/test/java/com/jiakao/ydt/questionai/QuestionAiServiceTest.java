package com.jiakao.ydt.questionai;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.service.QuestionSimilarityService;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.questionai.config.QuestionCopilotProperties;
import com.jiakao.ydt.questionai.dto.BatchAnalysisDraftRequest;
import com.jiakao.ydt.questionai.dto.QuestionAnalysisDraftVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistRequest;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditRequest;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO;
import com.jiakao.ydt.questionai.dto.QuestionSnapshotVO;
import com.jiakao.ydt.questionai.service.QuestionAiService;
import com.jiakao.ydt.questionai.service.QuestionTextDuplicateScorer;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionAiServiceTest {

    private BizQuestionMapper questionMapper;
    private QuestionQueryService questionQueryService;
    private QuestionTextDuplicateScorer duplicateScorer;
    private QuestionCopilotProperties properties;
    private RagProperties ragProperties;
    private QuestionSimilarityService similarityService;
    private DocumentRagSnippetLookup ragLookup;
    private AgentModelResolver modelResolver;
    private AgentModelClientCache clientCache;
    private ObjectMapper objectMapper;
    private Clock fixedClock;

    @BeforeEach
    void setUp() {
        questionMapper = mock(BizQuestionMapper.class);
        questionQueryService = mock(QuestionQueryService.class);
        duplicateScorer = new QuestionTextDuplicateScorer();
        properties = new QuestionCopilotProperties();
        ragProperties = new RagProperties();
        similarityService = mock(QuestionSimilarityService.class);
        ragLookup = mock(DocumentRagSnippetLookup.class);
        modelResolver = mock(AgentModelResolver.class);
        clientCache = mock(AgentModelClientCache.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        fixedClock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    @Test
    void getQuestionSnapshotPreservesNullableFieldsAndReturns404WhenMissing() {
        BizQuestion q = buildQuestion(10L, 1, 2, "红灯亮时可以右转弯吗？", "正确", "错误", null, null, "A", null, "交通信号");
        q.setImageUrl(null);
        when(questionMapper.selectById(10L)).thenReturn(q);
        when(questionMapper.selectById(999L)).thenReturn(null);

        QuestionAiService svc = createService();
        QuestionSnapshotVO snap = svc.getQuestionSnapshot(10L);
        assertThat(snap.id()).isEqualTo(10L);
        assertThat(snap.optionC()).isNull();
        assertThat(snap.imageUrl()).isNull();
        assertThat(snap.hasFormatAnomaly()).isFalse();

        assertThatThrownBy(() -> svc.getQuestionSnapshot(999L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void assistCombinesSentinelVectorAndTextDuplicatesAndParsesMismatchAudit() {
        BizQuestion vecCand = buildQuestion(20L, 1, 1, "高速公路最低时速是多少？", "60", "70", "80", "90", "A", "解析足够长十个字以上", "高速公路");
        BizQuestion txtCand = buildQuestion(21L, 1, 1, "高速公路最高车速不得超过120km/h？", "是", "否", null, null, "A", "解析足够长十个字以上", "高速公路");
        BizQuestion lexicalNoise = buildQuestion(22L, 1, 1, "完全不相关的题干", "A", "B", null, null, "A", "解析足够长十个字以上", "高速公路");

        when(questionQueryService.listBySubject(1)).thenReturn(List.of(vecCand, txtCand, lexicalNoise));
        when(questionQueryService.chapters(1)).thenReturn(List.of("高速公路", "subject", "交通信号"));
        when(similarityService.findSimilar(eq(1), any(), any(), anyInt(), anyBoolean(), anyLong(), any()))
                .thenReturn(List.of(
                        new QuestionSimilarityService.SimilarMatch(vecCand, 0.88, QuestionSimilarityService.SOURCE_VECTOR, -1L),
                        // Lexical match from QuestionSimilarityService must be ignored in favor of pure-text scorer
                        new QuestionSimilarityService.SimilarMatch(lexicalNoise, 0.95, QuestionSimilarityService.SOURCE_CHAPTER_LEXICAL, -1L)));

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleConfig();
        when(modelResolver.resolve(Roles.ADMIN)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), eq(Duration.ofMillis(8_000L)))).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        {"suggestedAnalysis":"依据162号令，高速公路小型载客汽车最高车速不得超过120km/h，因此正确答案为A。","suggestedChapter":"高速","answerAudit":{"status":"MISMATCH","suggestedAnswer":"A","reason":"当前标答B与限速规定相反"}}
                        """)))));

        QuestionAiService svc = createService();
        QuestionAssistVO vo = svc.assist(new QuestionAssistRequest(
                null, 1, 2, "高速公路最高车速不得超过120km/h？", "正确", "错误", null, null, "B", null, null));

        assertThat(vo.source()).isEqualTo(QuestionAssistVO.SOURCE_LLM);
        assertThat(vo.suggestedChapter()).isEqualTo("高速公路"); // Normalized from alias "高速"
        assertThat(vo.answerAudit().status()).isEqualTo(QuestionAssistVO.AnswerAuditVO.STATUS_MISMATCH);
        assertThat(vo.answerAudit().suggestedAnswer()).isEqualTo("A");
        assertThat(vo.duplicateCandidates()).extracting(QuestionAssistVO.DuplicateCandidateVO::id)
                .containsExactly(21L, 20L);
        assertThat(vo.duplicateCandidates()).noneMatch(c -> c.id().equals(22L));

        // Verify virtual seed used sentinel ID -1L
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<BizQuestion>> seedsCaptor = ArgumentCaptor.forClass(List.class);
        verify(similarityService).findSimilar(eq(1), seedsCaptor.capture(), any(), anyInt(), eq(true), anyLong(), any());
        assertThat(seedsCaptor.getValue().get(0).getId()).isEqualTo(-1L);
    }

    @Test
    void auditUsesBoundedSqlPaginationWithoutCallingListBySubjectAndDetectsAllFourDimensions() {
        BizQuestion qMissing = buildQuestion(1L, 1, 1, "高速公路应急车道停车规定？", "可以", "不得", "随意", "看情况", "B", "", "高速");
        BizQuestion qFormat = buildQuestion(2L, 1, 1, "单选题却缺少选项且答案错误", "仅A项", null, null, null, "AB", "这是一条超过十个字符的有效解析文本", "subject");
        BizQuestion qDup = buildQuestion(3L, 1, 1, "高速公路应急车道停车规定！", "可以", "不得", "随意", "看情况", "B", "这是一条超过十个字符的有效解析文本", "高速公路");

        Page<BizQuestion> mockPage = new Page<>(1, 2000, false);
        mockPage.setRecords(List.of(qMissing, qFormat, qDup));
        when(questionMapper.selectCount(any())).thenReturn(3L);
        when(questionMapper.selectPage(any(), any())).thenReturn(mockPage);
        when(questionQueryService.chapters(any())).thenReturn(List.of("高速公路", "交通信号"));

        QuestionAiService svc = createService();
        QuestionAuditVO audit = svc.audit(new QuestionAuditRequest(null));

        verify(questionQueryService, never()).listBySubject(any());
        assertThat(audit.scannedCount()).isEqualTo(3);
        assertThat(audit.truncated()).isFalse();
        assertThat(audit.missingAnalysisCount()).isEqualTo(1);
        assertThat(audit.dirtyChapterCount()).isEqualTo(2); // "高速" alias + "subject" dirty token
        assertThat(audit.formatAnomalyCount()).isEqualTo(1);
        assertThat(audit.duplicatePairCount()).isEqualTo(1);
        assertThat(audit.healthScore()).isBetween(0, 99);
        assertThat(audit.formatAnomalyItems().get(0).snapshot().hasFormatAnomaly()).isTrue();
    }

    @Test
    void batchAnalysisDraftsEnforcesMaxTenUsesFixedItemTimeoutAndNeverWritesDb() {
        QuestionAiService svc = createService();

        // > 10 rejected
        List<Long> eleven = LongStream.rangeClosed(1, 11).boxed().toList();
        assertThatThrownBy(() -> svc.batchAnalysisDrafts(new BatchAnalysisDraftRequest(eleven)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        BizQuestion q1 = buildQuestion(101L, 1, 2, "夜间会车应当改用近光灯", "正确", "错误", null, null, "A", null, "安全行车与文明驾驶");
        q1.setImageUrl("https://cdn.example.com/img1.png");
        BizQuestion q2 = buildQuestion(102L, 1, 1, "格式异常的单选题", "只有A", null, null, null, "Z", "", "subject");
        when(questionMapper.selectBatchIds(List.of(101L, 102L))).thenReturn(List.of(q1, q2));
        when(questionQueryService.chapters(any())).thenReturn(List.of("安全行车与文明驾驶"));

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleConfig();
        when(modelResolver.resolve(Roles.ADMIN)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), eq(Duration.ofMillis(6_000L)))).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("{\"suggestedAnalysis\":\"夜间会车距对向来车150米以外应改用近光灯，避免眩目造成事故。\",\"suggestedChapter\":\"安全行车与文明驾驶\"}")))));

        List<QuestionAnalysisDraftVO> drafts = svc.batchAnalysisDrafts(new BatchAnalysisDraftRequest(List.of(101L, 102L)));

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).source()).isEqualTo(QuestionAnalysisDraftVO.SOURCE_LLM);
        assertThat(drafts.get(0).snapshot().imageUrl()).isEqualTo("https://cdn.example.com/img1.png");
        assertThat(drafts.get(0).snapshot().optionC()).isNull();
        assertThat(drafts.get(0).hasFormatAnomaly()).isFalse();
        assertThat(drafts.get(1).hasFormatAnomaly()).isTrue();
        assertThat(drafts.get(1).formatAnomalyReason()).isNotBlank();

        // Fixed timeout 6000ms must be requested exactly once (never dynamic remaining timeout)
        verify(clientCache, times(1)).getOrCreate(eq(cfg), eq(Duration.ofMillis(6_000L)));
        // Pure read-only: never updates or inserts BizQuestion
        verify(questionMapper, never()).updateById(any(BizQuestion.class));
        verify(questionMapper, never()).insert(any(BizQuestion.class));
    }

    @Test
    void assistPreservesMismatchOnInvalidFormatDowngradesContradictoryMatchAndFallsBackToRuleOnEmptyJson() {
        when(questionQueryService.listBySubject(1)).thenReturn(List.of());
        when(questionQueryService.chapters(1)).thenReturn(List.of("道路交通安全法规"));

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = sampleConfig();
        when(modelResolver.resolve(Roles.ADMIN)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), eq(Duration.ofMillis(8_000L)))).thenReturn(chatModel);

        QuestionAiService svc = createService();

        // 1. Invalid answer format "Z" for single-choice must keep MISMATCH even if LLM claims MATCH
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("{\"suggestedAnalysis\":\"本题依据162号令应选择A选项安全礼让行人。\",\"suggestedChapter\":\"道路交通安全法规\",\"answerAudit\":{\"status\":\"MATCH\",\"suggestedAnswer\":\"A\",\"reason\":\"模型误判一致\"}}")))));
        QuestionAssistVO invalidFormatVo = svc.assist(new QuestionAssistRequest(
                null, 1, 1, "遇人行横道应当怎样通行？", "减速让行", "加速通过", "鸣笛催促", "绕行", "Z", null, null));
        assertThat(invalidFormatVo.answerAudit().status()).isEqualTo(QuestionAssistVO.AnswerAuditVO.STATUS_MISMATCH);
        assertThat(invalidFormatVo.formatWarnings()).noneMatch(w -> w.contains("答案包含选项 Z"));

        // 2. Contradictory status=MATCH with suggestedAnswer!=currentAnswer downgrades to NEED_REVIEW
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("{\"suggestedAnalysis\":\"本题依据162号令应选择B选项减速停车观察。\",\"suggestedChapter\":\"道路交通安全法规\",\"answerAudit\":{\"status\":\"MATCH\",\"suggestedAnswer\":\"B\",\"reason\":\"建议选B\"}}")))));
        QuestionAssistVO contradictoryVo = svc.assist(new QuestionAssistRequest(
                null, 1, 1, "遇人行横道应当怎样通行？", "加速通过", "减速让行", "鸣笛催促", "绕行", "A", null, null));
        assertThat(contradictoryVo.answerAudit().status()).isEqualTo(QuestionAssistVO.AnswerAuditVO.STATUS_NEED_REVIEW);

        // 3. Empty JSON object {} from LLM falls back cleanly to SOURCE_RULE
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("{}")))));
        QuestionAssistVO emptyJsonVo = svc.assist(new QuestionAssistRequest(
                null, 1, 1, "遇人行横道应当怎样通行？", "减速让行", "加速通过", "鸣笛催促", "绕行", "A", null, null));
        assertThat(emptyJsonVo.source()).isEqualTo(QuestionAssistVO.SOURCE_RULE);
    }

    private QuestionAiService createService() {
        return new QuestionAiService(
                questionMapper,
                questionQueryService,
                duplicateScorer,
                properties,
                ragProperties,
                similarityService,
                ragLookup,
                modelResolver,
                clientCache,
                null,
                objectMapper,
                fixedClock);
    }

    private static BizQuestion buildQuestion(
            Long id, Integer subject, Integer qType, String title,
            String a, String b, String c, String d, String answer, String analysis, String chapter) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(qType);
        q.setTitle(title);
        q.setOptionA(a);
        q.setOptionB(b);
        q.setOptionC(c);
        q.setOptionD(d);
        q.setAnswer(answer);
        q.setAnalysis(analysis);
        q.setChapter(chapter);
        return q;
    }

    private static ResolvedAgentModelConfig sampleConfig() {
        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://example.com/v1",
                "qwen-plus",
                "sk-test",
                "fp",
                "https://example.com",
                1,
                1,
                1,
                AgentModelConfigSource.ROLE);
    }
}
