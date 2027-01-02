package com.jiakao.ydt.security.verify;

/**
 * 验证码/通知发送通道 SPI（§4.3 / FEAT-01）：
 * 支持邮箱 SMTP、阿里云/腾讯云短信，以及本地无密钥安全降级 DevLog。
 */
public interface VerificationChannel {

    String channelType();

    boolean isReady();

    void sendCode(VerificationMessage msg);

    default VerificationSendResult sendWithResult(VerificationMessage msg) {
        sendCode(msg);
        return new VerificationSendResult(channelType(), channelType(), false, null, null, "发送成功");
    }
}
