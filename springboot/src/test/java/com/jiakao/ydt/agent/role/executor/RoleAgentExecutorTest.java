package com.jiakao.ydt.agent.role.executor;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentExecutorTest {

    private RoleAgentToolRegistry registry;
    private RoleAgentExecutor executor;
    private RoleAgentToolContext context;
    private RoleAgentPlan plan;

    @BeforeEach
    void setUp() {
        registry = mock(RoleAgentToolRegistry.class);
        executor = new RoleAgentExecutor(registry);
        context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 11L, null, "school scope"),
                RoleAgentAnalysisType.OPERATIONS_PULSE, 30);
        plan = new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(
                        new RoleAgentStep("SCHOOL_COACH_REVIEWS", Map.of("periodDays", 30, "retry", false)),
                        new RoleAgentStep("SCHOOL_STUDENT_THEORY", Map.of("periodDays", 30, "retry", false)),
                        new RoleAgentStep("SCHOOL_ENROLLMENT_FUNNEL", Map.of("periodDays", 30, "retry", false))));
    }

    @Test
    void executesPlanInOrderAndCountsOnlyActualCalls() {
        RoleAgentFactBundle reviews = facts("reviews");
        RoleAgentFactBundle theory = facts("theory");
        RoleAgentFactBundle enrollment = facts("enrollment");
        when(registry.execute(eq("SCHOOL_COACH_REVIEWS"), any())).thenReturn(reviews);
        when(registry.execute(eq("SCHOOL_STUDENT_THEORY"), any())).thenReturn(theory);
        when(registry.execute(eq("SCHOOL_ENROLLMENT_FUNNEL"), any())).thenReturn(enrollment);

        RoleAgentExecutor.ExecutionResult result = executor.execute(
                plan, context, Long.MAX_VALUE, 3);

        assertThat(result.toolNames()).containsExactly(
                "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(result.facts()).containsExactly(reviews, theory, enrollment);
        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.SUCCEEDED,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED);
        assertThat(result.toolCallCount()).isEqualTo(3);
    }

    @Test
    void recordsTimeoutForEveryRemainingStepWhenCallBudgetIsExhausted() {
        when(registry.execute(eq("SCHOOL_COACH_REVIEWS"), any())).thenReturn(facts("reviews"));

        RoleAgentExecutor.ExecutionResult result = executor.execute(plan, context, Long.MAX_VALUE, 1);

        assertThat(result.toolCallCount()).isEqualTo(1);
        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.SUCCEEDED,
                        RoleAgentExecutor.ToolStatus.TIMEOUT,
                        RoleAgentExecutor.ToolStatus.TIMEOUT);
        assertThat(result.failedTools()).containsExactly(
                "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(result.traces()).extracting(AiAgentToolTrace::error)
                .containsExactly(null, "执行时间不足", "执行时间不足");
        verify(registry, never()).execute(eq("SCHOOL_STUDENT_THEORY"), any());
        verify(registry, never()).execute(eq("SCHOOL_ENROLLMENT_FUNNEL"), any());
    }

    @Test
    void recordsTimeoutForAllStepsWhenDeadlineHasPassedBeforeExecution() {
        RoleAgentExecutor.ExecutionResult result = executor.execute(
                plan, context, System.nanoTime() - 1, 3);

        assertThat(result.toolCallCount()).isZero();
        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.TIMEOUT,
                        RoleAgentExecutor.ToolStatus.TIMEOUT,
                        RoleAgentExecutor.ToolStatus.TIMEOUT);
        verify(registry, never()).execute(any(), any());
    }

    @Test
    void forbiddenTraceUsesPermissionLabelAndIsNotRetryable() {
        when(registry.execute(eq("SCHOOL_COACH_REVIEWS"), any()))
                .thenThrow(new BusinessException(403, "secret permission detail"));
        when(registry.execute(eq("SCHOOL_STUDENT_THEORY"), any())).thenReturn(facts("theory"));
        when(registry.execute(eq("SCHOOL_ENROLLMENT_FUNNEL"), any())).thenReturn(facts("enrollment"));

        RoleAgentExecutor.ExecutionResult result = executor.execute(plan, context, Long.MAX_VALUE, 3);

        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.FORBIDDEN,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED);
        assertThat(result.failedTools()).isEmpty();
        assertThat(result.traces().get(0).status())
                .isEqualTo(RoleAgentExecutor.ToolStatus.FORBIDDEN.name());
        assertThat(result.traces().get(0).error()).isEqualTo("当前角色不允许该 Tool");
        assertThat(result.traces().get(0).error()).doesNotContain("secret");
    }

    @Test
    void ordinaryExceptionsUseFactReadFailureLabelWithoutMessages() {
        when(registry.execute(eq("SCHOOL_COACH_REVIEWS"), any())).thenReturn(facts("reviews"));
        when(registry.execute(eq("SCHOOL_STUDENT_THEORY"), any()))
                .thenThrow(new BusinessException(400, "secret mapper detail"));
        when(registry.execute(eq("SCHOOL_ENROLLMENT_FUNNEL"), any()))
                .thenThrow(new IllegalStateException("secret runtime detail"));

        RoleAgentExecutor.ExecutionResult result = executor.execute(plan, context, Long.MAX_VALUE, 3);

        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.SUCCEEDED,
                        RoleAgentExecutor.ToolStatus.FAILED,
                        RoleAgentExecutor.ToolStatus.FAILED);
        assertThat(result.failedTools()).containsExactly(
                "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(result.traces().get(1).status()).isEqualTo(RoleAgentExecutor.ToolStatus.FAILED.name());
        assertThat(result.traces().get(1).error()).isEqualTo("事实读取失败");
        assertThat(result.traces().get(2).status()).isEqualTo(RoleAgentExecutor.ToolStatus.FAILED.name());
        assertThat(result.traces().get(2).error()).isEqualTo("事实读取失败");
        assertThat(result.traces().get(1).error()).doesNotContain("secret");
        assertThat(result.traces().get(2).error()).doesNotContain("secret");
    }

    @Test
    void treatsNullAndEmptyFactBundlesAsSucceededEmpty() {
        when(registry.execute(eq("SCHOOL_COACH_REVIEWS"), any())).thenReturn(null);
        when(registry.execute(eq("SCHOOL_STUDENT_THEORY"), any()))
                .thenReturn(new RoleAgentFactBundle(
                        RoleAgentAnalysisType.OPERATIONS_PULSE,
                        List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.now()));
        when(registry.execute(eq("SCHOOL_ENROLLMENT_FUNNEL"), any())).thenReturn(facts("enrollment"));

        RoleAgentExecutor.ExecutionResult result = executor.execute(plan, context, Long.MAX_VALUE);

        assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsExactly(
                        RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY,
                        RoleAgentExecutor.ToolStatus.SUCCEEDED);
        assertThat(result.failedTools()).containsExactly(
                "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY");
        assertThat(result.toolCallCount()).isEqualTo(3);
    }

    @Test
    void passesEachStepRetryFlagThroughAContextOwnedByTheExecutor() {
        RoleAgentPlan retryPlan = new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(new RoleAgentStep(
                        "SCHOOL_STUDENT_THEORY", Map.of("periodDays", 30, "retry", true))),
                1);
        when(registry.execute(eq("SCHOOL_STUDENT_THEORY"), any())).thenReturn(facts("theory"));

        executor.execute(retryPlan, context, Long.MAX_VALUE, 1);

        verify(registry).execute(eq("SCHOOL_STUDENT_THEORY"),
                org.mockito.ArgumentMatchers.argThat(value -> value.retry()));
    }

    private RoleAgentFactBundle facts(String key) {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(key, "OK", 1, null)),
                List.of(), LocalDateTime.now());
    }
}
