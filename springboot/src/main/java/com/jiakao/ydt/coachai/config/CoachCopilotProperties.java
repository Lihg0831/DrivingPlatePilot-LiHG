package com.jiakao.ydt.coachai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 教练带教提效 AI 助手配置（#7A 培训评语扩写 / #7B 学员备课卡）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.coach-copilot")
public class CoachCopilotProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long llmTimeoutMs = 8_000L;
    private long prepCacheTtlSeconds = 300L;
    private int maxPrepCacheEntries = 300;
    private int refreshCooldownSeconds = 30;

    /**
     * 硬钳制 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。
     */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    public long boundedPrepCacheTtlSeconds() {
        return Math.max(30L, Math.min(3_600L, prepCacheTtlSeconds));
    }

    public int boundedMaxPrepCacheEntries() {
        return Math.max(1, Math.min(3_000, maxPrepCacheEntries));
    }

    public int boundedRefreshCooldownSeconds() {
        return Math.max(0, Math.min(3_600, refreshCooldownSeconds));
    }
}
