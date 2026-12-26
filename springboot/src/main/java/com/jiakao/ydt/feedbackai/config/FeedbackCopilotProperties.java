package com.jiakao.ydt.feedbackai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 平台反馈智能分诊、聚类与官方回复草稿配置（#9）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.feedback-copilot")
public class FeedbackCopilotProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long llmTimeoutMs = 8_000L;
    private long ragTimeoutMs = 2_500L;
    private int triageCooldownSeconds = 20;

    /** 硬钳制 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。 */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    public long boundedRagTimeoutMs() {
        return Math.max(200L, Math.min(5_000L, ragTimeoutMs));
    }

    public int boundedTriageCooldownSeconds() {
        return Math.max(0, Math.min(600, triageCooldownSeconds));
    }
}
