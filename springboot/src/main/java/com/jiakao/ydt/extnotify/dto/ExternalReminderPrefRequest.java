package com.jiakao.ydt.extnotify.dto;

import lombok.Data;

/**
 * 更新站外提醒订阅偏好请求体。
 */
@Data
public class ExternalReminderPrefRequest {

    private Boolean emailEnabled;

    private String emailAddress;

    private Boolean webhookEnabled;

    private String webhookUrl;

    /** 可选：传入非空值时加密替换；留空则保留已有密钥（除非 clearWebhookSecret=true）。 */
    private String webhookSecret;

    /** 可选：设为 true 时清空已保存的 Webhook 签名密钥。 */
    private Boolean clearWebhookSecret;

    private Boolean smsEnabled;

    private Boolean remindExam24h;

    private Boolean remindAppt2h;
}
