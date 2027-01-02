package com.jiakao.ydt.extnotify.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 站外提醒订阅偏好视图对象：绝不回显 {@code webhookSecret} 明文或密文，且 {@code webhookUrl} 一律剥离 query/fragment。
 */
@Data
public class ExternalReminderPrefVO {

    private boolean emailEnabled;

    private String emailAddress;

    private boolean webhookEnabled;

    /** 脱敏后的 Webhook 地址（已剥离 ?query 与 #fragment）。 */
    private String webhookUrl;

    private boolean hasWebhookUrl;

    private boolean hasWebhookSecret;

    private boolean smsEnabled;

    private boolean smsReady;

    private boolean remindExam24h;

    private boolean remindAppt2h;

    private boolean smtpReady;

    private boolean allowDevFallback;

    private LocalDateTime updateTime;
}
