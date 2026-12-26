package com.jiakao.ydt.questionai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 题库 AI 编题质检助手与一键体检配置（#10A）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.question-copilot")
public class QuestionCopilotProperties {

    private boolean enabled = true;
    private boolean llmEnabled = true;
    private long llmTimeoutMs = 8_000L;
    private long batchItemTimeoutMs = 6_000L;
    private long batchTotalBudgetMs = 25_000L;
    private long ragTimeoutMs = 2_500L;
    private int batchMaxSize = 10;
    private int auditMaxScan = 2_000;

    /** 硬钳制单题 LLM 超时在 [1000, 10000]ms，确保模型工厂自动 0 重试。 */
    public long boundedLlmTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, llmTimeoutMs));
    }

    /** 硬钳制批量草稿固定单题超时在 [1000, 10000]ms，绝不向模型缓存传动态超时。 */
    public long boundedBatchItemTimeoutMs() {
        return Math.max(1_000L, Math.min(10_000L, batchItemTimeoutMs));
    }

    public long boundedBatchTotalBudgetMs() {
        return Math.max(5_000L, Math.min(60_000L, batchTotalBudgetMs));
    }

    public long boundedRagTimeoutMs() {
        return Math.max(200L, Math.min(5_000L, ragTimeoutMs));
    }

    public int boundedBatchMaxSize() {
        return Math.max(1, Math.min(10, batchMaxSize));
    }

    public int boundedAuditMaxScan() {
        return Math.max(100, Math.min(5_000, auditMaxScan));
    }
}
