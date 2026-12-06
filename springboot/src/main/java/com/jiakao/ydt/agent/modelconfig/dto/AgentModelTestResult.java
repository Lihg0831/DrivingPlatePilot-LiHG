package com.jiakao.ydt.agent.modelconfig.dto;

/**
 * Connection probe result returned inside {@code R.ok(...)} (SPEC-01 §14.3).
 */
public record AgentModelTestResult(
        boolean success,
        String category,
        String chat,
        String toolCall,
        long latencyMs,
        String model,
        String message) {
}
