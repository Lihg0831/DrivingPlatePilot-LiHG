package com.jiakao.ydt.agent.modelconfig.dto;

import java.util.List;

/**
 * Paginated revision history response (SPEC-01 §14.4).
 */
public record AgentModelRevisionPageResponse(
        List<AgentModelRevisionItem> items,
        long total,
        int page,
        int pageSize) {
}
