package com.jiakao.ydt.dto.aihistory;

import java.util.List;

public record AiMessagePage(
        List<AiMessageView> items,
        Long nextBeforeId,
        boolean hasMore) {
}
