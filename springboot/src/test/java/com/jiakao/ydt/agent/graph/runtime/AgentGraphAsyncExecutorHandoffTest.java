package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.AgentQueueFullException;
import com.jiakao.ydt.agent.graph.async.AgentSubmissionException;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 15 fix round 1（Important 1）：<strong>交接窗口</strong>的确定性回归。
 *
 * <p>缺陷形状：任务的 {@code finally} 先归还准入许可，worker 之后才从<em>有界队列</em>里取走下一个
 * 任务。于是存在一个真实窗口——"许可已空出、队列仍满"——此时并发提交会拿到许可、建好行，却被
 * {@code AbortPolicy} 拒掉：调用方看到的是 {@link AgentSubmissionException} 与一条多余的
 * {@code FAILED} 行，而不是容量边界 {@link AgentQueueFullException}。</p>
 *
 * <p>本用例把这个窗口<strong>撑开成确定性的</strong>：池子是一个 {@link ThreadPoolExecutor} 子类，
 * 它的 {@code afterExecute} 在第一次任务结束时停在闸门上——此时许可已归还、队列仍满、worker 还没
 * 取下一个任务。随后一个真实提交必然撞上真实的 {@code RejectedExecutionException}；
 * {@link AgentGraphAsyncExecutor#handOff} 必须在窗口内重试，等闸门放开、队列腾出空位后成功交接。
 * 没有重试的实现在这里会立刻抛 {@code AgentSubmissionException}，用例随即失败。</p>
 *
 * <p>它只关心准入与交接，因此执行服务是 mock：真正的图/事实/轨迹行为由
 * {@code AsyncExecutorCapacityTest} 与 {@code AsyncRunRecoveryTest} 用真实执行服务覆盖。</p>
 *
 * <p><b>为什么本用例住在 {@code runtime} 包（Task 16 fix round 1，Minor 3）</b>：
 * {@link AgentGraphExecutionService.Prepared} 的规范构造器带一个外部无法命名的签发标记
 * （Task 16 carry-over 3），所以包外没有可编译的句柄构造调用。与执行服务同包之后，本用例用
 * <strong>真实</strong>句柄（而不是 Mockito 的 mock 记录）驱动交接与结算，因此
 * {@code prepared.runId()}/{@code request()}/{@code submission()} 都是真值，
 * 也不需要任何"只为测试存在的签发方法"留在生产类上。</p>
 */
class AgentGraphAsyncExecutorHandoffTest {

    private static final int WORKERS = 1;
    private static final int QUEUE = 1;

    /** 真实句柄使用的 runId；断言 {@code execute} 拿到的就是这一条运行。 */
    private static final long RUN_ID = 901L;

    private final AgentGraphExecutionService executionService =
            mock(AgentGraphExecutionService.class);

    private AgentGraphAsyncExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch releaseRun = new CountDownLatch(1);
        CountDownLatch workerParked = new CountDownLatch(1);
        CountDownLatch openParkingGate = new CountDownLatch(1);
        CountDownLatch rejectedOnce = new CountDownLatch(1);
        CountDownLatch allExecuted = new CountDownLatch(3);
        CountDownLatch allSettled = new CountDownLatch(3);

        AgentGraphExecutionService.Prepared prepared = prepared("A");
        when(executionService.prepareAsync(any(), any(), any())).thenReturn(prepared);
        when(executionService.isStillRunning(any())).thenReturn(true);
        ArgumentCaptor<AgentGraphExecutionService.Prepared> handedOver =
                ArgumentCaptor.forClass(AgentGraphExecutionService.Prepared.class);
        when(executionService.execute(handedOver.capture())).thenAnswer(invocation -> {
            allExecuted.countDown();
            running.countDown();
            releaseRun.await(10, TimeUnit.SECONDS);
            return null;
        });

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                WORKERS, WORKERS, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
                runnable -> {
                    Thread thread = new Thread(runnable, "task15-handoff-window");
                    thread.setDaemon(true);
                    return thread;
                },
                (task, rejected) -> {
                    // 与 AbortPolicy 相同的语义，只是把"真的拒过一次"记下来。
                    rejectedOnce.countDown();
                    throw new RejectedExecutionException("task15: 队列已满");
                }) {
            @Override
            protected void afterExecute(Runnable task, Throwable failure) {
                super.afterExecute(task, failure);
                // afterExecute 发生在 AsyncTask.run() 的 finally { settle(); } 归还准入许可之后，
                // 因此在这里计数能与主线程的 availableCapacity() 断言建立严格的 happens-before。
                allSettled.countDown();
                // 停在这里 = 许可已归还、队列仍满、worker 尚未取走下一个任务：
                // 正是"许可与队列空位在不同时刻归还"的那个窗口。
                workerParked.countDown();
                try {
                    openParkingGate.await(10, TimeUnit.SECONDS);
                }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        executor = new AgentGraphAsyncExecutor(executionService, WORKERS, QUEUE, pool);

        // A 占住唯一的 worker（阻塞在 execute 里），B 排进唯一的队列位置。
        executor.submit(student(), request("A"));
        assertThat(running.await(10, TimeUnit.SECONDS)).as("A 已经进入执行").isTrue();
        executor.submit(student(), request("B"));

        // 放开 A：A 的 finally 归还许可，worker 在 afterExecute 停住 —— 窗口被撑开。
        releaseRun.countDown();
        assertThat(workerParked.await(10, TimeUnit.SECONDS)).as("worker 停在窗口里").isTrue();

        // C 在另一个线程提交：它会先撞上真实拒绝（队列 1/1、workerCount == core），
        // 然后必须靠 handOff 的重试跨过窗口。
        FutureTask<AgentAsyncSubmission> third = new FutureTask<>(
                () -> executor.submit(student(), request("C")));
        Thread submitter = new Thread(third, "task15-handoff-window-submitter");
        submitter.setDaemon(true);
        submitter.start();

        assertThat(rejectedOnce.await(10, TimeUnit.SECONDS))
                .as("这次提交必须真的撞上一次池拒绝，否则本用例没有覆盖到窗口")
                .isTrue();
        assertThat(third.isDone())
                .as("被拒之后 handOff 必须在重试，而不是立刻把提交判成失败")
                .isFalse();

        // 放开窗口：worker 取走 B，队列空出位置，重试因此成功。
        openParkingGate.countDown();
        AgentAsyncSubmission submission = third.get(10, TimeUnit.SECONDS);

        assertThat(submission.status()).isEqualTo(AgentAsyncSubmission.STATUS_RUNNING);
        assertThat(allExecuted.await(10, TimeUnit.SECONDS)).as("A/B/C 都被真正执行").isTrue();
        assertThat(allSettled.await(10, TimeUnit.SECONDS)).as("A/B/C 均已退出 run() 并归还准入许可").isTrue();
        assertThat(executor.availableCapacity()).isEqualTo(2);
        // 真实句柄被原样交接（不是 mock）：runId 与请求都是真值，因此本用例覆盖的正是它使用的句柄。
        assertThat(handedOver.getAllValues()).isNotEmpty();
        assertThat(handedOver.getAllValues())
                .allSatisfy(handle -> {
                    assertThat(handle.runId()).isEqualTo(RUN_ID);
                    assertThat(handle.request().input()).isNotBlank();
                    assertThat(handle.submission().runId()).isEqualTo(RUN_ID);
                });
        verify(executionService, never()).abandon(any());
        verify(executionService, times(3)).execute(any());
    }

    /**
     * 关闭态在<strong>建行之前</strong>就拒绝：没有行，因此异常里没有 {@code runId}，
     * 也绝不会（哪怕是瞬时的）调用 {@code prepareAsync}。
     */
    @Test
    void closingRejectsNewSubmissionsWithoutCreatingARow() {
        executor = new AgentGraphAsyncExecutor(executionService, new AiAgentProperties());
        executor.shutdown();

        AgentSubmissionException failure = catchThrowableOfType(
                () -> executor.submit(student(), request("closed")),
                AgentSubmissionException.class);

        assertThat(failure.runId()).as("关闭态下还没有建行，因此没有 runId").isNull();
        verify(executionService, never()).prepareAsync(any(), any(), any());
        assertThatThrownBy(() -> executor.submit(student(), request("closed-again")))
                .isInstanceOf(AgentSubmissionException.class);
    }

    /**
     * 包内测试缝：{@link AgentGraphExecutionService.Prepared} 的签发标记是私有类型，因此包外无法
     * 命名它、也就无法 {@code new Prepared(...)}；本用例与执行服务同包，句柄在这里按"已建行"的
     * 真实字段形状构造（签发标记由执行服务给出，见 {@code preparedForTest} 之外的包内可见
     * {@code AgentGraphExecutionService#signedPrepared}）。
     */
    private static AgentGraphExecutionService.Prepared prepared(String input) {
        return AgentGraphExecutionService.signedPrepared(
                student(), request(input), RUN_ID, "handoff-test",
                System.nanoTime() + TimeUnit.SECONDS.toNanos(60));
    }

    private static AgentGraphRequest request(String input) {
        return AgentGraphRequest.forStudent("STUDY_PLAN", input, 30, 1, 3)
                .withEntrance(AgentGraphExecutionService.STUDENT_GRAPH_ID,
                        AgentGraphExecutionService.STUDENT_AGENT_TYPE);
    }

    private static SecurityUser student() {
        return new SecurityUser(501L, "student", "", "STUDENT", null, true);
    }
}
