package com.jiakao.ydt.agent.golden;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 448m JVM 与线程池资源采样器（SPEC-03 §4, FR-03-03, AC-03-09）。
 *
 * <p>仅在黄金集评测与基线采集期间运行（零生产开销）。按固定 {@value #SAMPLING_INTERVAL_MS}ms
 * 间隔轮询 JMX {@link MemoryMXBean}、{@link ThreadMXBean}、{@link GarbageCollectorMXBean}
 * 以及 {@link AgentModelInvoker.DeadlineAwareInvoker#poolStats()}、{@link AgentGraphAsyncExecutor}。</p>
 */
public final class JvmResourceSampler implements AutoCloseable {

    public static final long SAMPLING_INTERVAL_MS = 50L;
    public static final long REFERENCE_448M_BYTES = 448L * 1024L * 1024L;
    public static final String SAMPLING_METHOD =
            "JMX 50ms fixed-interval polling (MemoryMXBean + ThreadMXBean + GarbageCollectorMXBean + DeadlineAwareInvoker.poolStats + AgentGraphAsyncExecutor)";

    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
    private final List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
    private final AgentGraphAsyncExecutor asyncExecutor;
    private final ScheduledExecutorService scheduler;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong sampleCount = new AtomicLong();
    private final AtomicLong overallHeapPeakBytes = new AtomicLong();
    private final AtomicInteger overallActiveThreadPeak = new AtomicInteger();

    // 单次代表性运行采样窗口
    private volatile long singleRunHeapBeforeBytes;
    private final AtomicBoolean singleWindowActive = new AtomicBoolean(false);
    private final AtomicLong singleRunHeapPeakBytes = new AtomicLong();
    private final AtomicInteger singleRunActiveThreadPeak = new AtomicInteger();
    private volatile long singleRunHeapDeltaBytes;
    private volatile int postRunActiveModelCallThreads;
    private volatile int postRunPoolSize;
    private volatile int postRunQueueSize;
    private volatile int postRunLargestModelPoolSize;
    private volatile int postRunAsyncActiveWorkers;
    private volatile int postRunAsyncLargestPoolSize;

    private long startGcCount;
    private long startGcTimeMs;
    private ScheduledFuture<?> task;

    public JvmResourceSampler(AgentGraphAsyncExecutor asyncExecutor) {
        this.asyncExecutor = asyncExecutor;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "golden-resource-sampler");
            t.setDaemon(true);
            return t;
        });
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        startGcCount = totalGcCount();
        startGcTimeMs = totalGcTimeMs();
        long initialHeap = currentHeapUsed();
        overallHeapPeakBytes.set(initialHeap);
        overallActiveThreadPeak.set(threadBean.getThreadCount());
        sampleOnce();
        this.task = scheduler.scheduleAtFixedRate(
                this::sampleOnce, SAMPLING_INTERVAL_MS, SAMPLING_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public void beginSingleRunWindow() {
        long heapNow = currentHeapUsed();
        singleRunHeapBeforeBytes = heapNow;
        singleRunHeapPeakBytes.set(heapNow);
        singleRunActiveThreadPeak.set(threadBean.getThreadCount());
        singleWindowActive.set(true);
    }

    public void endSingleRunWindow() {
        sampleOnce();
        singleWindowActive.set(false);
        singleRunHeapDeltaBytes = Math.max(0L, singleRunHeapPeakBytes.get() - singleRunHeapBeforeBytes);
        AgentModelInvoker.PoolStats poolStats = AgentModelInvoker.DeadlineAwareInvoker.poolStats();
        postRunActiveModelCallThreads = poolStats.activeCount();
        postRunPoolSize = poolStats.poolSize();
        postRunQueueSize = poolStats.queueSize();
        postRunLargestModelPoolSize = poolStats.largestPoolSize();
        postRunAsyncActiveWorkers = asyncExecutor == null ? 0 : asyncExecutor.activeWorkerCount();
        postRunAsyncLargestPoolSize = asyncExecutor == null ? 0 : asyncExecutor.largestPoolSize();
    }

    public Map<String, Object> snapshot(int concurrency, boolean oomObserved) {
        sampleOnce();
        long heapLimit = Runtime.getRuntime().maxMemory();
        long peak = overallHeapPeakBytes.get();
        double ratioTo448m = Math.round((peak * 10000.0) / REFERENCE_448M_BYTES) / 10000.0;
        AgentModelInvoker.PoolStats finalPoolStats = AgentModelInvoker.DeadlineAwareInvoker.poolStats();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("samplingMethod", SAMPLING_METHOD);
        metrics.put("samplingIntervalMs", SAMPLING_INTERVAL_MS);
        metrics.put("sampleCount", sampleCount.get());
        metrics.put("heapLimitBytes", heapLimit);
        metrics.put("reference448mBytes", REFERENCE_448M_BYTES);
        metrics.put("singleRunHeapDeltaBytes", singleRunHeapDeltaBytes);
        metrics.put("singleRunHeapPeakBytes", singleRunHeapPeakBytes.get());
        metrics.put("singleRunActiveThreadPeak", singleRunActiveThreadPeak.get());
        metrics.put("postRunActiveModelCallThreads", postRunActiveModelCallThreads);
        metrics.put("postRunPoolSize", postRunPoolSize);
        metrics.put("postRunQueueSize", postRunQueueSize);
        metrics.put("postRunLargestModelPoolSize", postRunLargestModelPoolSize);
        metrics.put("postRunAsyncActiveWorkers", postRunAsyncActiveWorkers);
        metrics.put("postRunAsyncLargestPoolSize", postRunAsyncLargestPoolSize);
        metrics.put("finalActiveModelCallThreads", finalPoolStats.activeCount());
        metrics.put("finalModelCallPoolSize", finalPoolStats.poolSize());
        metrics.put("finalModelCallQueueSize", finalPoolStats.queueSize());
        metrics.put("concurrencyHeapPeakBytes", peak);
        metrics.put("concurrency4HeapPeakBytes", concurrency >= 4 ? peak : null);
        metrics.put("concurrency4HeapRatioTo448m", concurrency >= 4 ? ratioTo448m : null);
        metrics.put("heapRatioTo448m", ratioTo448m);
        metrics.put("overallActiveThreadPeak", overallActiveThreadPeak.get());
        metrics.put("gcCountDelta", Math.max(0L, totalGcCount() - startGcCount));
        metrics.put("gcTimeMsDelta", Math.max(0L, totalGcTimeMs() - startGcTimeMs));
        metrics.put("oomObserved", oomObserved);
        return Collections.unmodifiableMap(metrics);
    }

    private void sampleOnce() {
        try {
            long heap = currentHeapUsed();
            int threads = threadBean.getThreadCount();
            overallHeapPeakBytes.accumulateAndGet(heap, Math::max);
            overallActiveThreadPeak.accumulateAndGet(threads, Math::max);
            if (singleWindowActive.get()) {
                singleRunHeapPeakBytes.accumulateAndGet(heap, Math::max);
                singleRunActiveThreadPeak.accumulateAndGet(threads, Math::max);
            }
            sampleCount.incrementAndGet();
        } catch (RuntimeException ignored) {
            // 采样失败不阻断评测任务（SPEC-03 §5.3.1）
        }
    }

    private long currentHeapUsed() {
        long used = memoryBean.getHeapMemoryUsage().getUsed();
        if (used > 0) {
            return used;
        }
        Runtime rt = Runtime.getRuntime();
        return Math.max(0L, rt.totalMemory() - rt.freeMemory());
    }

    private long totalGcCount() {
        long count = 0L;
        for (GarbageCollectorMXBean bean : gcBeans) {
            long c = bean.getCollectionCount();
            if (c > 0) {
                count += c;
            }
        }
        return count;
    }

    private long totalGcTimeMs() {
        long time = 0L;
        for (GarbageCollectorMXBean bean : gcBeans) {
            long t = bean.getCollectionTime();
            if (t > 0) {
                time += t;
            }
        }
        return time;
    }

    @Override
    public void close() {
        running.set(false);
        if (task != null) {
            task.cancel(false);
        }
        scheduler.shutdownNow();
    }
}
