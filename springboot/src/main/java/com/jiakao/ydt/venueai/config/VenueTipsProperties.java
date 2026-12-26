package com.jiakao.ydt.venueai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 考场线路 AI 3 分钟避坑清单配置（#6A）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.venue-tips")
public class VenueTipsProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long llmTimeoutMs = 8_000L;
    private long ragTimeoutMs = 2_500L;
    private long cacheTtlSeconds = 21_600L;
    private int maxCacheEntries = 500;
    private int refreshCooldownSeconds = 30;

    /**
     * 硬钳制 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。
     */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    public long boundedRagTimeoutMs() {
        return Math.max(200L, Math.min(5_000L, ragTimeoutMs));
    }

    public long boundedCacheTtlSeconds() {
        return Math.max(60L, Math.min(86_400L, cacheTtlSeconds));
    }

    public int boundedMaxCacheEntries() {
        return Math.max(1, Math.min(5_000, maxCacheEntries));
    }

    public int boundedRefreshCooldownSeconds() {
        return Math.max(0, Math.min(3_600, refreshCooldownSeconds));
    }
}
