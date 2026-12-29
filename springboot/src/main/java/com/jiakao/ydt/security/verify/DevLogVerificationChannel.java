package com.jiakao.ydt.security.verify;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 零配置开发/CI 日志兜底通道（§4.3）：
 * 当未配置 SMTP 账号与授权码且允许开发兜底时，输出脱敏收件地址与验证码到服务端日志，不发起外网连接。
 */
@Slf4j
@Component
public class DevLogVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "DEV_LOG";

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public void sendCode(VerificationMessage msg) {
        if (msg == null) {
            return;
        }
        log.info("[DEV_LOG_VERIFY] scene={} target={} code={} expireMinutes={} subject={}",
                msg.scene(),
                maskEmail(msg.target()),
                msg.code() == null ? "-" : msg.code(),
                msg.expireMinutes(),
                msg.subject());
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "***";
        }
        String trimmed = email.trim();
        int at = trimmed.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? trimmed.substring(at) : "");
        }
        int visible = Math.min(2, at);
        return trimmed.substring(0, visible) + "***" + trimmed.substring(at);
    }
}
