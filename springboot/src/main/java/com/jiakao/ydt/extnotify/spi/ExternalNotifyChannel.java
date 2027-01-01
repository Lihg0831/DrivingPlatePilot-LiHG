package com.jiakao.ydt.extnotify.spi;

/**
 * 站外日程与考试提醒通道 SPI（支持 SMTP 邮件、SSRF 防护 Webhook 及零报错开发日志降级）。
 */
public interface ExternalNotifyChannel {

    String channelType();

    boolean isReady();

    ExternalNotifyResult send(ExternalNotifyMessage message);
}
