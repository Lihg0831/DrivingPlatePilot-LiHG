package com.jiakao.ydt.agent.role.model;

import java.time.LocalDateTime;
import java.util.List;

public record RoleAgentPriority(
        String displayName,
        String priority,
        List<String> evidence,
        LocalDateTime dataAsOf,
        String recommendation
) {
    public RoleAgentPriority {
        evidence = List.copyOf(evidence);
    }
}
