package com.jiakao.ydt.dto.aihistory;

import java.util.List;

public record AiConversationListResponse(
        List<AiConversationSummary> items,
        long total,
        int page,
        int pageSize) {
}
