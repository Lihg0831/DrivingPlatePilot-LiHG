package com.jiakao.ydt.agent.model;

/**
 * Student-owned scope for a driving practice advice request.
 */
public record DrivingAgentRequest(
        Integer subject,
        Integer windowDays,
        String goal,
        Integer topK
) {
}
