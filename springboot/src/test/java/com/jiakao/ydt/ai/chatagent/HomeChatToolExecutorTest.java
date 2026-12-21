package com.jiakao.ydt.ai.chatagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HomeChatToolExecutorTest {

    private HomeChatToolCatalog catalog;
    private HomeChatReadRepository repository;
    private HomeChatAgentProperties properties;
    private HomeChatToolExecutor executor;

    @BeforeEach
    void setUp() {
        catalog = new HomeChatToolCatalog();
        repository = mock(HomeChatReadRepository.class);
        properties = new HomeChatAgentProperties();
        properties.setToolConcurrency(2);
        properties.setToolTimeoutMillis(250L);
        executor = new HomeChatToolExecutor(catalog, repository, properties, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        executor.destroy();
    }

    @Test
    void rejectsUnauthorizedToolCallsWithoutTouchingRepositoryOrLeakingToolNames() {
        HomeChatToolContext guestCtx = HomeChatToolContext.of(null, LocalDateTime.now(), null);
        AssistantMessage.ToolCall forbiddenForGuest = new AssistantMessage.ToolCall(
                "call-1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}");

        HomeChatToolExecutor.ToolBatchResult guestResult = executor.executeBatch(
                guestCtx, List.of(forbiddenForGuest), 4);

        verifyNoInteractions(repository);
        assertThat(guestResult.executedCount()).isZero();
        assertThat(guestResult.responses()).hasSize(1);
        assertThat(guestResult.responses().get(0).id()).isEqualTo("call-1");
        assertThat(guestResult.responses().get(0).responseData()).contains("无权");
        assertThat(guestCtx.dataSources()).isEmpty();

        SecurityUser student = new SecurityUser(10L, "stu", "", "STUDENT", 1L, true);
        HomeChatToolContext studentCtx = HomeChatToolContext.of(student, LocalDateTime.now(), 1);
        AssistantMessage.ToolCall forbiddenForStudent = new AssistantMessage.ToolCall(
                "call-2", "function", HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW, "{}");

        HomeChatToolExecutor.ToolBatchResult studentResult = executor.executeBatch(
                studentCtx, List.of(forbiddenForStudent), 4);

        verifyNoInteractions(repository);
        assertThat(studentResult.executedCount()).isZero();
        assertThat(studentResult.responses().get(0).responseData()).contains("无权");
    }

    @Test
    void enforcesBoundedConcurrencyAndIsolatesSlowOrFailingTools() {
        SecurityUser student = new SecurityUser(11L, "stu11", "", "STUDENT", 1L, true);
        HomeChatToolContext ctx = HomeChatToolContext.of(student, LocalDateTime.now(), 1);

        AtomicInteger active = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);
        CountDownLatch slowStarted = new CountDownLatch(1);

        when(repository.execute(any(), eq(student), any(JsonNode.class), any(), any()))
                .thenAnswer(inv -> {
                    String toolName = inv.getArgument(0);
                    int nowActive = active.incrementAndGet();
                    maxConcurrent.accumulateAndGet(nowActive, Math::max);
                    try {
                        if (HomeChatToolCatalog.GET_MY_LEARNING_PROGRESS.equals(toolName)) {
                            slowStarted.countDown();
                            Thread.sleep(800L);
                            return HomeChatReadRepository.ReadResult.text("{\"never\":\"reaches\"}");
                        }
                        if (HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS.equals(toolName)) {
                            throw new RuntimeException("simulated db error");
                        }
                        Thread.sleep(60L);
                        return HomeChatReadRepository.ReadResult.text("{\"ok\":\"" + toolName + "\"}");
                    } finally {
                        active.decrementAndGet();
                    }
                });

        List<AssistantMessage.ToolCall> calls = List.of(
                new AssistantMessage.ToolCall("c1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}"),
                new AssistantMessage.ToolCall("c2", "function", HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS, "{}"),
                new AssistantMessage.ToolCall("c3", "function", HomeChatToolCatalog.GET_MY_LEARNING_PROGRESS, "{}"),
                new AssistantMessage.ToolCall("c4", "function", HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS, "{}"));

        HomeChatToolExecutor.ToolBatchResult result = executor.executeBatch(ctx, calls, 4);

        assertThat(maxConcurrent.get()).isLessThanOrEqualTo(2);
        assertThat(result.responses()).hasSize(4);
        assertThat(result.responses().get(0).responseData()).contains("get_my_wrong_book");
        assertThat(result.responses().get(1).responseData()).contains("get_my_mock_exam_stats");
        assertThat(result.responses().get(2).responseData()).contains("暂时无法读取");
        assertThat(result.responses().get(3).responseData()).contains("暂时无法读取");
        assertThat(ctx.dataSources()).containsExactlyInAnyOrder("个人错题本", "模拟考试记录");
    }

    @Test
    void deduplicatesIdenticalCallsEnforcesCharBudgetsAndGeneratesChineseStatusOnly() {
        SecurityUser student = new SecurityUser(12L, "stu12", "", "STUDENT", 1L, true);
        HomeChatToolContext ctx = HomeChatToolContext.of(student, LocalDateTime.now(), 1);
        String hugePayload = "{\"text\":\"" + "驾".repeat(4000) + "\"}";

        when(repository.execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text(hugePayload));
        when(repository.execute(eq(HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text("{\"avg\":92}"));

        List<AssistantMessage.ToolCall> calls = List.of(
                new AssistantMessage.ToolCall("c1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{\"subject\": 1}"),
                new AssistantMessage.ToolCall("c2", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{\"subject\":1}"),
                new AssistantMessage.ToolCall("c3", "function", HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS, "{}"));

        String status = executor.buildStatusMessage(ctx, calls);
        assertThat(status).contains("个人错题本").contains("模拟考试记录")
                .doesNotContain("get_my_wrong_book").doesNotContain("get_my_mock_exam_stats");

        HomeChatToolExecutor.ToolBatchResult result = executor.executeBatch(ctx, calls, 4);

        verify(repository, times(1)).execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any());
        assertThat(result.executedCount()).isEqualTo(2);
        assertThat(result.responses()).hasSize(3);
        ToolResponseMessage.ToolResponse r1 = result.responses().get(0);
        ToolResponseMessage.ToolResponse r2 = result.responses().get(1);
        assertThat(r1.responseData().length()).isLessThanOrEqualTo(HomeChatReadRepository.DEFAULT_MAX_TOOL_CHARS);
        assertThat(r2.responseData()).isEqualTo(r1.responseData());
        assertThat(ctx.dataSources()).containsExactly("个人错题本", "模拟考试记录");
    }

    @Test
    void enforcesGlobalSixThousandCharBudgetAcrossTools() {
        SecurityUser student = new SecurityUser(13L, "stu13", "", "STUDENT", 1L, true);
        HomeChatToolContext ctx = HomeChatToolContext.of(student, LocalDateTime.now(), 1);
        // Pre-consume 5800 chars leaving only 200 chars in total budget
        ctx.consumeFactBudget("a".repeat(5800), 5800);

        when(repository.execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any()))
                .thenReturn(HomeChatReadRepository.ReadResult.text("错".repeat(1000)));

        HomeChatToolExecutor.ToolBatchResult res = executor.executeBatch(
                ctx,
                List.of(new AssistantMessage.ToolCall("c1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}")),
                4);

        assertThat(res.responses().get(0).responseData().length()).isLessThanOrEqualTo(200);
    }

    @Test
    void parallelHungToolsDoNotStackTimeoutsAndEmptyRagDoesNotAddDataSourceBadge() {
        SecurityUser student = new SecurityUser(14L, "stu14", "", "STUDENT", 1L, true);
        HomeChatToolContext ctx = HomeChatToolContext.of(student, LocalDateTime.now(), 1);
        properties.setToolTimeoutMillis(250L);

        when(repository.execute(eq(HomeChatToolCatalog.GET_MY_WRONG_BOOK), eq(student), any(), any(), any()))
                .thenAnswer(inv -> {
                    Thread.sleep(1500L);
                    return HomeChatReadRepository.ReadResult.text("{\"slow\":1}");
                });
        when(repository.execute(eq(HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS), eq(student), any(), any(), any()))
                .thenAnswer(inv -> {
                    Thread.sleep(1500L);
                    return HomeChatReadRepository.ReadResult.text("{\"slow\":2}");
                });

        long startMs = System.currentTimeMillis();
        HomeChatToolExecutor.ToolBatchResult batch = executor.executeBatch(ctx, List.of(
                new AssistantMessage.ToolCall("t1", "function", HomeChatToolCatalog.GET_MY_WRONG_BOOK, "{}"),
                new AssistantMessage.ToolCall("t2", "function", HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS, "{}")), 4);
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertThat(batch.responses()).hasSize(2);
        assertThat(batch.responses().get(0).responseData()).contains("暂时无法读取");
        assertThat(batch.responses().get(1).responseData()).contains("暂时无法读取");
        // Both ran concurrently so total wait must not stack to 2 * 250ms = 500ms+
        assertThat(elapsedMs).isLessThan(460L);

        // Empty RAG search hit must not attach "题库法规知识" dataSource
        HomeChatToolContext ragCtx = HomeChatToolContext.of(null, LocalDateTime.now(), null);
        when(repository.execute(eq(HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE), any(), any(), any(), any()))
                .thenReturn(new HomeChatReadRepository.ReadResult("{\"evidenceCount\":0}", List.of(), false));
        executor.executeBatch(ragCtx, List.of(
                new AssistantMessage.ToolCall("r1", "function", HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE, "{\"query\":\"无匹配\"}")), 4);
        assertThat(ragCtx.dataSources()).isEmpty();
    }
}
