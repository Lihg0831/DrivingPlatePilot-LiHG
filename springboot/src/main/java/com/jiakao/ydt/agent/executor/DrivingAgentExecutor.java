package com.jiakao.ydt.agent.executor;

import com.jiakao.ydt.ai.AiRequestContextFilter;
import com.jiakao.ydt.agent.model.DrivingAgentPlan;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sequential bounded executor. It never resolves arbitrary class or method names.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：学生入口已改为统一图执行服务，工具调用由
 * 图链路四道门 + {@code GraphToolCallbackFactory} 承担，因此本类在生产链路上没有任何调用者，
 * 也不出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：{@code DrivingAgentWorkflowTest} 等既有单元测试直接构造它来锁定
 * 有界执行与超时语义。禁止把生产入口接回本类。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public class DrivingAgentExecutor {

    private static final Logger log = LoggerFactory.getLogger(DrivingAgentExecutor.class);
    private static final int DEFAULT_BOUNDARY_WORKERS = 4;
    private static final int DEFAULT_BOUNDARY_QUEUE_CAPACITY = 8;

    private final DrivingAgentToolRegistry registry;
    private final int maxToolCalls;
    private final long maxExecutionMillis;
    private final ToolExecutionBoundary executionBoundary;

    @Autowired
    public DrivingAgentExecutor(DrivingAgentToolRegistry registry, AiAgentProperties properties) {
        this(registry,
                properties == null ? 6 : properties.getMaxToolCalls(),
                properties == null ? 15000 : properties.getMaxExecutionMillis(),
                new ToolExecutionBoundary(DEFAULT_BOUNDARY_WORKERS, DEFAULT_BOUNDARY_QUEUE_CAPACITY, false));
    }

    /**
     * Direct construction is retained for source compatibility. Its daemon
     * boundary is deliberately independent from the Spring-owned boundary.
     */
    public DrivingAgentExecutor(DrivingAgentToolRegistry registry, int maxToolCalls) {
        this(registry, maxToolCalls, 15000);
    }

    /**
     * The two-argument execute method uses this executor's own local budget.
     * Service workflows must pass their parent absolute deadline instead.
     */
    public DrivingAgentExecutor(DrivingAgentToolRegistry registry, int maxToolCalls, long maxExecutionMillis) {
        this(registry, maxToolCalls, maxExecutionMillis,
                new ToolExecutionBoundary(DEFAULT_BOUNDARY_WORKERS, DEFAULT_BOUNDARY_QUEUE_CAPACITY, true));
    }

    /**
     * Test and operational constructor for a deliberately small boundary.
     * The pool is still instance-owned and daemon-backed for direct callers.
     */
    public DrivingAgentExecutor(
            DrivingAgentToolRegistry registry,
            int maxToolCalls,
            long maxExecutionMillis,
            int boundaryWorkers,
            int boundaryQueueCapacity) {
        this(registry, maxToolCalls, maxExecutionMillis,
                new ToolExecutionBoundary(boundaryWorkers, boundaryQueueCapacity, true));
    }

    private DrivingAgentExecutor(
            DrivingAgentToolRegistry registry,
            int maxToolCalls,
            long maxExecutionMillis,
            ToolExecutionBoundary executionBoundary) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.maxToolCalls = Math.max(1, maxToolCalls);
        this.maxExecutionMillis = Math.max(1, maxExecutionMillis);
        this.executionBoundary = Objects.requireNonNull(executionBoundary, "executionBoundary");
    }

    public ExecutionResult execute(DrivingAgentPlan plan, DrivingAgentToolContext context) {
        return execute(plan, context, deadlineFromNow());
    }

    public ExecutionResult execute(
            DrivingAgentPlan plan,
            DrivingAgentToolContext context,
            long deadlineNanos) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(context, "context");
        executionBoundary.rejectIfClosed();

        Map<String, Object> outputs = new LinkedHashMap<>();
        List<String> failedTools = new ArrayList<>();
        Set<String> replanTargets = new LinkedHashSet<>();
        int calls = 0;
        for (int index = 0; index < plan.getSteps().size(); index++) {
            DrivingAgentStep step = plan.getSteps().get(index);
            if (isExpired(deadlineNanos)) {
                markTimeout(step, failedTools, replanTargets);
                logTool(step, context, "timeout", 0);
                skipRemaining(plan, index + 1);
                break;
            }
            if ("FINAL_ADVICE".equals(step.getTool())) {
                step.markSkipped("最终建议由 Agent 服务统一生成");
                logTool(step, context, "skipped", 0);
                continue;
            }
            if (calls >= maxToolCalls) {
                step.markSkipped("已达到 Tool 调用上限");
                logTool(step, context, "skipped_limit", 0);
                continue;
            }
            calls++;
            step.markRunning();
            long toolStarted = System.nanoTime();
            try {
                Object output = executionBoundary.call(
                        () -> registry.execute(step, context), deadlineNanos);
                if (isExpired(deadlineNanos)) {
                    markTimeout(step, failedTools, replanTargets);
                    logTool(step, context, "timeout", elapsedMillis(toolStarted));
                    skipRemaining(plan, index + 1);
                    break;
                }
                step.markSucceeded(output);
                outputs.put(step.getTool(), output);
                logTool(step, context, isKnowledgeResultEmpty(output) ? "succeeded_empty" : "succeeded",
                        elapsedMillis(toolStarted));
                if (isKnowledgeResultEmpty(output)) {
                    replanTargets.add(step.getTool());
                }
            } catch (ToolExecutionTimeoutException error) {
                markTimeout(step, failedTools, replanTargets);
                logTool(step, context, "timeout", elapsedMillis(toolStarted));
                skipRemaining(plan, index + 1);
                break;
            } catch (RejectedExecutionException error) {
                // A closed or saturated boundary must reject the request. Do
                // not turn infrastructure backpressure into a fake Tool error.
                throw error;
            } catch (RuntimeException ex) {
                if (isExpired(deadlineNanos)) {
                    markTimeout(step, failedTools, replanTargets);
                    logTool(step, context, "timeout", elapsedMillis(toolStarted));
                    skipRemaining(plan, index + 1);
                    break;
                }
                String tool = step.getTool();
                failedTools.add(tool);
                if (isRecoverableToolFailure(ex)) {
                    replanTargets.add(tool);
                }
                step.markFailed(redactedMessage(ex));
                logTool(step, context, "failed", elapsedMillis(toolStarted));
            }
        }
        return new ExecutionResult(plan, plan.getSteps(), outputs, failedTools,
                List.copyOf(replanTargets), calls);
    }

    @PreDestroy
    public void shutdown() {
        executionBoundary.shutdown();
    }

    private long deadlineFromNow() {
        long budgetNanos = TimeUnit.MILLISECONDS.toNanos(maxExecutionMillis);
        long now = System.nanoTime();
        return budgetNanos == Long.MAX_VALUE || now > Long.MAX_VALUE - budgetNanos
                ? Long.MAX_VALUE
                : now + budgetNanos;
    }

    private boolean isExpired(long deadlineNanos) {
        return deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= deadlineNanos;
    }

    private void markTimeout(DrivingAgentStep step, List<String> failedTools, Set<String> replanTargets) {
        failedTools.add(step.getTool());
        replanTargets.add(step.getTool());
        step.markFailed("Agent 执行超时");
    }

    private void skipRemaining(DrivingAgentPlan plan, int start) {
        for (int index = start; index < plan.getSteps().size(); index++) {
            DrivingAgentStep remaining = plan.getSteps().get(index);
            if (remaining.getStatus() == DrivingAgentStep.Status.PLANNED) {
                remaining.markSkipped("前置步骤超出 Agent 执行时间预算");
            }
        }
    }

    private boolean isKnowledgeResultEmpty(Object output) {
        return output instanceof DrivingKnowledgeTool.Result result && result.items().isEmpty();
    }

    private boolean isRecoverableToolFailure(RuntimeException error) {
        if (error instanceof RecoverableToolException) {
            return true;
        }
        if (error instanceof BusinessException businessException) {
            int code = businessException.getCode();
            return code == 429 || code >= 500 && code <= 599;
        }
        return false;
    }

    private String redactedMessage(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return "Tool 执行失败";
        }
        String normalized = message.replaceAll("[\\r\\n\\t]+", " ").trim();
        return normalized.length() <= 200 ? normalized : normalized.substring(0, 200);
    }

    private void logTool(DrivingAgentStep step, DrivingAgentToolContext context, String outcome, long durationMillis) {
        log.info("ai_agent_tool requestId={} tool={} subject={} outcome={} durationMs={}",
                requestId(), step.getTool(), context.request().subject(), outcome, durationMillis);
    }

    private String requestId() {
        String requestId = MDC.get(AiRequestContextFilter.REQUEST_ID_KEY);
        return requestId == null || requestId.isBlank() ? "-" : requestId;
    }

    private long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000L;
    }

    /** Explicit marker for Tool failures that are safe for the bounded replanner. */
    public static class RecoverableToolException extends RuntimeException {

        public RecoverableToolException(String message) {
            super(message);
        }

        public RecoverableToolException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class ToolExecutionBoundary {

        private final ThreadPoolExecutor executor;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Semaphore capacity;
        private final int capacityLimit;
        private final Set<TrackedTask<?>> inFlight = ConcurrentHashMap.newKeySet();

        private ToolExecutionBoundary(int workers, int queueCapacity, boolean daemonWorkers) {
            int workerCount = Math.max(1, workers);
            int boundedQueueCapacity = Math.max(0, queueCapacity);
            this.capacityLimit = workerCount + boundedQueueCapacity;
            this.capacity = new Semaphore(capacityLimit);
            BlockingQueue<Runnable> queue = boundedQueueCapacity == 0
                    ? new SynchronousQueue<>()
                    : new ArrayBlockingQueue<>(boundedQueueCapacity);
            this.executor = new ThreadPoolExecutor(
                    workerCount,
                    workerCount,
                    30L,
                    TimeUnit.SECONDS,
                    queue,
                    namedThreadFactory(daemonWorkers),
                    new ThreadPoolExecutor.AbortPolicy());
            this.executor.allowCoreThreadTimeOut(true);
        }

        private static ThreadFactory namedThreadFactory(boolean daemonWorkers) {
            AtomicInteger sequence = new AtomicInteger();
            return runnable -> {
                Thread thread = new Thread(runnable, "driving-agent-tool-" + sequence.incrementAndGet());
                thread.setDaemon(daemonWorkers);
                return thread;
            };
        }

        private void rejectIfClosed() {
            if (closed.get()) {
                throw new RejectedExecutionException("Driving Agent executor is shut down");
            }
        }

        private <T> T call(Callable<T> task, long deadlineNanos) {
            Objects.requireNonNull(task, "task");
            rejectIfClosed();
            long remainingNanos = remainingNanos(deadlineNanos);
            acquireCapacity(remainingNanos);
            Map<String, String> contextMap = MDC.getCopyOfContextMap();
            TrackedTask<T> trackedTask = new TrackedTask<>(task, contextMap);
            inFlight.add(trackedTask);
            Future<T> future = submitUntilDeadline(trackedTask, deadlineNanos);
            long waitNanos;
            try {
                waitNanos = remainingNanos(deadlineNanos);
            } catch (RuntimeException error) {
                cancelAndQuarantine(trackedTask);
                throw error;
            }
            try {
                return future.get(waitNanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException error) {
                cancelAndQuarantine(trackedTask);
                throw new ToolExecutionTimeoutException(error);
            } catch (InterruptedException error) {
                cancelAndQuarantine(trackedTask);
                Thread.currentThread().interrupt();
                throw new ToolExecutionTimeoutException(error);
            } catch (CancellationException error) {
                cancelAndQuarantine(trackedTask);
                throw new ToolExecutionTimeoutException(error);
            } catch (ExecutionException error) {
                Throwable cause = error.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                if (cause instanceof Error fatalError) {
                    throw fatalError;
                }
                throw new IllegalStateException(cause);
            }
        }

        private <T> Future<T> submitUntilDeadline(
                TrackedTask<T> trackedTask,
                long deadlineNanos) {
            while (true) {
                try {
                    Future<T> future = executor.submit(trackedTask);
                    trackedTask.attach(future);
                    return future;
                } catch (RejectedExecutionException error) {
                    if (closed.get() || executor.isShutdown()) {
                        trackedTask.cancel();
                        throw error;
                    }
                    long remaining;
                    try {
                        remaining = remainingNanos(deadlineNanos);
                    } catch (RuntimeException deadlineError) {
                        trackedTask.cancel();
                        throw deadlineError;
                    }
                    LockSupport.parkNanos(Math.min(
                            remaining, TimeUnit.MILLISECONDS.toNanos(1L)));
                    if (Thread.currentThread().isInterrupted()) {
                        trackedTask.cancel();
                        Thread.currentThread().interrupt();
                        throw new ToolExecutionTimeoutException();
                    }
                }
            }
        }

        private void acquireCapacity(long remainingNanos) {
            boolean acquired;
            try {
                acquired = remainingNanos == Long.MAX_VALUE
                        ? acquireWithoutDeadline()
                        : capacity.tryAcquire(remainingNanos, TimeUnit.NANOSECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new ToolExecutionTimeoutException(error);
            }
            if (!acquired) {
                throw new ToolExecutionTimeoutException();
            }
        }

        private boolean acquireWithoutDeadline() throws InterruptedException {
            capacity.acquire();
            return true;
        }

        private void cancelAndQuarantine(TrackedTask<?> trackedTask) {
            boolean stillRunning = trackedTask.cancel();
            executor.purge();
            if (stillRunning) {
                log.warn("driving-agent tool cancellation requested but task is still running "
                                + "quarantined=true inFlight={} capacity={}",
                        inFlight.size(), capacityLimit);
            }
        }

        private <T> T callWithContext(Callable<T> task, Map<String, String> contextMap) throws Exception {
            Map<String, String> previousContext = MDC.getCopyOfContextMap();
            if (contextMap == null || contextMap.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(contextMap);
            }
            try {
                return task.call();
            } finally {
                if (previousContext == null || previousContext.isEmpty()) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previousContext);
                }
            }
        }

        private long remainingNanos(long deadlineNanos) {
            if (closed.get()) {
                throw new RejectedExecutionException("Driving Agent executor is shut down");
            }
            if (deadlineNanos == Long.MAX_VALUE) {
                return Long.MAX_VALUE;
            }
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                throw new ToolExecutionTimeoutException();
            }
            return remaining;
        }

        private void shutdown() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            for (TrackedTask<?> trackedTask : List.copyOf(inFlight)) {
                trackedTask.cancel();
            }
            executor.shutdownNow();
            executor.purge();
            try {
                if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                    log.warn("driving-agent tool workers did not terminate after shutdown active={} queued={} "
                                    + "quarantined={}",
                            executor.getActiveCount(), executor.getQueue().size(), inFlight.size());
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                log.warn("interrupted while stopping driving-agent tool workers");
            }
        }

        private final class TrackedTask<T> implements Callable<T> {

            private final Callable<T> task;
            private final Map<String, String> contextMap;
            private final Object lifecycle = new Object();
            private final AtomicBoolean started = new AtomicBoolean();
            private final AtomicBoolean completed = new AtomicBoolean();
            private final AtomicBoolean released = new AtomicBoolean();
            private boolean cancellationRequested;
            private volatile Future<?> future;

            private TrackedTask(Callable<T> task, Map<String, String> contextMap) {
                this.task = task;
                this.contextMap = contextMap;
            }

            @Override
            public T call() throws Exception {
                synchronized (lifecycle) {
                    if (cancellationRequested) {
                        complete();
                        throw new CancellationException("task was cancelled before it started");
                    }
                    started.set(true);
                }
                try {
                    return callWithContext(task, contextMap);
                } finally {
                    complete();
                }
            }

            private void attach(Future<?> future) {
                this.future = future;
                synchronized (lifecycle) {
                    if (cancellationRequested) {
                        future.cancel(true);
                    }
                }
            }

            private boolean cancel() {
                Future<?> currentFuture;
                boolean stillRunning;
                synchronized (lifecycle) {
                    cancellationRequested = true;
                    stillRunning = started.get() && !completed.get();
                    currentFuture = future;
                }
                if (currentFuture != null) {
                    currentFuture.cancel(true);
                }
                if (!started.get()) {
                    complete();
                }
                return stillRunning && !completed.get();
            }

            private void complete() {
                if (!completed.compareAndSet(false, true)) {
                    return;
                }
                if (released.compareAndSet(false, true)) {
                    inFlight.remove(this);
                    capacity.release();
                }
            }
        }
    }

    private static final class ToolExecutionTimeoutException extends RuntimeException {

        private ToolExecutionTimeoutException() {
        }

        private ToolExecutionTimeoutException(Throwable cause) {
            super(cause);
        }
    }

    public record ExecutionResult(
            DrivingAgentPlan plan,
            List<DrivingAgentStep> steps,
            Map<String, Object> outputs,
            List<String> failedTools,
            List<String> replanTargets,
            int toolCallCount
    ) {
        public ExecutionResult {
            steps = List.copyOf(steps == null ? List.of() : steps);
            outputs = Map.copyOf(outputs == null ? Map.of() : outputs);
            failedTools = List.copyOf(failedTools == null ? List.of() : failedTools);
            replanTargets = List.copyOf(replanTargets == null ? List.of() : replanTargets);
        }

        public boolean needsReplan() {
            return !replanTargets.isEmpty();
        }
    }
}
