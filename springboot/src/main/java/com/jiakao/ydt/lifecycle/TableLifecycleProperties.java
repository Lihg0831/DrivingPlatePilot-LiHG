package com.jiakao.ydt.lifecycle;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 高频表冷归档与 TTL 分批清理配置（包 6 R3）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.lifecycle")
public class TableLifecycleProperties {

    private boolean enabled = true;
    private boolean archiveEnabled = true;
    private String cron = "0 30 3 * * ?";
    private int batchSize = 500;
    private int maxBatchesPerTable = 20;
    private long batchPauseMillis = 50L;

    private int agentRunRetentionDays = 90;
    private int mockExamSessionRetentionDays = 7;
    private int alertReadRetentionDays = 30;
    private int refreshTokenRetentionDays = 7;
    private int chatMessageRetentionDays = 180;

    public int effectiveBatchSize() {
        return Math.max(50, Math.min(2000, batchSize));
    }

    public int effectiveMaxBatchesPerTable() {
        return Math.max(1, Math.min(200, maxBatchesPerTable));
    }

    public long effectiveBatchPauseMillis() {
        return Math.max(0L, Math.min(5_000L, batchPauseMillis));
    }

    public int effectiveAgentRunRetentionDays() {
        return Math.max(1, agentRunRetentionDays);
    }

    public int effectiveMockExamSessionRetentionDays() {
        return Math.max(1, mockExamSessionRetentionDays);
    }

    public int effectiveAlertReadRetentionDays() {
        return Math.max(1, alertReadRetentionDays);
    }

    public int effectiveRefreshTokenRetentionDays() {
        return Math.max(1, refreshTokenRetentionDays);
    }

    public int effectiveChatMessageRetentionDays() {
        return Math.max(1, chatMessageRetentionDays);
    }
}
