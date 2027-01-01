package com.jiakao.ydt.extnotify.spi;

import java.time.LocalDateTime;

/**
 * 站外提醒统一投递载荷。
 */
public record ExternalNotifyMessage(
        Long userId,
        String reminderType,
        Long targetId,
        String target,
        String secretCipher,
        String title,
        String content,
        LocalDateTime targetTime,
        String actionPath
) {
}
