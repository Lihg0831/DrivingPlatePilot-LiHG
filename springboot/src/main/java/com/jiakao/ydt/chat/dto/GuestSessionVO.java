package com.jiakao.ydt.chat.dto;

import java.time.LocalDateTime;

public record GuestSessionVO(
        String guestToken,
        Long guestSessionId,
        String displayName,
        LocalDateTime expireTime
) {
}
