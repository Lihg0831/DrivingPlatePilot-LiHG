package com.jiakao.ydt.realtime;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 多实例水平扩展配置属性（包 6 R3）。
 *
 * <p>本地默认 {@code redisEnabled=false}，匹配 {@code spring.cache.type=simple}，
 * 确保无 Redis 环境下零报错启动与运行；多实例生产环境通过 {@code APP_SCALING_REDIS_ENABLED=true} 开启。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.scaling")
public class ScalingProperties {

    private boolean redisEnabled = false;
    private int agentGlobalMaxConcurrency = 0;
    private int leaseTtlSeconds = 45;
    private int heartbeatIntervalSeconds = 10;
    private String nodeId = "";

    private final transient String generatedNodeId = "node-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    public String effectiveNodeId() {
        if (nodeId != null && !nodeId.isBlank()) {
            String trimmed = nodeId.trim();
            return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
        }
        return generatedNodeId;
    }

    public int effectiveLeaseTtlSeconds() {
        return Math.max(10, leaseTtlSeconds);
    }

    public int effectiveHeartbeatIntervalSeconds() {
        return Math.max(2, Math.min(heartbeatIntervalSeconds, Math.max(2, effectiveLeaseTtlSeconds() / 2)));
    }
}
