package com.jiakao.ydt.dto.aihistory;

import java.time.LocalDateTime;

public record AiAgentRunSummary(
        Long id,
        String agentType,
        String title,
        String status,
        boolean degraded,
        String summary,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        long durationMs) {
}
