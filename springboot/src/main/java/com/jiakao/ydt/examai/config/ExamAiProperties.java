package com.jiakao.ydt.examai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Runtime flags, timeouts, circuit-breaker cooldown, and cache settings for
 * Package 1 exam AI tutor, smart drill similarity engine, and post-exam review.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.exam-tutor")
public class ExamAiProperties {

    private boolean enabled = true;
    private int maxFollowUpTurns = 3;
    private long streamTimeoutMs = 45_000L;
    private long reviewTimeoutMs = 6_000L;
    private long metaRagTimeoutMs = 1_500L;
    private long similarVectorTimeoutMs = 2_500L;
    private long vectorCircuitCooldownSeconds = 60L;
    private boolean cacheEnabled = true;
    private int cacheMaxEntries = 1000;
    private int cacheTtlHours = 24;

    public int boundedMaxFollowUpTurns() {
        return Math.max(1, Math.min(5, maxFollowUpTurns));
    }

    public long boundedStreamTimeoutMs() {
        return Math.max(1_000L, Math.min(90_000L, streamTimeoutMs));
    }

    public long boundedReviewTimeoutMs() {
        return Math.max(500L, Math.min(30_000L, reviewTimeoutMs));
    }

    public long boundedMetaRagTimeoutMs() {
        return Math.max(200L, Math.min(10_000L, metaRagTimeoutMs));
    }

    public long boundedSimilarVectorTimeoutMs() {
        return Math.max(200L, Math.min(10_000L, similarVectorTimeoutMs));
    }

    public long boundedVectorCircuitCooldownSeconds() {
        return Math.max(5L, Math.min(600L, vectorCircuitCooldownSeconds));
    }

    public int boundedCacheMaxEntries() {
        return Math.max(1, Math.min(10_000, cacheMaxEntries));
    }

    public int boundedCacheTtlHours() {
        return Math.max(1, Math.min(168, cacheTtlHours));
    }
}
