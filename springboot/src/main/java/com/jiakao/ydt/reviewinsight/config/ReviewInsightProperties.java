package com.jiakao.ydt.reviewinsight.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Runtime flags, timeouts, sampling caps, and manual refresh cooldown for AI review insights (#5).
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.review-insight")
public class ReviewInsightProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private int minTextReviewsForLlm = 2;
    private long llmTimeoutMs = 8_000L;
    private int maxSampleReviews = 30;
    private int refreshCooldownSeconds = 30;

    /**
     * Clamps LLM timeout strictly to {@code <= 10_000ms} so {@code DefaultAgentChatModelFactory}
     * automatically uses {@code maxAttempts(1)} (zero retries).
     */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    public int boundedMinTextReviewsForLlm() {
        return Math.max(1, minTextReviewsForLlm);
    }

    public int boundedMaxSampleReviews() {
        return Math.max(5, Math.min(100, maxSampleReviews));
    }

    public int boundedRefreshCooldownSeconds() {
        return Math.max(0, Math.min(3_600, refreshCooldownSeconds));
    }
}
