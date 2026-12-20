package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * SPEC-04 FR-04-01 / NFR-04-01 / NFR-04-08 / AC-04-11：L2 确定性并发 SQL 取证器。
 *
 * <p>纯只读 Java SQL 取证（0 次 LLM 调用），使用独立的有界守护线程池（{@code agent-l2-facts-*}，
 * 绝不使用 {@code ForkJoinPool.commonPool()} 或 {@code CallerRunsPolicy}），并按单次运行施加
 * {@link Semaphore} 严格封顶并发度 {@code <= 2}。</p>
 *
 * <p>结果按声明顺序固定装配，绝不依赖线程完成先后顺序；所有查询严格绑定服务端解析的身份 Scope。</p>
 */
@Slf4j
@Component
public class DeterministicFactCollector {

    public static final String PARTIAL_FACTS_CAVEAT = "部分事实读取失败，结果仅基于成功读取的数据";
    private static final String TRACE_SUCCEEDED = "SUCCEEDED";
    private static final String TRACE_FAILED = "FAILED";

    private static final int POOL_CORE_THREADS = 2;
    private static final int POOL_MAX_THREADS = 8;
    private static final int POOL_QUEUE_CAPACITY = 64;
    private static final long POOL_KEEP_ALIVE_SECONDS = 30L;

    private final AiAgentProperties properties;
    private final RoleAgentResultAssembler roleResultAssembler;
    private final ThreadPoolExecutor executor;

    /**
     * 具名只读事实采集任务（用于多只读 SQL 独立并发 fan-out，且保持输入声明顺序）。
     */
    public record NamedFactTask(String toolName, Supplier<RoleAgentFactBundle> supplier) {
        public NamedFactTask {
            if (toolName == null || toolName.isBlank()) {
                throw new IllegalArgumentException("toolName 不能为空");
            }
            Objects.requireNonNull(supplier, "supplier");
        }
    }

    @Autowired
    public DeterministicFactCollector(AiAgentProperties properties,
                                      RoleAgentResultAssembler roleResultAssembler) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.roleResultAssembler = Objects.requireNonNull(roleResultAssembler, "roleResultAssembler");
        this.executor = createBoundedExecutor();
    }

    public DeterministicFactCollector(AiAgentProperties properties) {
        this(properties, new RoleAgentResultAssembler());
    }

    private static ThreadPoolExecutor createBoundedExecutor() {
        AtomicInteger threadSeq = new AtomicInteger();
        ThreadFactory daemonFactory = runnable -> {
            Thread thread = new Thread(runnable, "agent-l2-facts-" + threadSeq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                POOL_CORE_THREADS,
                POOL_MAX_THREADS,
                POOL_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(POOL_QUEUE_CAPACITY),
                daemonFactory,
                new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public int effectiveConcurrency() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null
                ? AiAgentProperties.Graph.MAX_STAGE4_CONCURRENCY
                : graph.effectiveDeterministicFactsConcurrency();
    }

    // ------------------------------------------------------------------
    // STUDENT L2 deterministic concurrent fact collection
    // ------------------------------------------------------------------

    public DeterministicFactSnapshot.StudentFactsSnapshot collectStudentFacts(
            StudentAgentScopeResolver.StudentScope scope,
            DrivingAgentToolContext ctx,
            StudentProfileTool profileTool,
            MockExamStatsTool examTool,
            WrongBookTool wrongBookTool,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis) {
        return collectStudentFacts(scope, ctx, profileTool, examTool, wrongBookTool,
                recorder, remainingTimeoutMillis, LocalDateTime.now());
    }

    public DeterministicFactSnapshot.StudentFactsSnapshot collectStudentFacts(
            StudentAgentScopeResolver.StudentScope scope,
            DrivingAgentToolContext ctx,
            DrivingAgentToolRegistry toolRegistry,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis,
            LocalDateTime factCutoffAt) {
        Objects.requireNonNull(toolRegistry, "toolRegistry");
        Supplier<StudentProfileTool.Result> profileSupplier = toolRegistry.names().contains(StudentProfileTool.NAME)
                ? () -> (StudentProfileTool.Result) toolRegistry.require(StudentProfileTool.NAME).execute(ctx)
                : null;
        Supplier<MockExamStatsTool.Stats> examSupplier = () ->
                (MockExamStatsTool.Stats) toolRegistry.require(MockExamStatsTool.NAME).execute(ctx);
        Supplier<WrongBookTool.Result> wrongBookSupplier = toolRegistry.names().contains(WrongBookTool.NAME)
                ? () -> (WrongBookTool.Result) toolRegistry.require(WrongBookTool.NAME).execute(ctx)
                : null;
        Supplier<StudentQuestionActionTool.Result> questionActionSupplier =
                toolRegistry.names().contains(StudentQuestionActionTool.NAME)
                        ? () -> (StudentQuestionActionTool.Result) toolRegistry.require(StudentQuestionActionTool.NAME).execute(ctx)
                        : null;
        Supplier<StudentProgressContextTool.Result> progressSupplier =
                toolRegistry.names().contains(StudentProgressContextTool.NAME)
                        ? () -> (StudentProgressContextTool.Result) toolRegistry.require(StudentProgressContextTool.NAME).execute(ctx)
                        : null;
        return collectStudentFactsInternal(scope, ctx, profileSupplier, examSupplier, wrongBookSupplier,
                questionActionSupplier, progressSupplier, recorder, remainingTimeoutMillis, factCutoffAt);
    }

    public DeterministicFactSnapshot.StudentFactsSnapshot collectStudentFacts(
            StudentAgentScopeResolver.StudentScope scope,
            DrivingAgentToolContext ctx,
            StudentProfileTool profileTool,
            MockExamStatsTool examTool,
            WrongBookTool wrongBookTool,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis,
            LocalDateTime factCutoffAt) {
        Objects.requireNonNull(examTool, "examTool");
        return collectStudentFactsInternal(
                scope, ctx,
                profileTool == null ? null : () -> profileTool.execute(ctx),
                () -> examTool.execute(ctx),
                wrongBookTool == null ? null : () -> wrongBookTool.execute(ctx),
                null, null,
                recorder, remainingTimeoutMillis, factCutoffAt);
    }

    private DeterministicFactSnapshot.StudentFactsSnapshot collectStudentFactsInternal(
            StudentAgentScopeResolver.StudentScope scope,
            DrivingAgentToolContext ctx,
            Supplier<StudentProfileTool.Result> profileSupplier,
            Supplier<MockExamStatsTool.Stats> examSupplier,
            Supplier<WrongBookTool.Result> wrongBookSupplier,
            Supplier<StudentQuestionActionTool.Result> questionActionSupplier,
            Supplier<StudentProgressContextTool.Result> progressSupplier,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis,
            LocalDateTime factCutoffAt) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(examSupplier, "examSupplier");
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");

        verifyStudentScope(scope, ctx);
        if (remainingTimeoutMillis <= 0L) {
            throw new BusinessException(504, "TIMEOUT: Agent 执行超时");
        }

        int concurrency = effectiveConcurrency();
        Semaphore runGate = new Semaphore(concurrency);
        AtomicInteger activeInRun = new AtomicInteger();
        AtomicInteger peakInRun = new AtomicInteger();
        long deadlineNanos = deadlineNanos(remainingTimeoutMillis);
        String parentSpanId = recorder == null ? "" : recorder.currentSpanId();

        // Submit independent read-only branches bounded by per-run Semaphore(<= 2)
        BranchHandle<StudentProfileTool.Result> profileHandle = submitBranch(
                StudentProfileTool.NAME,
                profileSupplier,
                runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        BranchHandle<MockExamStatsTool.Stats> examHandle = submitBranch(
                MockExamStatsTool.NAME,
                examSupplier,
                runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        BranchHandle<WrongBookTool.Result> wrongBookHandle = submitBranch(
                WrongBookTool.NAME,
                wrongBookSupplier,
                runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        BranchHandle<StudentQuestionActionTool.Result> questionActionHandle = questionActionSupplier == null
                ? null
                : submitBranch(
                        StudentQuestionActionTool.NAME,
                        questionActionSupplier,
                        runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        BranchHandle<StudentProgressContextTool.Result> progressHandle = progressSupplier == null
                ? null
                : submitBranch(
                        StudentProgressContextTool.NAME,
                        progressSupplier,
                        runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        // Await required MOCK_EXAM_STATS first so slow optional branches never starve it
        BranchOutcome<MockExamStatsTool.Stats> examOutcome = awaitBranch(examHandle, deadlineNanos, recorder);
        if (!examOutcome.succeeded() || examOutcome.value() == null) {
            cancelQuietly(profileHandle);
            cancelQuietly(wrongBookHandle);
            cancelQuietly(questionActionHandle);
            cancelQuietly(progressHandle);
            if (examOutcome.timedOut()) {
                throw new BusinessException(504, "TIMEOUT: Agent 执行超时");
            }
            Throwable cause = examOutcome.error();
            if (cause instanceof SecurityException sec) {
                throw sec;
            }
            if (cause instanceof BusinessException biz) {
                throw biz;
            }
            if (examOutcome.succeeded()) {
                throw new BusinessException(502, "TOOL_FAILURE: 模拟考试事实不可用，无法生成建议");
            }
            throw new BusinessException(502, "TOOL_FAILURE: Agent 数据读取失败");
        }

        BranchOutcome<StudentProfileTool.Result> profileOutcome = awaitBranch(profileHandle, deadlineNanos, recorder);
        if (profileOutcome.error() instanceof SecurityException sec) {
            cancelQuietly(wrongBookHandle);
            cancelQuietly(questionActionHandle);
            cancelQuietly(progressHandle);
            throw sec;
        }

        BranchOutcome<WrongBookTool.Result> wrongBookOutcome = awaitBranch(wrongBookHandle, deadlineNanos, recorder);
        if (wrongBookOutcome.error() instanceof SecurityException sec) {
            cancelQuietly(questionActionHandle);
            cancelQuietly(progressHandle);
            throw sec;
        }

        StudentQuestionActionTool.Result questionActions = null;
        BranchOutcome<StudentQuestionActionTool.Result> questionActionOutcome = null;
        boolean questionActionsFailed = false;
        if (questionActionHandle != null) {
            questionActionOutcome = awaitBranch(questionActionHandle, deadlineNanos, recorder);
            if (questionActionOutcome.error() instanceof SecurityException sec) {
                cancelQuietly(progressHandle);
                throw sec;
            }
            questionActions = questionActionOutcome.succeeded() ? questionActionOutcome.value() : null;
            questionActionsFailed = questionActions == null;
        }

        StudentProgressContextTool.Result progressContext = null;
        BranchOutcome<StudentProgressContextTool.Result> progressOutcome = null;
        boolean progressFailed = false;
        if (progressHandle != null) {
            progressOutcome = awaitBranch(progressHandle, deadlineNanos, recorder);
            if (progressOutcome.error() instanceof SecurityException sec) {
                throw sec;
            }
            progressContext = progressOutcome.succeeded() ? progressOutcome.value() : null;
            progressFailed = progressContext == null;
        }

        StudentProfileTool.Result profile = profileOutcome.succeeded() ? profileOutcome.value() : null;
        MockExamStatsTool.Stats stats = examOutcome.value();
        WrongBookTool.Result wrongBook = wrongBookOutcome.succeeded() ? wrongBookOutcome.value() : null;

        boolean profileFailed = profile == null;
        boolean wrongBookFailed = wrongBook == null;
        boolean degraded = profileFailed || wrongBookFailed || questionActionsFailed || progressFailed;

        // Deterministic fixed step order: STUDENT_PROFILE -> MOCK_EXAM_STATS -> WRONG_BOOK
        // -> [STUDENT_QUESTION_ACTIONS] -> [STUDENT_PROGRESS]
        List<DrivingAgentStep> steps = new ArrayList<>(5);
        steps.add(toStudentStep(StudentProfileTool.NAME, profileOutcome, profile != null));
        steps.add(toStudentStep(MockExamStatsTool.NAME, examOutcome, true));
        steps.add(toStudentStep(WrongBookTool.NAME, wrongBookOutcome, wrongBook != null));
        if (questionActionOutcome != null) {
            steps.add(toStudentStep(StudentQuestionActionTool.NAME, questionActionOutcome, questionActions != null));
        }
        if (progressOutcome != null) {
            steps.add(toStudentStep(StudentProgressContextTool.NAME, progressOutcome, progressContext != null));
        }

        List<String> caveats = new ArrayList<>();
        if (!stats.hasHistory()) {
            caveats.add("当前时间范围内没有可用的理论练习记录，未填充虚构的分数或次数。");
        }
        caveats.add("理论数据仅覆盖模拟考试与错题本记录；模拟考试次数不等于全部刷题次数。");
        if (profileFailed) {
            caveats.add("学员档案读取失败或超时，已降级忽略。");
        }
        if (wrongBookFailed) {
            caveats.add("错题本读取失败或超时，已降级忽略。");
        }
        if (questionActionsFailed) {
            caveats.add("收藏与标记记录读取失败或超时，已降级忽略。");
        }
        if (progressFailed) {
            caveats.add("报考与约车进度读取失败或超时，已降级忽略。");
        }
        if (degraded) {
            caveats.add(PARTIAL_FACTS_CAVEAT);
        }

        boolean empty = !stats.hasHistory() && (wrongBook == null || wrongBook.questionCount() == 0);
        return new DeterministicFactSnapshot.StudentFactsSnapshot(
                profile,
                stats,
                wrongBook,
                steps,
                caveats,
                degraded,
                empty,
                factCutoffAt,
                peakInRun.get(),
                questionActions,
                progressContext);
    }

    // ------------------------------------------------------------------
    // ROLE (COACH / SCHOOL / ADMIN) L2 deterministic fact collection
    // ------------------------------------------------------------------

    public DeterministicFactSnapshot.RoleFactsSnapshot collectRoleFacts(
            RoleAgentAnalysisType analysisType,
            AgentScope scope,
            int periodDays,
            LocalDateTime factCutoffAt,
            RoleAgentFactCollector factCollector,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis) {
        Objects.requireNonNull(analysisType, "analysisType");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");
        Objects.requireNonNull(factCollector, "factCollector");
        verifyRoleScope(analysisType, scope, periodDays);
        if (remainingTimeoutMillis <= 0L) {
            throw new BusinessException(504, "TIMEOUT: Agent 执行超时");
        }

        int concurrency = effectiveConcurrency();
        Semaphore runGate = new Semaphore(concurrency);
        AtomicInteger activeInRun = new AtomicInteger();
        AtomicInteger peakInRun = new AtomicInteger();
        long deadlineNanos = deadlineNanos(remainingTimeoutMillis);
        String parentSpanId = recorder == null ? "" : recorder.currentSpanId();

        String toolName = analysisType.factToolName();
        BranchHandle<RoleAgentFactCollector.RoleFacts> handle = submitBranch(
                toolName,
                () -> factCollector.collect(scope, analysisType, periodDays, factCutoffAt),
                runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId);

        BranchOutcome<RoleAgentFactCollector.RoleFacts> outcome = awaitBranch(handle, deadlineNanos, recorder);
        if (!outcome.succeeded() || outcome.value() == null) {
            if (outcome.timedOut()) {
                throw new BusinessException(504, "TIMEOUT: Agent 执行超时");
            }
            Throwable cause = outcome.error();
            if (cause instanceof SecurityException sec) {
                throw sec;
            }
            if (cause instanceof BusinessException biz) {
                throw biz;
            }
            throw new BusinessException(502, "TOOL_FAILURE: 角色 Agent 数据读取失败");
        }

        RoleAgentFactCollector.RoleFacts collected = outcome.value();
        RoleAgentFactBundle bundle = collected.bundle();
        boolean partial = collected.partial();

        List<String> caveats = new ArrayList<>(bundle.caveats());
        if (partial) {
            caveats.add(PARTIAL_FACTS_CAVEAT);
        }
        AiAgentToolTrace trace = new AiAgentToolTrace(toolName, TRACE_SUCCEEDED, null);
        return new DeterministicFactSnapshot.RoleFactsSnapshot(
                bundle,
                List.of(trace),
                caveats,
                partial,
                bundle.isEmpty(),
                factCutoffAt,
                peakInRun.get());
    }

    /**
     * 基于 {@link RoleAgentToolRegistry} 将该分析类型下的只读 SQL 工具展开为 {@link NamedFactTask}
     * 列表并以有界并发（≤ 2）确定性采集与合并。
     */
    public DeterministicFactSnapshot.RoleFactsSnapshot collectRoleFacts(
            RoleAgentAnalysisType analysisType,
            AgentScope scope,
            int periodDays,
            LocalDateTime factCutoffAt,
            RoleAgentToolRegistry toolRegistry,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis) {
        Objects.requireNonNull(analysisType, "analysisType");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");
        Objects.requireNonNull(toolRegistry, "toolRegistry");
        verifyRoleScope(analysisType, scope, periodDays);

        Set<String> toolNames = new LinkedHashSet<>();
        toolNames.add(analysisType.factToolName());
        toolNames.addAll(analysisType.fixedToolNames());

        RoleAgentToolContext toolContext = new RoleAgentToolContext(
                scope, analysisType, periodDays, false, factCutoffAt);

        List<NamedFactTask> tasks = new ArrayList<>();
        for (String toolName : toolNames) {
            if (!toolRegistry.names().contains(toolName)) {
                continue;
            }
            RoleAgentTool tool = toolRegistry.require(toolName);
            if (tool.owner() != analysisType.roleAgentType()) {
                throw new BusinessException(403, "当前角色不允许该 Tool");
            }
            tasks.add(new NamedFactTask(toolName, () -> tool.execute(toolContext)));
        }
        return collectRoleFacts(analysisType, scope, factCutoffAt, tasks, recorder, remainingTimeoutMillis);
    }

    /**
     * 显式具名只读事实任务列表的有界并发（≤ 2）确定性取证与合并。
     */
    public DeterministicFactSnapshot.RoleFactsSnapshot collectRoleFacts(
            RoleAgentAnalysisType analysisType,
            AgentScope scope,
            LocalDateTime factCutoffAt,
            List<NamedFactTask> tasks,
            AgentTrajectoryRecorder recorder,
            long remainingTimeoutMillis) {
        Objects.requireNonNull(analysisType, "analysisType");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");
        Objects.requireNonNull(tasks, "tasks");
        if (scope.agentType() != analysisType.roleAgentType()) {
            throw new BusinessException(403, "当前角色范围与分析类型不一致");
        }
        if (remainingTimeoutMillis <= 0L) {
            throw new BusinessException(504, "TIMEOUT: Agent 执行超时");
        }
        if (tasks.isEmpty()) {
            RoleAgentFactBundle emptyBundle = roleResultAssembler.merge(analysisType, List.of());
            return new DeterministicFactSnapshot.RoleFactsSnapshot(
                    emptyBundle, List.of(), emptyBundle.caveats(), false, true, factCutoffAt, 0);
        }

        int concurrency = effectiveConcurrency();
        Semaphore runGate = new Semaphore(concurrency);
        AtomicInteger activeInRun = new AtomicInteger();
        AtomicInteger peakInRun = new AtomicInteger();
        long deadlineNanos = deadlineNanos(remainingTimeoutMillis);
        String parentSpanId = recorder == null ? "" : recorder.currentSpanId();

        List<BranchHandle<RoleAgentFactBundle>> handles = new ArrayList<>(tasks.size());
        for (NamedFactTask task : tasks) {
            handles.add(submitBranch(
                    task.toolName(),
                    task.supplier(),
                    runGate, activeInRun, peakInRun, deadlineNanos, recorder, parentSpanId));
        }

        // Collect in EXACT task declaration order (deterministic regardless of completion order)
        List<RoleAgentFactBundle> orderedBundles = new ArrayList<>();
        List<AiAgentToolTrace> traces = new ArrayList<>(tasks.size());
        boolean partial = false;
        for (int i = 0; i < handles.size(); i++) {
            BranchHandle<RoleAgentFactBundle> handle = handles.get(i);
            BranchOutcome<RoleAgentFactBundle> outcome = awaitBranch(handle, deadlineNanos, recorder);
            if (outcome.error() instanceof SecurityException sec) {
                cancelRemaining(handles, i + 1);
                throw sec;
            }
            if (outcome.error() instanceof BusinessException biz && biz.getCode() == 403) {
                cancelRemaining(handles, i + 1);
                throw biz;
            }
            if (outcome.succeeded() && outcome.value() != null) {
                orderedBundles.add(outcome.value());
                traces.add(new AiAgentToolTrace(handle.toolName, TRACE_SUCCEEDED, null));
            } else {
                partial = true;
                String errMsg = outcome.timedOut() ? "工具读取超时" : "工具读取失败";
                traces.add(new AiAgentToolTrace(handle.toolName, TRACE_FAILED, errMsg));
                log.warn("l2_role_fact_task_failed role={} analysis={} tool={} timedOut={} errorType={}",
                        analysisType.roleAgentType(), analysisType, handle.toolName, outcome.timedOut(),
                        outcome.error() == null ? "NULL_RESULT" : outcome.error().getClass().getSimpleName());
            }
        }

        RoleAgentFactBundle merged = roleResultAssembler.merge(analysisType, orderedBundles);
        if (merged == null || merged.isEmpty()) {
            if (partial) {
                throw new BusinessException(502, "TOOL_FAILURE: 角色 Agent 数据读取失败");
            }
            RoleAgentFactBundle safeEmpty = merged != null
                    ? merged : new RoleAgentFactBundle(analysisType, List.of(), List.of(), List.of(), List.of(), factCutoffAt);
            return new DeterministicFactSnapshot.RoleFactsSnapshot(
                    safeEmpty, traces, safeEmpty.caveats(), false, true, factCutoffAt, peakInRun.get());
        }

        List<String> caveats = new ArrayList<>(merged.caveats());
        if (partial) {
            caveats.add(PARTIAL_FACTS_CAVEAT);
        }
        return new DeterministicFactSnapshot.RoleFactsSnapshot(
                merged,
                traces,
                caveats,
                partial,
                false,
                factCutoffAt,
                peakInRun.get());
    }

    // ------------------------------------------------------------------
    // Bounded concurrent branch execution helpers
    // ------------------------------------------------------------------

    private <T> BranchHandle<T> submitBranch(
            String toolName,
            Supplier<T> supplier,
            Semaphore runGate,
            AtomicInteger activeInRun,
            AtomicInteger peakInRun,
            long deadlineNanos,
            AgentTrajectoryRecorder recorder,
            String parentSpanId) {
        AtomicBoolean spanEnded = new AtomicBoolean(false);
        AgentTrajectoryRecorder.SpanHandle[] spanHolder = new AgentTrajectoryRecorder.SpanHandle[1];

        if (supplier == null) {
            return new BranchHandle<>(toolName, null, spanHolder, spanEnded,
                    new IllegalStateException("tool unavailable: " + toolName));
        }

        try {
            Future<T> future = executor.submit(() -> {
                long waitMs = remainingMillis(deadlineNanos);
                if (waitMs <= 0L) {
                    throw new TimeoutException("deadline exceeded before semaphore acquire");
                }
                boolean acquired = runGate.tryAcquire(waitMs, TimeUnit.MILLISECONDS);
                if (!acquired) {
                    throw new TimeoutException("semaphore wait timed out");
                }
                int current = activeInRun.incrementAndGet();
                peakInRun.accumulateAndGet(current, Math::max);
                AgentTrajectoryRecorder.SpanHandle span = null;
                if (recorder != null) {
                    span = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, toolName, parentSpanId,
                            "L2 确定性取证: " + toolName);
                    spanHolder[0] = span;
                }
                try {
                    T result = supplier.get();
                    boolean ok = result != null;
                    closeSpanAndRecordTool(recorder, span, spanEnded, toolName, ok,
                            ok ? "" : "TOOL_ERROR", ok ? "读取成功" : "工具返回空结果");
                    return result;
                } catch (Throwable ex) {
                    String errCategory = DegradedReasonCodeMapper.classifySpanError(ex);
                    closeSpanAndRecordTool(recorder, span, spanEnded, toolName, false,
                            errCategory, "读取失败");
                    throw ex;
                } finally {
                    activeInRun.decrementAndGet();
                    runGate.release();
                }
            });
            return new BranchHandle<>(toolName, future, spanHolder, spanEnded, null);
        } catch (RejectedExecutionException rejected) {
            log.warn("l2_fact_executor_rejected tool={}", toolName);
            if (recorder != null) {
                AgentTrajectoryRecorder.SpanHandle span = recorder.beginSpan(
                        AgentTrajectoryEvent.SPAN_TOOL, toolName, parentSpanId, "L2 确定性取证: " + toolName);
                closeSpanAndRecordTool(recorder, span, spanEnded, toolName, false, "TOOL_ERROR", "取证线程池饱和");
            }
            return new BranchHandle<>(toolName, null, spanHolder, spanEnded, rejected);
        }
    }

    private <T> BranchOutcome<T> awaitBranch(BranchHandle<T> handle,
                                             long deadlineNanos,
                                             AgentTrajectoryRecorder recorder) {
        if (handle.submitFailure != null) {
            return BranchOutcome.failed(handle.submitFailure, false);
        }
        Future<T> future = handle.future;
        if (future == null) {
            return BranchOutcome.failed(new IllegalStateException("missing future"), false);
        }
        try {
            T value;
            if (future.isDone()) {
                value = future.get();
            } else {
                long waitMs = remainingMillis(deadlineNanos);
                if (waitMs <= 0L) {
                    throw new TimeoutException("deadline exceeded");
                }
                value = future.get(waitMs, TimeUnit.MILLISECONDS);
            }
            return BranchOutcome.succeeded(value);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            closeSpanAndRecordTool(recorder, handle.spanHolder[0], handle.spanEnded,
                    handle.toolName, false, "TIMEOUT", "取证超时");
            return BranchOutcome.failed(timeout, true);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            closeSpanAndRecordTool(recorder, handle.spanHolder[0], handle.spanEnded,
                    handle.toolName, false, "TIMEOUT", "取证被中断");
            return BranchOutcome.failed(interrupted, true);
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause() != null ? exec.getCause() : exec;
            boolean timedOut = cause instanceof TimeoutException;
            return BranchOutcome.failed(cause, timedOut);
        } catch (RuntimeException ex) {
            return BranchOutcome.failed(ex, false);
        }
    }

    private static void closeSpanAndRecordTool(AgentTrajectoryRecorder recorder,
                                               AgentTrajectoryRecorder.SpanHandle span,
                                               AtomicBoolean spanEnded,
                                               String toolName,
                                               boolean ok,
                                               String errorCategory,
                                               String summary) {
        if (recorder == null) {
            return;
        }
        if (!spanEnded.compareAndSet(false, true)) {
            return;
        }
        recorder.recordTool(toolName, "{}", ok, summary);
        if (span != null) {
            recorder.endSpan(span,
                    ok ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_FAILED,
                    ok ? "" : errorCategory,
                    summary);
        }
    }

    private static void cancelQuietly(BranchHandle<?> handle) {
        if (handle != null && handle.future != null && !handle.future.isDone()) {
            handle.future.cancel(true);
        }
    }

    private static void cancelRemaining(List<? extends BranchHandle<?>> handles, int startIdx) {
        for (int i = startIdx; i < handles.size(); i++) {
            cancelQuietly(handles.get(i));
        }
    }

    private static DrivingAgentStep toStudentStep(String toolName, BranchOutcome<?> outcome, boolean hasValue) {
        DrivingAgentStep step = new DrivingAgentStep(toolName, Map.of());
        if (outcome.succeeded() && hasValue) {
            step.markSucceeded("读取成功");
        } else if (outcome.timedOut()) {
            step.markFailed("工具执行超时");
        } else {
            step.markFailed("工具执行失败");
        }
        return step;
    }

    private static void verifyStudentScope(StudentAgentScopeResolver.StudentScope scope,
                                           DrivingAgentToolContext ctx) {
        if (ctx.user() == null || !Roles.STUDENT.equalsIgnoreCase(ctx.user().getRoleCode())) {
            throw new BusinessException(403, "仅学生可以使用驾考 Agent");
        }
        if (!Objects.equals(scope.userId(), ctx.userId())) {
            throw new BusinessException(403, "当前身份范围与请求上下文不一致");
        }
    }

    private static void verifyRoleScope(RoleAgentAnalysisType analysisType, AgentScope scope, int periodDays) {
        if (scope.agentType() != analysisType.roleAgentType()) {
            throw new BusinessException(403, "当前角色范围与分析类型不一致");
        }
        if (periodDays < 1 || periodDays > 365) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
    }

    private static long deadlineNanos(long timeoutMillis) {
        long now = System.nanoTime();
        long budgetNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1L, timeoutMillis));
        return now > Long.MAX_VALUE - budgetNanos ? Long.MAX_VALUE : now + budgetNanos;
    }

    private static long remainingMillis(long deadlineNanos) {
        if (deadlineNanos == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            return 0L;
        }
        return Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
    }

    private record BranchHandle<T>(
            String toolName,
            Future<T> future,
            AgentTrajectoryRecorder.SpanHandle[] spanHolder,
            AtomicBoolean spanEnded,
            Throwable submitFailure) {
    }

    private record BranchOutcome<T>(boolean succeeded, T value, Throwable error, boolean timedOut) {
        static <T> BranchOutcome<T> succeeded(T value) {
            return new BranchOutcome<>(true, value, null, false);
        }

        static <T> BranchOutcome<T> failed(Throwable error, boolean timedOut) {
            return new BranchOutcome<>(false, null, error, timedOut);
        }
    }
}
