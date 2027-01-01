package com.jiakao.ydt.extnotify.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 站外邮件 / Webhook 日程提醒配置（Java POJO 默认安全关闭定时任务，保护单测纯净）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.external-reminder")
public class ExternalReminderProperties {

    /** 定时扫描开关：Java 默认 false；application.yml 可开启。 */
    private boolean enabled = false;

    /** 定时扫描周期（毫秒），默认 5 分钟。 */
    private long scanIntervalMs = 300_000L;

    /** 定时扫描首次延迟（毫秒），默认 60 秒。 */
    private long scanInitialDelayMs = 60_000L;

    /** 未配置外部通道时是否允许走开发日志降级（显式测试接口）。 */
    private boolean allowDevFallback = true;

    /** 是否允许 HTTP（非 HTTPS）Webhook（仅非生产测试环境注入使用，默认 false）。 */
    private boolean allowHttpWebhook = false;
}
