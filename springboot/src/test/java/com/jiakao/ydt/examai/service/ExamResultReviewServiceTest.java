package com.jiakao.ydt.examai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockExamDetailVO;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.ExamReviewRequest;
import com.jiakao.ydt.examai.dto.ExamReviewSummaryVO;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExamResultReviewServiceTest {

    private static final SecurityUser STUDENT = new SecurityUser(201L, "stu201", "", "STUDENT", 1L, true);

    @Test
    void studentReviewComputesExactBreakdownCallsModelWith6sTimeoutStripsThinkAndRecommendsDrill() throws Exception {
        MockExamService mockExamService = mock(MockExamService.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        ExamAiProperties props = new ExamAiProperties();

        BizMockExam exam = new BizMockExam();
        exam.setId(88L);
        exam.setUserId(201L);
        exam.setSubject(1);
        exam.setScore(50);
        exam.setTotalCount(4);
        exam.setCorrectCount(2);
        exam.setDurationSec(60);
        exam.setDetailJson("[]");

        MockExamDetailVO d1 = detail(1L, false);
        MockExamDetailVO d2 = detail(2L, false);
        MockExamDetailVO d3 = detail(3L, true);
        MockExamDetailVO d4 = detail(4L, true);
        when(mockExamService.loadOwnedExam(201L, 88L)).thenReturn(exam);
        when(mockExamService.parseExamDetails("[]")).thenReturn(List.of(d1, d2, d3, d4));

        BizQuestion q1 = question(1L, 1, 1, "高速路");
        BizQuestion q2 = question(2L, 1, 2, "高速公路");
        BizQuestion q3 = question(3L, 1, 1, "交通标志");
        BizQuestion q4 = question(4L, 1, 2, "高速公路");
        when(queryService.mapByIds(any())).thenReturn(Map.of(1L, q1, 2L, q2, 3L, q3, 4L, q4));

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(
                        new AssistantMessage("<think>思考</think>本场失分集中在高速公路章节，建议先复练限速与应急车道题。")))));
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "sk-test",
                "fp", "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(6)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, chatModel));

        ExamResultReviewService service = new ExamResultReviewService(
                mockExamService, queryService, modelResolver, props);

        ExamReviewRequest req = new ExamReviewRequest();
        req.setExamId(88L);

        ExamReviewSummaryVO summary = service.reviewForStudent(STUDENT, req);

        assertThat(summary.subject()).isEqualTo(1);
        assertThat(summary.score()).isEqualTo(50);
        assertThat(summary.totalCount()).isEqualTo(4);
        assertThat(summary.correctCount()).isEqualTo(2);
        assertThat(summary.wrongCount()).isEqualTo(2);
        assertThat(summary.avgSecondsPerQuestion()).isEqualTo(15);
        assertThat(summary.aiDegraded()).isFalse();
        assertThat(summary.aiSummary())
                .contains("高速公路")
                .doesNotContain("<think>");

        // "高速路" and "高速公路" normalized into one chapter: 3 in exam, 2 wrong -> 66.7%
        assertThat(summary.chapterBreakdown().get(0).chapter()).isEqualTo("高速公路");
        assertThat(summary.chapterBreakdown().get(0).totalInExam()).isEqualTo(3);
        assertThat(summary.chapterBreakdown().get(0).wrongCount()).isEqualTo(2);
        assertThat(summary.chapterBreakdown().get(0).wrongRate()).isEqualTo(66.7);

        assertThat(summary.qTypeBreakdown()).hasSize(2);
        assertThat(summary.recommendedDrill()).isNotNull();
        assertThat(summary.recommendedDrill().mode()).isEqualTo("SMART_DRILL");
        assertThat(summary.recommendedDrill().questionCount()).isEqualTo(10);
        assertThat(summary.recommendedDrill().seedQuestionIds()).containsExactly(1L, 2L);
        assertThat(summary.recommendedDrill().focusChapters()).containsExactly("高速公路");

        String json = new ObjectMapper().writeValueAsString(summary);
        assertThat(json).contains("\"qType\":1").doesNotContain("\"qtype\"");
    }

    @Test
    void guestReviewValidatesSubmittedSessionSubsetAndPreventsForgedWrongIds() {
        MockExamService mockExamService = mock(MockExamService.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        ExamAiProperties props = new ExamAiProperties();
        props.setEnabled(false);

        when(mockExamService.loadSubmittedGuestSession("guest-tok"))
                .thenReturn(new MockExamService.SubmittedGuestSession(
                        4, "RANDOM", List.of(10L, 20L, 30L), LocalDateTime.now()));

        BizQuestion q10 = question(10L, 4, 3, "安全文明驾驶");
        BizQuestion q20 = question(20L, 4, 2, "安全文明驾驶");
        BizQuestion q30 = question(30L, 4, 1, "恶劣天气驾驶");
        when(queryService.mapByIds(any())).thenReturn(Map.of(10L, q10, 20L, q20, 30L, q30));

        ExamResultReviewService service = new ExamResultReviewService(
                mockExamService, queryService, modelResolver, props);

        // Forged question ID 999 not in session -> rejected
        ExamReviewRequest forged = new ExamReviewRequest();
        forged.setSessionId("guest-tok");
        forged.setWrongQuestionIds(List.of(999L));
        assertThatThrownBy(() -> service.reviewForGuest(forged))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_QUESTION_NOT_IN_SESSION");

        // Valid subset -> unforgeable server-side totals & deterministic fallback
        ExamReviewRequest valid = new ExamReviewRequest();
        valid.setSessionId("guest-tok");
        valid.setDurationSec(18);
        valid.setWrongQuestionIds(List.of(10L));
        ExamReviewSummaryVO summary = service.reviewForGuest(valid);

        assertThat(summary.subject()).isEqualTo(4);
        assertThat(summary.totalCount()).isEqualTo(3);
        assertThat(summary.wrongCount()).isEqualTo(1);
        assertThat(summary.correctCount()).isEqualTo(2);
        assertThat(summary.avgSecondsPerQuestion()).isEqualTo(6);
        assertThat(summary.paceLabel()).contains("偏快");
        assertThat(summary.chapterBreakdown().get(0).chapter()).isEqualTo("安全文明驾驶");
        assertThat(summary.chapterBreakdown().get(0).totalInExam()).isEqualTo(2);
        assertThat(summary.chapterBreakdown().get(0).wrongCount()).isEqualTo(1);
        assertThat(summary.chapterBreakdown().get(0).wrongRate()).isEqualTo(50.0);
        assertThat(summary.aiDegraded()).isTrue();
        assertThat(summary.aiSummary()).contains("安全文明驾驶");
        assertThat(summary.recommendedDrill().seedQuestionIds()).containsExactly(10L);
    }

    @Test
    void perfectScoreSkipsLlmAndModelTimeoutDegradesGracefullyWithoutRetry() {
        MockExamService mockExamService = mock(MockExamService.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        HomeChatModelResolver modelResolver = mock(HomeChatModelResolver.class);
        ExamAiProperties props = new ExamAiProperties();
        props.setReviewTimeoutMs(500L);

        when(mockExamService.loadSubmittedGuestSession("perfect-tok"))
                .thenReturn(new MockExamService.SubmittedGuestSession(
                        1, "RANDOM", List.of(1L, 2L), LocalDateTime.now()));
        when(queryService.mapByIds(any())).thenReturn(Map.of(
                1L, question(1L, 1, 1, "交通信号"),
                2L, question(2L, 1, 2, "交通信号")));

        ExamResultReviewService service = new ExamResultReviewService(
                mockExamService, queryService, modelResolver, props);

        ExamReviewRequest perfectReq = new ExamReviewRequest();
        perfectReq.setSessionId("perfect-tok");
        perfectReq.setDurationSec(30);
        perfectReq.setWrongQuestionIds(List.of());

        ExamReviewSummaryVO perfect = service.reviewForGuest(perfectReq);
        assertThat(perfect.wrongCount()).isZero();
        assertThat(perfect.score()).isEqualTo(100);
        assertThat(perfect.aiDegraded()).isFalse();
        assertThat(perfect.recommendedDrill()).isNull();
        verify(modelResolver, never()).resolveChatModel(any());

        // Timeout / failure degrades smoothly with 0 retries
        ChatModel failingModel = mock(ChatModel.class);
        when(failingModel.call(any(Prompt.class))).thenThrow(new RuntimeException("upstream timeout"));
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "sk-test",
                "fp", "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(modelResolver.resolveChatModel(Duration.ofSeconds(6)))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, failingModel));

        ExamReviewRequest wrongReq = new ExamReviewRequest();
        wrongReq.setSessionId("perfect-tok");
        wrongReq.setDurationSec(30);
        wrongReq.setWrongQuestionIds(List.of(1L));

        ExamReviewSummaryVO degraded = service.reviewForGuest(wrongReq);
        verify(failingModel, times(1)).call(any(Prompt.class));
        assertThat(degraded.aiDegraded()).isTrue();
        assertThat(degraded.aiSummary()).contains("交通信号");
        assertThat(degraded.recommendedDrill()).isNotNull();
    }

    private static MockExamDetailVO detail(Long qId, boolean correct) {
        MockExamDetailVO vo = new MockExamDetailVO();
        vo.setQuestionId(qId);
        vo.setCorrect(correct);
        vo.setUserAnswer(correct ? "A" : "B");
        vo.setCorrectAnswer("A");
        return vo;
    }

    private static BizQuestion question(Long id, int subject, int qType, String chapter) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(qType);
        q.setChapter(chapter);
        q.setTitle("测试题" + id);
        q.setAnswer("A");
        return q;
    }
}
