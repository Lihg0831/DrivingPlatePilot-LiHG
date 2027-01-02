package com.jiakao.ydt.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AI / Agent 运行可观测性 Micrometer 指标采集器（空安全：轻量单测无 Registry 时静默跳过）。
 */
@Component
public class AiObservabilityMetrics {

    @Nullable
    private final MeterRegistry meterRegistry;
    private final AtomicLong totalAgentRuns = new AtomicLong(0L);
    private final AtomicLong degradedAgentRuns = new AtomicLong(0L);

    @Autowired
    public AiObservabilityMetrics(ObjectProvider<MeterRegistry> registryProvider) {
        this(registryProvider == null ? null : registryProvider.getIfAvailable());
    }

    public AiObservabilityMetrics(@Nullable MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        if (this.meterRegistry != null) {
            Gauge.builder("ydt.agent.degraded.ratio", this, AiObservabilityMetrics::degradedRatio)
                    .description("Ratio of degraded agent runs to total agent runs")
                    .register(this.meterRegistry);
        }
    }

    public double degradedRatio() {
        long total = totalAgentRuns.get();
        return total <= 0L ? 0.0d : (double) degradedAgentRuns.get() / (double) total;
    }

    public void recordLlmTtft(@Nullable String feature, @Nullable String model, long ttftMillis) {
        if (meterRegistry == null || ttftMillis < 0L) {
            return;
        }
        try {
            Timer.builder("ydt.llm.ttft")
                    .description("LLM time to first token")
                    .tags("feature", safeTag(feature), "model", safeTag(model))
                    .register(meterRegistry)
                    .record(ttftMillis, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {
        }
    }

    public void recordLlmTokens(
            @Nullable String feature,
            @Nullable String model,
            @Nullable String usageSource,
            long inputTokens,
            long outputTokens,
            @Nullable Long cachedTokens) {
        if (meterRegistry == null) {
            return;
        }
        String featTag = safeTag(feature);
        String modelTag = safeTag(model);
        String srcTag = safeTag(usageSource);
        try {
            if (inputTokens > 0L) {
                Counter.builder("ydt.llm.tokens")
                        .description("LLM token consumption")
                        .tags("feature", featTag, "model", modelTag, "usage_source", srcTag, "token_type", "input")
                        .register(meterRegistry)
                        .increment(inputTokens);
            }
            if (outputTokens > 0L) {
                Counter.builder("ydt.llm.tokens")
                        .description("LLM token consumption")
                        .tags("feature", featTag, "model", modelTag, "usage_source", srcTag, "token_type", "output")
                        .register(meterRegistry)
                        .increment(outputTokens);
            }
            if (cachedTokens != null && cachedTokens > 0L) {
                Counter.builder("ydt.llm.tokens")
                        .description("LLM token consumption")
                        .tags("feature", featTag, "model", modelTag, "usage_source", srcTag, "token_type", "cached")
                        .register(meterRegistry)
                        .increment(cachedTokens);
            }
        } catch (RuntimeException ignored) {
        }
    }

    public void recordAgentRun(
            @Nullable String roleCode,
            @Nullable String orchestration,
            @Nullable String status,
            boolean degraded,
            long durationMs) {
        totalAgentRuns.incrementAndGet();
        if (degraded) {
            degradedAgentRuns.incrementAndGet();
        }
        if (meterRegistry == null) {
            return;
        }
        String roleTag = safeTag(roleCode);
        String orchTag = safeTag(orchestration);
        String statusTag = safeTag(status);
        String degradedTag = String.valueOf(degraded);
        try {
            Timer.builder("ydt.agent.run.duration")
                    .description("Agent run duration")
                    .tags("role", roleTag, "orchestration", orchTag, "status", statusTag, "degraded", degradedTag)
                    .register(meterRegistry)
                    .record(Math.max(0L, durationMs), TimeUnit.MILLISECONDS);

            Counter.builder("ydt.agent.runs")
                    .description("Agent run outcomes")
                    .tags("role", roleTag, "orchestration", orchTag, "status", statusTag, "degraded", degradedTag)
                    .register(meterRegistry)
                    .increment();
        } catch (RuntimeException ignored) {
        }
    }

    private static String safeTag(@Nullable String value) {
        return (value == null || value.isBlank()) ? "UNKNOWN" : value.trim();
    }
}
