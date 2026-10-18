package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.AgentSubmissionException;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.entity.BizAiAgentRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 15：异步运行的记录契约、关闭收场与 stale 恢复（设计 §9.2）。
 *
 * <p>四个合同：</p>
 * <ol>
 *   <li><strong>每次提交都是独立运行</strong>：同一份请求提交两次得到两个 runId、两条行，
 *       不做请求内容幂等合并；</li>
 *   <li><strong>异步预算是 120 秒</strong>：建行时写下的 {@code expires_at} 由异步档位算出
 *       （120 秒 + 60 秒宽限），这正是 stale 恢复的判据；</li>
 *   <li><strong>关闭不留孤儿</strong>：关闭后拒绝新任务；已建行但从未执行的任务立刻标
 *       {@code FAILED}（而不是留在队列里，或变成谁也收不掉的 {@code RUNNING}）；</li>
 *   <li><strong>stale 恢复</strong>：{@code list}（页面恢复路径）把超过 {@code expires_at}
 *       的 {@code RUNNING} 收成 {@code FAILED}，页面因此不会永远轮询。</li>
 * </ol>
 */
class AsyncRunRecoveryTest {

    private AsyncExecutorTestFixture fixture;
    private AgentGraphAsyncExecutor executor;
    private AsyncExecutorTestFixture.RunStore runs;

    @BeforeEach
    void setUp() {
        fixture = new AsyncExecutorTestFixture();
        executor = fixture.executor();
        runs = fixture.runs();
    }

    @AfterEach
    void tearDown() {
        fixture.close();
    }

    @Test
    void everySubmissionCreatesItsOwnRunningRecord() {
        AgentAsyncSubmission first = executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest());
        AgentAsyncSubmission second = executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest());

        assertThat(first.runId()).isNotEqualTo(second.runId());
        assertThat(runs.all()).hasSize(2);
        assertThat(runs.countByStatus("RUNNING")).isEqualTo(2);
        assertThat(runs.require(first.runId()).getRequestJson()).isEqualTo(
                runs.require(second.runId()).getRequestJson());
    }

    @Test
    void anAsyncRunReservesTheWorstCaseQueueWaitBeforeItsRowCanExpire() {
        AgentAsyncSubmission submission = executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest());

        BizAiAgentRun row = runs.require(submission.runId());
        long worstCaseQueueWait = 240_000L;   // ceil(8 排队 / 4 worker) × 120s 异步预算
        long grace = AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS;
        assertThat(Duration.between(row.getStartedAt(), row.getExpiresAt()).toMillis()
                - worstCaseQueueWait - grace)
                .as("扣掉最坏排队预留与 60 秒宽限，剩下的就是图自己的异步预算（不是同步档的 40s/44s）")
                .isEqualTo(120_000L);
        assertThat(Duration.between(row.getStartedAt(), row.getExpiresAt()).toMillis())
                .as("一条还在排队的运行不能因为 expires_at 太短而被 stale 恢复提前标成失败")
                .isEqualTo(120_000L + worstCaseQueueWait + grace);
    }

    /**
     * fix round 1（Minor 1）：排队中的行已经过期并被 stale 恢复收走时，worker 在开跑前就收场，
     * 不再白烧一整份预算、最后在终态写入上被"运行不存在或已结束"拒掉。
     */
    @Test
    void aQueuedRowThatExpiredIsSkippedInsteadOfBurningItsBudget() {
        for (int index = 0; index < 4; index++) {
            executor.submit(AsyncExecutorTestFixture.student(501L),
                    AsyncExecutorTestFixture.studentRequest("占用 worker " + index));
        }
        AsyncExecutorTestFixture.await("4 个 worker 全部进入图执行",
                () -> fixture.model().arrivals() == 4);

        AgentAsyncSubmission doomed = executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest("被放弃的计划"));
        executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest("正常排队"));
        AsyncExecutorTestFixture.await("两条任务排在队列里", () -> executor.queuedTaskCount() == 2);

        runs.expire(doomed.runId());
        runs.service().list(AsyncExecutorTestFixture.student(501L), "STUDENT_DRIVING", 1, 20);
        assertThat(runs.require(doomed.runId()).getStatus())
                .as("过期行已被 stale 恢复收成 FAILED")
                .isEqualTo("FAILED");

        fixture.releaseBlockedCalls();
        AsyncExecutorTestFixture.await("其余运行全部到达终态", () -> runs.countByStatus("RUNNING") == 0);

        assertThat(fixture.model().promptsContaining("被放弃的计划"))
                .as("已过期的行绝不在 worker 上开跑（否则会白烧 120 秒预算并在终态写入时被拒）")
                .isZero();
        assertThat(fixture.model().promptsContaining("正常排队"))
                .as("同一条队列里的正常任务照常执行")
                .isNotZero();
        assertThat(runs.require(doomed.runId()).getStatus()).isEqualTo("FAILED");
    }

    /**
     * fix round 1（Important 2 裁定）：{@code submit} 在<strong>外层事务</strong>里调用时，建行必须
     * 用 {@code REQUIRES_NEW} 先提交，worker 才看得到这一行；否则终态写入会因为
     * {@code requireRunning} 找不到行而失败，行一直 {@code RUNNING} 到 {@code expires_at}。
     *
     * <p>断言方式是事务事件本身：外层事务还没提交时，建行事务已经提交（{@code commits() == 1}）。</p>
     */
    @Test
    void submittingInsideAnOuterTransactionStillCommitsTheRunBeforeHandoff() {
        AsyncExecutorTestFixture.RecordingTransactionManager transactions =
                new AsyncExecutorTestFixture.RecordingTransactionManager();
        try (var context = AsyncExecutorTestFixture.transactionContext(transactions, fixture)) {
            AgentGraphAsyncExecutor transactionalExecutor = new AgentGraphAsyncExecutor(
                    context.getBean(AgentGraphExecutionService.class), fixture.properties());
            try {
                new TransactionTemplate(transactions).execute(status -> {
                    AgentAsyncSubmission submission = transactionalExecutor.submit(
                            AsyncExecutorTestFixture.student(501L),
                            AsyncExecutorTestFixture.studentRequest());

                    assertThat(transactions.commits())
                            .as("建行事务必须在外层事务提交之前提交（REQUIRES_NEW），worker 才看得到这一行")
                            .isEqualTo(1);
                    assertThat(transactions.isActive()).as("外层事务仍然开着").isTrue();

                    fixture.releaseBlockedCalls();
                    AsyncExecutorTestFixture.await("运行到达终态",
                            () -> !"RUNNING".equals(runs.require(submission.runId()).getStatus()));
                    assertThat(runs.require(submission.runId()).getStatus())
                            .as("终态写入成功落地（行还挂在外层未提交的事务里时这一步会失败）")
                            .isIn("SUCCEEDED", "DEGRADED");
                    return null;
                });
                assertThat(transactions.commits()).as("外层事务随后提交").isEqualTo(2);
            }
            finally {
                transactionalExecutor.shutdown();
            }
        }
    }

    @Test
    void queuedRunsThatNeverExecuteBecomeFailedWhenTheExecutorShutsDown() {
        List<AgentAsyncSubmission> accepted = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            accepted.add(executor.submit(AsyncExecutorTestFixture.student(501L),
                    AsyncExecutorTestFixture.studentRequest()));
        }
        AsyncExecutorTestFixture.await("4 个 worker 占满、2 个任务排队",
                () -> fixture.model().arrivals() == 4 && executor.queuedTaskCount() == 2);
        List<Long> neverStarted = List.of(accepted.get(4).runId(), accepted.get(5).runId());

        executor.shutdown();

        for (long runId : neverStarted) {
            BizAiAgentRun row = runs.require(runId);
            assertThat(row.getStatus())
                    .as("已创建但从未执行的行必须立刻收成 FAILED，而不是留在队列里")
                    .isEqualTo("FAILED");
            assertThat(row.getErrorType()).isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
            assertThat(row.getErrorMessage()).isEqualTo(AiAgentRunService.MESSAGE_INTERRUPTED);
        }
        assertThatThrownBy(() -> executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest()))
                .as("关闭后拒绝新任务")
                .isInstanceOf(AgentSubmissionException.class);
        assertThat(runs.all()).as("被拒绝的提交不得再创建行").hasSize(6);

        AsyncExecutorTestFixture.await("在跑的任务被中断后也到达终态（没有任何孤儿 RUNNING）",
                () -> runs.countByStatus("RUNNING") == 0);
    }

    @Test
    void anExpiredRunningRowIsRecoveredByTheListPagePath() {
        // 4 个 worker 占满，目标行留在队列里：它的 expires_at 到点时行仍然是 RUNNING
        // （队列等待正是"一条还能跑完的运行被 stale 恢复提前收走"的唯一现实场景）。
        for (int index = 0; index < 4; index++) {
            executor.submit(AsyncExecutorTestFixture.student(501L),
                    AsyncExecutorTestFixture.studentRequest("占用 worker " + index));
        }
        AsyncExecutorTestFixture.await("4 个 worker 全部进入图执行",
                () -> fixture.model().arrivals() == 4);
        AgentAsyncSubmission submission = executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest("排队中"));
        AsyncExecutorTestFixture.await("目标行在队列里", () -> executor.queuedTaskCount() == 1);
        // 模拟 worker 消失 / 服务重启：行还是 RUNNING，但已经超过 expires_at。
        runs.expire(submission.runId());

        runs.service().list(AsyncExecutorTestFixture.student(501L), "STUDENT_DRIVING", 1, 20);

        BizAiAgentRun recovered = runs.require(submission.runId());
        assertThat(recovered.getStatus())
                .as("过期 RUNNING 必须在读路径上先收成 FAILED，页面才不会永远轮询")
                .isEqualTo("FAILED");
        assertThat(recovered.getErrorType()).isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
        assertThat(recovered.getCompletedAt()).isNotNull();
        assertThat(recovered.getDurationMs())
                .as("recoverStale 的 setSql 耗时子句必须真的被执行（夹具不静默丢弃更新子句）")
                .isEqualTo(Duration.between(recovered.getStartedAt(), recovered.getCompletedAt())
                        .toMillis());
        assertThat(runs.countByStatus("RUNNING"))
                .as("只有过期的那一行被收走，在跑的四行不受影响")
                .isEqualTo(4);

        fixture.releaseBlockedCalls();
        AsyncExecutorTestFixture.await("在跑的四行到达终态", () -> runs.countByStatus("RUNNING") == 0);
        assertThat(runs.require(submission.runId()).getStatus())
                .as("被 stale 恢复收走的行不会因为 worker 之后取到它而复活")
                .isEqualTo("FAILED");
    }
}
