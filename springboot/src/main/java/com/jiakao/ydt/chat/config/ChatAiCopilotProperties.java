package com.jiakao.ydt.chat.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * IM 智能副驾驶配置（#8A 专业答复草稿 / #8B 固定业务群总结）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.chat-copilot")
public class ChatAiCopilotProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long replyDraftTimeoutMs = 8_000L;
    private long groupSummaryTimeoutMs = 10_000L;
    private long ragTimeoutMs = 2_500L;
    private long groupSummaryCacheTtlSeconds = 60L;
    private int summaryRefreshCooldownSeconds = 20;
    private int maxSummaryCacheEntries = 300;
    private int maxSummaryMessages = 50;

    /**
     * 硬钳制 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。
     */
    public long boundedReplyDraftTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, replyDraftTimeoutMs));
    }

    public long boundedGroupSummaryTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, groupSummaryTimeoutMs));
    }

    public long boundedRagTimeoutMs() {
        return Math.max(200L, Math.min(5_000L, ragTimeoutMs));
    }

    public long boundedGroupSummaryCacheTtlSeconds() {
        return Math.max(10L, Math.min(600L, groupSummaryCacheTtlSeconds));
    }

    public int boundedSummaryRefreshCooldownSeconds() {
        return Math.max(0, Math.min(300, summaryRefreshCooldownSeconds));
    }

    public int boundedMaxSummaryCacheEntries() {
        return Math.max(1, Math.min(3_000, maxSummaryCacheEntries));
    }

    public int boundedMaxSummaryMessages() {
        return Math.max(10, Math.min(50, maxSummaryMessages));
    }
}
