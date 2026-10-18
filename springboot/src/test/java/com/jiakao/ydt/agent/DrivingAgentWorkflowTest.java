package com.jiakao.ydt.agent;

import com.jiakao.ydt.agent.executor.DrivingAgentExecutor;
import com.jiakao.ydt.agent.model.DrivingAgentPlan;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.planner.DrivingAgentPlanner;
import com.jiakao.ydt.agent.replanner.DrivingAgentReplanner;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class DrivingAgentWorkflowTest {

    @Test
    void plannerCreatesAStableBoundedTheoryAdvicePlan() {
        DrivingAgentPlan plan = new DrivingAgentPlanner().plan(
                new DrivingAgentRequest(4, 30, "我想重点练习高速公路", 3));

        assertThat(plan.getSteps()).extracting(DrivingAgentStep::getTool)
                .containsExactly("STUDENT_PROFILE", "MOCK_EXAM_STATS", "WRONG_BOOK", "KNOWLEDGE_SEARCH", "FINAL_ADVICE");
        assertThat(plan.getSteps().get(3).getInput().get("query"))
                .asString().contains("高速公路");
    }

    @Test
    void executorRecordsFailureAndStopsAtTheToolCallLimit() {
        DrivingAgentTool failing = tool("FAIL", context -> {
            throw new BusinessException(503, "外部数据暂不可用");
        });
        DrivingAgentTool second = tool("SECOND", context -> "should-not-run");
        DrivingAgentToolRegistry registry = new DrivingAgentToolRegistry(List.of(failing, second));
        DrivingAgentExecutor executor = new DrivingAgentExecutor(registry, 1);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "test", List.of(
                new DrivingAgentStep("FAIL", Map.of()),
                new DrivingAgentStep("SECOND", Map.of()),
                new DrivingAgentStep("FINAL_ADVICE", Map.of())));

        DrivingAgentExecutor.ExecutionResult result = executor.execute(plan, context());

        assertThat(result.toolCallCount()).isEqualTo(1);
        assertThat(result.steps().get(0).getStatus()).isEqualTo(DrivingAgentStep.Status.FAILED);
        assertThat(result.steps().get(1).getStatus()).isEqualTo(DrivingAgentStep.Status.SKIPPED);
        assertThat(result.replanTargets()).containsExactly("FAIL");
    }

    @Test
    void executorDoesNotReplanUnexpectedRuntimeFailures() {
        DrivingAgentTool broken = tool("BROKEN", context -> {
            throw new NullPointerException("tool bug");
        });
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(broken)), 1);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "unexpected failure", List.of(
                new DrivingAgentStep("BROKEN", Map.of())));

        DrivingAgentExecutor.ExecutionResult result = executor.execute(plan, context());

        assertThat(result.failedTools()).containsExactly("BROKEN");
        assertThat(result.replanTargets()).isEmpty();
        executor.shutdown();
    }

    @Test
    void executorDoesNotReplanUnknownOrInvalidToolRequests() {
        DrivingAgentTool known = tool("KNOWN", context -> "should-not-run");
        DrivingAgentToolRegistry registry = new DrivingAgentToolRegistry(List.of(known));
        DrivingAgentExecutor executor = new DrivingAgentExecutor(registry, 2);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "invalid tool requests", List.of(
                new DrivingAgentStep("UNKNOWN", Map.of()),
                new DrivingAgentStep("KNOWN", Map.of("studentId", 999L))));

        DrivingAgentExecutor.ExecutionResult result = executor.execute(plan, context());

        assertThat(result.failedTools()).containsExactly("UNKNOWN", "KNOWN");
        assertThat(result.replanTargets()).isEmpty();
        executor.shutdown();
    }

    @Test
    void executorStopsWhenTheWorkflowExecutionBudgetIsExceeded() {
        DrivingAgentTool slow = tool("SLOW", context -> {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "late";
        });
        DrivingAgentTool second = tool("SECOND", context -> "should-not-run");
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(slow, second)), 2, 1);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "test", List.of(
                new DrivingAgentStep("SLOW", Map.of()),
                new DrivingAgentStep("SECOND", Map.of())));

        DrivingAgentExecutor.ExecutionResult result = executor.execute(plan, context());

        assertThat(result.steps().get(0).getStatus()).isEqualTo(DrivingAgentStep.Status.FAILED);
        assertThat(result.steps().get(0).getError()).contains("超时");
        assertThat(result.steps().get(1).getStatus()).isEqualTo(DrivingAgentStep.Status.SKIPPED);
    }

    @Test
    void executorUsesTheParentDeadlineInsteadOfStartingASecondBudget() {
        AtomicInteger invocations = new AtomicInteger();
        DrivingAgentTool first = tool("FIRST", context -> {
            invocations.incrementAndGet();
            return "should-not-run";
        });
        DrivingAgentTool second = tool("SECOND", context -> "should-not-run");
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(first, second)), 2, 1000);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "expired parent", List.of(
                new DrivingAgentStep("FIRST", Map.of()),
                new DrivingAgentStep("SECOND", Map.of())));
        long parentDeadline = System.nanoTime() - 1L;

        long started = System.nanoTime();
        DrivingAgentExecutor.ExecutionResult result = executor.execute(plan, context(), parentDeadline);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(elapsedMillis).isLessThan(100L);
        assertThat(invocations).hasValue(0);
        assertThat(result.steps().get(0).getStatus()).isEqualTo(DrivingAgentStep.Status.FAILED);
        assertThat(result.steps().get(0).getError()).contains("超时");
        assertThat(result.steps().get(1).getStatus()).isEqualTo(DrivingAgentStep.Status.SKIPPED);
        executor.shutdown();
    }

    @Test
    void executorCancelsASlowToolAtTheParentDeadlineAndSkipsRemainingSteps() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean release = new AtomicBoolean();
        AtomicInteger secondInvocations = new AtomicInteger();
        DrivingAgentTool slow = tool("SLOW", context -> {
            started.countDown();
            while (!release.get()) {
                try {
                    Thread.sleep(5L);
                } catch (InterruptedException ignored) {
                    // The fake provider intentionally ignores cancellation.
                }
            }
            return "late";
        });
        DrivingAgentTool second = tool("SECOND", context -> {
            secondInvocations.incrementAndGet();
            return "should-not-run";
        });
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(slow, second)), 2, 1000, 1, 0);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "parent deadline", List.of(
                new DrivingAgentStep("SLOW", Map.of()),
                new DrivingAgentStep("SECOND", Map.of())));

        long startedAt = System.nanoTime();
        DrivingAgentExecutor.ExecutionResult result = executor.execute(
                plan, context(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(120));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(started.await(100, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(elapsedMillis).isLessThan(400L);
        assertThat(result.steps().get(0).getStatus()).isEqualTo(DrivingAgentStep.Status.FAILED);
        assertThat(result.steps().get(0).getError()).contains("超时");
        assertThat(result.steps().get(1).getStatus()).isEqualTo(DrivingAgentStep.Status.SKIPPED);
        assertThat(secondInvocations).hasValue(0);

        release.set(true);
        executor.shutdown();
    }

    @Test
    void executorQuarantinesNonCooperativeCancellationAndRecoversAfterActualCompletion() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicBoolean release = new AtomicBoolean();
        AtomicInteger fastInvocations = new AtomicInteger();
        DrivingAgentTool slow = tool("SLOW", context -> {
            started.countDown();
            try {
                while (!release.get()) {
                    try {
                        Thread.sleep(5L);
                    } catch (InterruptedException ignored) {
                        // Cancellation is a request; the fixture deliberately
                        // remains alive until the owner releases it.
                    }
                }
                return "done";
            } finally {
                finished.countDown();
            }
        });
        DrivingAgentTool fast = tool("FAST", context -> {
            fastInvocations.incrementAndGet();
            return "fast";
        });
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(slow, fast)), 1, 1000, 1, 0);
        DrivingAgentPlan firstPlan = new DrivingAgentPlan(1, "first", List.of(
                new DrivingAgentStep("SLOW", Map.of())));
        DrivingAgentPlan secondPlan = new DrivingAgentPlan(1, "second", List.of(
                new DrivingAgentStep("FAST", Map.of())));
        DrivingAgentPlan thirdPlan = new DrivingAgentPlan(1, "third", List.of(
                new DrivingAgentStep("FAST", Map.of())));

        try {
            DrivingAgentExecutor.ExecutionResult firstResult = executor.execute(
                    firstPlan, context(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(120));
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(firstResult.steps().get(0).getStatus())
                    .isEqualTo(DrivingAgentStep.Status.FAILED);
            assertThat(finished.getCount()).isEqualTo(1L);

            DrivingAgentExecutor.ExecutionResult saturatedResult = executor.execute(
                    secondPlan, context(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100));
            assertThat(saturatedResult.steps().get(0).getStatus())
                    .isEqualTo(DrivingAgentStep.Status.FAILED);
            assertThat(saturatedResult.steps().get(0).getError()).contains("超时");
            assertThat(fastInvocations).hasValue(0);

            release.set(true);
            assertThat(finished.await(1, TimeUnit.SECONDS)).isTrue();

            DrivingAgentExecutor.ExecutionResult recoveredResult = executor.execute(
                    thirdPlan, context(), System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
            assertThat(recoveredResult.steps().get(0).getStatus())
                    .isEqualTo(DrivingAgentStep.Status.SUCCEEDED);
            assertThat(fastInvocations).hasValue(1);
        } finally {
            release.set(true);
            finished.await(1, TimeUnit.SECONDS);
            executor.shutdown();
        }
    }

    @Test
    void executorRejectsNewWorkAfterShutdown() {
        DrivingAgentTool tool = tool("KNOWN", context -> "should-not-run");
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(tool)), 1);
        executor.shutdown();
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "closed", List.of(
                new DrivingAgentStep("KNOWN", Map.of())));

        assertThatThrownBy(() -> executor.execute(plan, context(),
                System.nanoTime() + TimeUnit.SECONDS.toNanos(1)))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void replannerCreatesAtMostOneRetryPlanForFailedTools() {
        DrivingAgentPlan original = new DrivingAgentPlan(4, "test",
                List.of(new DrivingAgentStep("KNOWLEDGE_SEARCH", Map.of("query", "安全驾驶")),
                        new DrivingAgentStep("FINAL_ADVICE", Map.of())));
        DrivingAgentExecutor.ExecutionResult failed = new DrivingAgentExecutor.ExecutionResult(
                original,
                original.getSteps(),
                Map.of(),
                List.of("KNOWLEDGE_SEARCH"),
                List.of("KNOWLEDGE_SEARCH"),
                1);
        DrivingAgentReplanner replanner = new DrivingAgentReplanner(1);

        var retry = replanner.replan(original, failed);

        assertThat(retry).isPresent();
        assertThat(retry.get().getReplanningRound()).isEqualTo(1);
        assertThat(retry.get().getSteps()).extracting(DrivingAgentStep::getTool)
                .containsExactly("KNOWLEDGE_SEARCH", "FINAL_ADVICE");
        assertThat(replanner.replan(retry.get(), failed)).isEmpty();
    }

    @Test
    void logsToolOutcomeWithoutRecordingToolInputsOrOutputs(CapturedOutput output) {
        DrivingAgentTool privateTool = tool("PRIVATE_TOOL", context -> "private output");
        DrivingAgentExecutor executor = new DrivingAgentExecutor(
                new DrivingAgentToolRegistry(List.of(privateTool)), 1, 1000);
        DrivingAgentPlan plan = new DrivingAgentPlan(1, "private plan", List.of(
                new DrivingAgentStep("PRIVATE_TOOL", Map.of("secret", "private input"))));

        executor.execute(plan, context());

        assertThat(output).contains("ai_agent_tool", "tool=PRIVATE_TOOL", "outcome=succeeded", "durationMs=")
                .doesNotContain("private input", "private output", "private plan");
    }

    private DrivingAgentTool tool(String name, java.util.function.Function<DrivingAgentToolContext, Object> action) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return action.apply(context);
            }
        };
    }

    private DrivingAgentToolContext context() {
        return new DrivingAgentToolContext(
                new SecurityUser(501L, "student", "", "STUDENT", null, true),
                new DrivingAgentRequest(1, 30, "复习", 3), Map.of());
    }
}
