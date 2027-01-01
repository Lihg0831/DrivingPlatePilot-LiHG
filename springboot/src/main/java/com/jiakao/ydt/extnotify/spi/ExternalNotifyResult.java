package com.jiakao.ydt.extnotify.spi;

/**
 * 站外提醒单通道投递回执。
 */
public record ExternalNotifyResult(
        String channelType,
        ExternalNotifyStatus status,
        String targetMasked,
        String message
) {
}
