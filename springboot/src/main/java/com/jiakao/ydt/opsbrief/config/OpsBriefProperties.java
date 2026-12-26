package com.jiakao.ydt.opsbrief.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Fact-ID 锚定周/月经营简报配置（#10B）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.ops-brief")
public class OpsBriefProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long llmTimeoutMs = 10_000L;
    private long cacheTtlSeconds = 300L;
    private int maxCacheEntries = 100;
    private int refreshCooldownSeconds = 30;

    /** 硬钳制 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。 */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    public long boundedCacheTtlSeconds() {
        return Math.max(30L, Math.min(3_600L, cacheTtlSeconds));
    }

    public int boundedMaxCacheEntries() {
        return Math.max(1, Math.min(500, maxCacheEntries));
    }

    public int boundedRefreshCooldownSeconds() {
        return Math.max(0, Math.min(600, refreshCooldownSeconds));
    }
}
