package com.jiakao.ydt.dto.aihistory;

import java.util.List;

public record AiAgentRunListResponse(
        List<AiAgentRunSummary> items,
        long total,
        int page,
        int pageSize) {
}
