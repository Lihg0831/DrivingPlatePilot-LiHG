package com.jiakao.ydt.security.verify;

/**
 * 验证码/通知发送通道统一回执（FEAT-01）。
 */
public record VerificationSendResult(
        String channelType,
        String provider,
        boolean degraded,
        String vendorMsgId,
        String errorCode,
        String message
) {
}
