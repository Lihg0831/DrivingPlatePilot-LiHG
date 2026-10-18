package com.jiakao.ydt.agent.role.model;

public record RoleAgentAnalysisRequest(
        String analysisType,
        Integer periodDays,
        String focus
) {
}
