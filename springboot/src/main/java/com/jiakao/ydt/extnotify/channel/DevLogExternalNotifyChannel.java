package com.jiakao.ydt.extnotify.channel;

import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyChannel;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 零报错开发日志降级通道：仅当 {@code allowDevFallback=true} 且无可用真实外部通道时，记录脱敏投递日志并返回 {@code DEGRADED_DEV_LOG}。
 */
@Slf4j
@Component
public class DevLogExternalNotifyChannel implements ExternalNotifyChannel {

    public static final String CHANNEL_TYPE = "DEV_LOG";

    private final ExternalReminderProperties properties;

    @Autowired
    public DevLogExternalNotifyChannel(ExternalReminderProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return properties.isAllowDevFallback();
    }

    @Override
    public ExternalNotifyResult send(ExternalNotifyMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String targetMasked = maskTarget(message.target());
        log.info("[DEV_LOG_EXT_NOTIFY] userId={} reminderType={} targetId={} target={} title={}",
                message.userId(),
                message.reminderType(),
                message.targetId(),
                targetMasked,
                message.title());
        return new ExternalNotifyResult(
                CHANNEL_TYPE,
                ExternalNotifyStatus.DEGRADED_DEV_LOG,
                targetMasked,
                "未配置真实 SMTP 或 Webhook 通道，已通过开发日志降级记录");
    }

    private static String maskTarget(String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) {
            return "dev-console";
        }
        String trimmed = rawTarget.trim();
        if (trimmed.contains("://")) {
            return WebhookUrlValidator.maskUrl(trimmed);
        }
        if (trimmed.contains("@")) {
            return DevLogVerificationChannel.maskEmail(trimmed);
        }
        return "dev-console";
    }
}
