package com.jiakao.ydt.security.verify;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 零配置开发/CI 日志兜底通道（§4.3 / FEAT-01）：
 * 当未配置 SMTP/短信密钥时，仅输出脱敏目标地址与脱敏摘要到服务端日志，
 * 严禁输出明文手机号与明文 OTP 验证码，不发起外网连接。
 */
@Slf4j
@Component
public class DevLogVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "DEV_LOG";
    public static final String OTP_REDACTED_MARKER = "[DEV_LOG_OTP_REDACTED]";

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
        sendWithResult(msg);
    }

    @Override
    public VerificationSendResult sendWithResult(VerificationMessage msg) {
        if (msg == null) {
            return new VerificationSendResult(CHANNEL_TYPE, "DEVLOG", true, null, null, "空消息跳过");
        }
        String maskedTarget = maskTarget(msg.target());
        String codeSummary = (msg.code() == null || msg.code().isBlank())
                ? "-"
                : OTP_REDACTED_MARKER + "#sha256:" + sha256Prefix(msg.code().trim());
        log.info("[DEV_LOG_VERIFY] scene={} target={} code={} expireMinutes={} subject={}",
                msg.scene(),
                maskedTarget,
                codeSummary,
                msg.expireMinutes(),
                msg.subject());
        return new VerificationSendResult(
                CHANNEL_TYPE,
                "DEVLOG",
                true,
                null,
                null,
                "未配置真实短信/邮件通道密钥，已通过脱敏开发日志安全降级记录");
    }

    public static String maskTarget(String target) {
        if (target == null || target.isBlank()) {
            return "***";
        }
        String trimmed = target.trim();
        if (trimmed.contains("@")) {
            return maskEmail(trimmed);
        }
        return maskPhone(trimmed);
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

    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return "***";
        }
        String trimmed = phone.trim();
        int len = trimmed.length();
        if (len >= 7) {
            return trimmed.substring(0, 3) + "****" + trimmed.substring(len - 4);
        }
        if (len >= 4) {
            return trimmed.substring(0, 1) + "****" + trimmed.substring(len - 1);
        }
        return "***";
    }

    private static String sha256Prefix(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException ex) {
            return "na";
        }
    }
}
