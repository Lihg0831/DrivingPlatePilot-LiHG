package com.jiakao.ydt.dto.aihistory;

import java.time.LocalDateTime;

public record AiConversationSummary(
        Long id,
        String title,
        int messageCount,
        LocalDateTime lastMessageAt,
        LocalDateTime createTime,
        LocalDateTime updateTime) {
}
