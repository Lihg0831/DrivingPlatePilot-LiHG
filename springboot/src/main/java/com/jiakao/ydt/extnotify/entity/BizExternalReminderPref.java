package com.jiakao.ydt.extnotify.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户站外邮件/Webhook 提醒订阅偏好配置（V20261233 biz_external_reminder_pref）。
 */
@Data
@TableName("biz_external_reminder_pref")
public class BizExternalReminderPref {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 是否开启邮件提醒：0 否 1 是 */
    private Integer emailEnabled;

    /** 自定义接收邮箱 */
    private String emailAddress;

    /** 是否开启 Webhook 提醒：0 否 1 是 */
    private Integer webhookEnabled;

    /** HTTPS Webhook 地址 */
    private String webhookUrl;

    /** AES-256-GCM 加密后的 Webhook 签名密钥 */
    @JsonIgnore
    private String webhookSecretCipher;

    /** 是否开启短信提醒：0 否 1 是（V20261236） */
    private Integer smsEnabled;

    /** 考前 24h 提醒：0 否 1 是 */
    @TableField("remind_exam_24h")
    private Integer remindExam24h;

    /** 约车前 2h 提醒：0 否 1 是 */
    @TableField("remind_appt_2h")
    private Integer remindAppt2h;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
