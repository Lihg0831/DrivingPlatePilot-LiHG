package com.jiakao.ydt.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 状态层独立 Redis 实例配置（OPT-04）。
 *
 * <p>当 {@code spring.data.redis.state.host} 非空时，状态型组件（OTP/图形验证码/限流/租约锁/PubSub）
 * 连接独立 {@code noeviction + AOF} 实例；留空时自动无感回落主 {@code StringRedisTemplate}。</p>
 */
@Data
@ConfigurationProperties(prefix = "spring.data.redis.state")
public class RedisDualProperties {

    /** 状态库主机地址；留空或未配置时回落主 Redis 实例 */
    private String host = "";

    private int port = 6379;

    private int database = 0;

    private String password = "";

    private Duration timeout = Duration.ofMillis(3000);
}
