package com.jiakao.ydt.sms.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 短信 OTP 与通知发送脱敏流水（V20261236 sys_sms_send_log）。
 * 严禁存储明文手机号与明文 OTP 验证码，仅记录单向哈希与脱敏手机号。
 */
@Data
@TableName("sys_sms_send_log")
public class SysSmsSendLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String phoneHash;

    private String phoneMasked;

    private String bizType;

    private String provider;

    private String sendStatus;

    private String vendorMsgId;

    private String errorCode;

    private String ipHash;

    private LocalDateTime createdAt;
}
