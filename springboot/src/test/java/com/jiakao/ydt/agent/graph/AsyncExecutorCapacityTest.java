package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.AgentQueueFullException;
import com.jiakao.ydt.agent.graph.async.AgentSubmissionException;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.entity.BizAiAgentRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Task 15：异步执行器的容量准入合同（设计 §9.2）。
 *
 * <p>核心断言不是"第 13 个被拒绝"这一件事，而是<strong>被拒绝的那一刻容量真的满了</strong>：
 * 4 个 worker 已经在图里跑（stub 模型屏障上的到达计数 == 4），队列里真的排着 8 个任务，
 * 12 条 {@code RUNNING} 行都已落库。只有这样，"第 13 个被拒绝且总 RUNNING 仍是 12"
 * 才证明的是准入顺序（先容量、后建行），而不是恰好碰上别的时序。</p>
 *
 * <p>第二个合同是"交接失败不留孤儿"：{@code execute} 交接抛错时，已经建好的那一行必须立刻
 * 变成 {@code FAILED}，容量也必须立刻还回来（后续提交照常成功）。</p>
 *
 * <p>第三个合同是 Task 11 的遗留项：异步 worker 线程上的学生图运行<strong>仍然</strong>拿到
 * 服务端知识科目（{@code AgentGraphRegistry.runAsync} 与执行器路径各证一次）。</p>
 */
class AsyncExecutorCapacityTest {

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
    void admitsFourRunningAndEightQueuedThenRejectsImmediately() {
        // 固定形状：4 工作线程 + 8 排队（生产缺省来自 ai.agent.graph.executor）。
        assertThat(executor.workerCount()).isEqualTo(4);
        assertThat(executor.queueCapacity()).isEqualTo(8);
        assertThat(executor.totalCapacity()).isEqualTo(12);

        List<AgentAsyncSubmission> accepted = new ArrayList<>();
        for (int index = 0; index < 12; index++) {
            accepted.add(executor.submit(AsyncExecutorTestFixture.student(501L),
                    AsyncExecutorTestFixture.studentRequest()));
        }

        assertThat(accepted).hasSize(12);
        assertThat(accepted).extracting(AgentAsyncSubmission::runId).doesNotHaveDuplicates();
        assertThat(accepted).allSatisfy(submission -> {
            assertThat(submission.status()).isEqualTo(AgentAsyncSubmission.STATUS_RUNNING);
            assertThat(submission.graphId()).isEqualTo(AsyncExecutorTestFixture.STUDENT_GRAPH_ID);
        });

        // 真实的饱和：4 个 worker 已经进入图执行（stub 模型的第一次调用），队列里 8 个任务。
        AsyncExecutorTestFixture.await("4 个 worker 进入图执行且队列已满 8",
                () -> fixture.model().arrivals() == 4 && executor.queuedTaskCount() == 8);
        assertThat(executor.availableCapacity()).isZero();
        assertThat(runs.countByStatus("RUNNING")).isEqualTo(12);

        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest()))
                .isInstanceOf(AgentQueueFullException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt).toMillis())
                .as("队列满必须在准入处立即拒绝，绝不等待正在跑的任务")
                .isLessThan(2_000L);

        assertThat(runs.countByStatus("RUNNING"))
                .as("第 13 次提交在创建运行记录之前就被拒绝")
                .isEqualTo(12);
        assertThat(runs.all()).as("被拒绝的提交不得留下任何孤儿行").hasSize(12);

        // 放开屏障：12 条运行都必须到达终态（正常完成路径也不留孤儿 RUNNING）。
        fixture.releaseBlockedCalls();
        AsyncExecutorTestFixture.await("12 条运行全部到达终态",
                () -> runs.countByStatus("RUNNING") == 0);
        AsyncExecutorTestFixture.await("容量全部归还", () -> executor.availableCapacity() == 12);
    }

    @Test
    void failedHandoffAfterRunCreationMarksTheRunFailedAndReleasesCapacity() {
        // 受保护的交接缝：子类注入一次真实的 RejectedExecutionException（与关闭竞态同一条出口），
        // 之后恢复正常交接，用来证明容量与记录都被正确结算。
        AtomicBoolean handoffFailsOnce = new AtomicBoolean(true);
        AgentGraphAsyncExecutor failing = new AgentGraphAsyncExecutor(
                fixture.executionService(), fixture.properties()) {
            @Override
            protected void handOff(Runnable task) {
                if (handoffFailsOnce.compareAndSet(true, false)) {
                    throw new RejectedExecutionException("Task 15 测试注入的交接失败");
                }
                super.handOff(task);
            }
        };
        try {
            AgentSubmissionException failure = catchThrowableOfType(
                    () -> failing.submit(AsyncExecutorTestFixture.student(501L),
                            AsyncExecutorTestFixture.studentRequest()),
                    AgentSubmissionException.class);

            assertThat(failure.runId())
                    .as("提交失败必须带上那条已经被写成 FAILED 的运行记录 ID")
                    .isEqualTo(runs.findLast().getId());
            BizAiAgentRun failed = runs.findLast();
            assertThat(failed).as("交接失败发生在建行之后，因此必须留下一条已经收场的行").isNotNull();
            assertThat(failed.getStatus()).isEqualTo("FAILED");
            assertThat(failed.getErrorType()).isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
            assertThat(failed.getErrorMessage()).isEqualTo(AiAgentRunService.MESSAGE_INTERRUPTED);
            assertThat(failed.getGraphId()).isEqualTo(AsyncExecutorTestFixture.STUDENT_GRAPH_ID);
            assertThat(failing.availableCapacity()).as("交接失败必须立刻释放容量").isEqualTo(12);
            assertThat(failing.queuedTaskCount()).isZero();

            AgentAsyncSubmission next = failing.submit(AsyncExecutorTestFixture.student(501L),
                    AsyncExecutorTestFixture.studentRequest());
            assertThat(next.status()).isEqualTo(AgentAsyncSubmission.STATUS_RUNNING);
            assertThat(runs.all()).as("下一次提交仍然创建自己的独立记录").hasSize(2);
        }
        finally {
            failing.shutdown();
        }
    }

    // ------------------------------------------------------------------
    // Task 11 carry-over：异步路径的服务端知识通道（§11.2 的 serverSubject）
    // ------------------------------------------------------------------

    /**
     * 学生异步运行在 worker 线程上跑到知识专家时，{@code KNOWLEDGE_SEARCH} 拿到的仍然是
     * <strong>服务端</strong>科目与检索词。
     *
     * <p>事实阶段的知识读取被 stub 工具拒绝（可选工具只降级），因此
     * {@link AsyncExecutorTestFixture#knowledgeContexts()} 里留下的只可能是图内专家的那一次调用：
     * 如果 worker 路径没有把 {@code KnowledgeInputs} 带进 {@code runTraced}，这次调用会带着
     * {@code null} 科目进来并抛错（与生产工具一致），运行会降级甚至失败——断言因此真的有区分度。</p>
     */
    @Test
    void studentAsyncRunKeepsTheServerOwnedKnowledgeSubject() {
        fixture.routeToKnowledgeExpertFirst();
        fixture.releaseBlockedCalls();

        executor.submit(AsyncExecutorTestFixture.student(501L),
                AsyncExecutorTestFixture.studentRequest());
        AsyncExecutorTestFixture.await("异步运行到达终态", () -> runs.countByStatus("RUNNING") == 0);

        List<com.jiakao.ydt.agent.tool.DrivingAgentToolContext> graphCalls = fixture.knowledgeContexts();
        assertThat(graphCalls).as("图内知识专家必须真的调用了一次 KNOWLEDGE_SEARCH").hasSize(1);
        assertThat(graphCalls.get(0).request().subject())
                .as("worker 线程上的图运行仍然拿到服务端科目")
                .isEqualTo(1);
        assertThat(graphCalls.get(0).request().goal())
                .as("检索词同样是服务端从已确认薄弱项派生的，而不是模型提出的参数")
                .isEqualTo("交通标志");
        assertThat(runs.findLast().getStatus())
                .as("事实阶段的可选知识读取失败只让交付物降级，图运行本身仍然正常收场")
                .isEqualTo("DEGRADED");
    }

    /**
     * 学生图的异步运行<strong>必须</strong>显式给出服务端知识输入：{@code runAsync} 不再有
     * "少写一个参数"的形状（Task 15 fix round 1 的裁定）。
     *
     * <p>显式传 {@link GraphToolCallbackFactory.KnowledgeInputs#NONE} 时，图内知识专家会拿到
     * {@code null} 科目并失败——这里锁定它<strong>诚实降级</strong>（返回 DEGRADED，不把异常抛给
     * 调用方）：缺口是真的，带服务端科目的调用才有意义。</p>
     */
    @Test
    void registryRunAsyncWithoutServerKnowledgeDegradesHonestly() {
        fixture.routeToKnowledgeExpertFirst();
        fixture.releaseBlockedCalls();

        AgentGraphResult result = fixture.registry().runAsync(
                AsyncExecutorTestFixture.STUDENT_GRAPH_ID,
                AsyncExecutorTestFixture.student(501L), "复习交通标志",
                GraphToolCallbackFactory.KnowledgeInputs.NONE);

        assertThat(result.status())
                .as("没有服务端科目时图不会把异常抛给调用方，而是走显式降级出口")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(fixture.knowledgeContexts()).as("知识专家确实被调用了一次").hasSize(1);
        assertThat(fixture.knowledgeContexts().get(0).request().subject())
                .as("KnowledgeInputs.NONE 没有服务端知识通道：工具因此收到 null 科目并失败")
                .isNull();
    }

    /**
     * 同一个 {@code runAsync} 带服务端知识输入时，图内知识专家拿到服务端科目与检索词。
     * 这正是 Task 15 必须补上的通道：异步调用方唯一的合法知识来源是服务端。
     */
    @Test
    void registryRunAsyncThreadsTheServerKnowledgeInputs() {
        fixture.routeToKnowledgeExpertFirst();
        fixture.releaseBlockedCalls();

        AgentGraphResult result = fixture.registry().runAsync(
                AsyncExecutorTestFixture.STUDENT_GRAPH_ID,
                AsyncExecutorTestFixture.student(501L), "复习交通标志",
                new GraphToolCallbackFactory.KnowledgeInputs(1, "交通标志"));

        assertThat(result.orchestration().graphId())
                .isEqualTo(AsyncExecutorTestFixture.STUDENT_GRAPH_ID);
        assertThat(fixture.knowledgeContexts()).hasSize(1);
        assertThat(fixture.knowledgeContexts().get(0).request().subject()).isEqualTo(1);
        assertThat(fixture.knowledgeContexts().get(0).request().goal()).isEqualTo("交通标志");
    }
}
