package com.jiakao.ydt.agent.role.replanner;

import com.jiakao.ydt.agent.role.executor.RoleAgentExecutor;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentReplannerTest {

    private final RoleAgentReplanner replanner = new RoleAgentReplanner();

    @Test
    void retriesOnlyFailedEmptyAndTimedOutStepsInOriginalOrder() {
        RoleAgentPlan plan = initialPlan();
        RoleAgentExecutor.ExecutionResult result = result(plan,
                RoleAgentExecutor.ToolStatus.SUCCEEDED,
                RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY,
                RoleAgentExecutor.ToolStatus.TIMEOUT);

        RoleAgentPlan retry = replanner.replan(plan, result).orElseThrow();

        assertThat(retry.role()).isEqualTo(plan.role());
        assertThat(retry.analysisType()).isEqualTo(plan.analysisType());
        assertThat(retry.periodDays()).isEqualTo(plan.periodDays());
        assertThat(retry.replanningRound()).isEqualTo(1);
        assertThat(retry.toolNames()).containsExactly(
                "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(retry.steps()).allSatisfy(step ->
                assertThat(step.input()).isEqualTo(Map.of("periodDays", 30, "retry", true)));
    }

    @Test
    void refusesToRetryWhenAnyCandidateIsForbidden() {
        RoleAgentPlan plan = initialPlan();
        RoleAgentExecutor.ExecutionResult result = result(plan,
                RoleAgentExecutor.ToolStatus.FORBIDDEN,
                RoleAgentExecutor.ToolStatus.FAILED,
                RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY);

        assertThat(replanner.replan(plan, result)).isEmpty();
    }

    @Test
    void refusesASecondReplanningRound() {
        RoleAgentPlan retryPlan = new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(new RoleAgentStep(
                        "SCHOOL_STUDENT_THEORY", Map.of("periodDays", 30, "retry", true))),
                1);

        assertThat(replanner.replan(retryPlan, result(retryPlan,
                RoleAgentExecutor.ToolStatus.FAILED))).isEmpty();
    }

    @Test
    void returnsEmptyWhenNoOutcomeIsRetryable() {
        RoleAgentPlan plan = initialPlan();

        assertThat(replanner.replan(plan, result(plan,
                RoleAgentExecutor.ToolStatus.SUCCEEDED,
                RoleAgentExecutor.ToolStatus.FORBIDDEN,
                RoleAgentExecutor.ToolStatus.SUCCEEDED))).isEmpty();
    }

    private RoleAgentPlan initialPlan() {
        return new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(
                        new RoleAgentStep("SCHOOL_COACH_REVIEWS", Map.of("periodDays", 30, "retry", false)),
                        new RoleAgentStep("SCHOOL_STUDENT_THEORY", Map.of("periodDays", 30, "retry", false)),
                        new RoleAgentStep("SCHOOL_ENROLLMENT_FUNNEL", Map.of("periodDays", 30, "retry", false))));
    }

    private RoleAgentExecutor.ExecutionResult result(
            RoleAgentPlan plan, RoleAgentExecutor.ToolStatus... statuses) {
        List<RoleAgentExecutor.ToolOutcome> outcomes = java.util.stream.IntStream.range(0, statuses.length)
                .mapToObj(index -> new RoleAgentExecutor.ToolOutcome(
                        plan.steps().get(index).toolName(), statuses[index]))
                .toList();
        return new RoleAgentExecutor.ExecutionResult(plan, List.of(), List.of(), outcomes, 0);
    }
}
