package com.jiakao.ydt.security.verify;

/**
 * 验证码/通知发送通道 SPI（§4.3）：
 * 默认真实实现为 QQ/企业邮箱 SMTP，本地无密钥自动回退 DevLog，预留阿里云短信扩展。
 */
public interface VerificationChannel {

    String channelType();

    boolean isReady();

    void sendCode(VerificationMessage msg);
}
