package com.jiakao.ydt.chat.dto;

import java.time.LocalDateTime;

public record PinnedEssenceToggleVO(
        Long messageId,
        Long conversationId,
        boolean pinnedEssence,
        LocalDateTime pinnedEssenceAt,
        int totalPinnedCount
) {
}
