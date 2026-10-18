package com.jiakao.ydt.agent.role.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.MDC;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared deadline boundary for role-Agent work. The pool is deliberately
 * bounded and owned by Spring so a task that ignores interruption can occupy
 * only one of a fixed number of workers.
 *
 * @deprecated 入口改写后<strong>没有任何生产调用者</strong>：角色链路已经统一交给
 *     {@code com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService}，它自己拥有整条运行的
 *     deadline（同步 44 秒浏览器安全上限 / 异步 {@code async-max-execution-millis}）与准入容量，
 *     不再需要这条第二层线程边界。标记为待移除，行为与测试保持不变。
 */
@Deprecated(forRemoval = true)
@Component
public class RoleAgentExecutionBoundary {

    private static final Logger log = LoggerFactory.getLogger(RoleAgentExecutionBoundary.class);
    private static final int DEFAULT_MAX_THREADS = 4;
    private static final int DEFAULT_QUEUE_CAPACITY = 8;
    private static final long UNBOUNDED_CALL_MILLIS = 30_000L;

    private static final ThreadLocal<Integer> WORKER_DEPTH = ThreadLocal.withInitial(() -> 0);

    /* Legacy direct constructors are used by unit tests. This bounded fallback
       is daemon-only so an intentionally uncooperative test task cannot hold
       the test JVM open; production receives the Spring-owned instance below. */
    private static final RoleAgentExecutionBoundary FALLBACK =
            new RoleAgentExecutionBoundary(DEFAULT_MAX_THREADS, DEFAULT_QUEUE_CAPACITY, true);

    private final ThreadPoolExecutor executor;
    private final ThreadPoolExecutor nestedExecutor;
    private final AtomicBoolean closed = new AtomicBoolean();

    public RoleAgentExecutionBoundary() {
        this(DEFAULT_MAX_THREADS, DEFAULT_QUEUE_CAPACITY, false);
    }

    RoleAgentExecutionBoundary(int maxThreads, int queueCapacity) {
        this(maxThreads, queueCapacity, false);
    }

    private RoleAgentExecutionBoundary(int maxThreads, int queueCapacity, boolean daemonWorkers) {
        int workers = Math.max(1, maxThreads);
        int queue = Math.max(0, queueCapacity);
        ThreadFactory threadFactory = namedThreadFactory(daemonWorkers, "role-agent-boundary");
        ThreadFactory nestedThreadFactory = namedThreadFactory(daemonWorkers, "role-agent-boundary-nested");
        this.executor = new ThreadPoolExecutor(
                workers,
                workers,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queue)),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
        this.executor.allowCoreThreadTimeOut(true);
        this.nestedExecutor = new ThreadPoolExecutor(
                workers,
                workers,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queue)),
                nestedThreadFactory,
                new ThreadPoolExecutor.AbortPolicy());
        this.nestedExecutor.allowCoreThreadTimeOut(true);
    }

    static RoleAgentExecutionBoundary fallback() {
        return FALLBACK;
    }

    /**
     * Runs a task until the supplied absolute deadline. The first nested call
     * uses a separate bounded stage pool so an uncooperative stage cannot pin
     * the top-level request workers. Deeper calls run in that child worker to
     * avoid recursively waiting on the same bounded child pool.
     */
    public <T> T callWithinDeadline(Callable<T> task, long deadlineNanos) {
        Objects.requireNonNull(task, "task");
        long remainingNanos = remainingNanos(deadlineNanos);
        int depth = WORKER_DEPTH.get();
        if (depth > 1) {
            return callDirect(task, remainingNanos);
        }

        ThreadPoolExecutor target = depth == 0 ? executor : nestedExecutor;
        var contextMap = MDC.getCopyOfContextMap();
        Future<T> future;
        try {
            future = target.submit(() -> callWithContext(task, contextMap, depth));
        } catch (RejectedExecutionException error) {
            throw new DeadlineExceededException();
        }
        try {
            return future.get(remainingNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException error) {
            future.cancel(true);
            throw new DeadlineExceededException();
        } catch (InterruptedException error) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new DeadlineExceededException();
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

    private <T> T callWithContext(
            Callable<T> task,
            java.util.Map<String, String> contextMap,
            int parentDepth) throws Exception {
        var previousContext = MDC.getCopyOfContextMap();
        if (contextMap == null || contextMap.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(contextMap);
        }
        WORKER_DEPTH.set(parentDepth + 1);
        try {
            return task.call();
        } finally {
            if (parentDepth == 0) {
                WORKER_DEPTH.remove();
            } else {
                WORKER_DEPTH.set(parentDepth);
            }
            if (previousContext == null || previousContext.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(previousContext);
            }
        }
    }

    private <T> T callDirect(Callable<T> task, long remainingNanos) {
        if (remainingNanos <= 0) {
            throw new DeadlineExceededException();
        }
        try {
            return task.call();
        } catch (RuntimeException runtimeException) {
            throw runtimeException;
        } catch (Exception checkedException) {
            throw new IllegalStateException(checkedException);
        }
    }

    private long remainingNanos(long deadlineNanos) {
        if (closed.get()) {
            throw new DeadlineExceededException();
        }
        if (deadlineNanos == Long.MAX_VALUE) {
            return TimeUnit.MILLISECONDS.toNanos(UNBOUNDED_CALL_MILLIS);
        }
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new DeadlineExceededException();
        }
        return remaining;
    }

    private ThreadFactory namedThreadFactory(boolean daemonWorkers, String prefix) {
        AtomicInteger sequence = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + sequence.incrementAndGet());
            thread.setDaemon(daemonWorkers);
            return thread;
        };
    }

    @PreDestroy
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        executor.shutdownNow();
        nestedExecutor.shutdownNow();
        try {
            boolean executorStopped = executor.awaitTermination(2, TimeUnit.SECONDS);
            boolean nestedExecutorStopped = nestedExecutor.awaitTermination(2, TimeUnit.SECONDS);
            if (!executorStopped || !nestedExecutorStopped) {
                log.warn("role-agent execution workers did not terminate after shutdown active={} queued={}",
                        executor.getActiveCount() + nestedExecutor.getActiveCount(),
                        executor.getQueue().size() + nestedExecutor.getQueue().size());
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.warn("interrupted while stopping role-agent execution workers");
        }
    }

    static final class DeadlineExceededException extends RuntimeException {
    }
}
