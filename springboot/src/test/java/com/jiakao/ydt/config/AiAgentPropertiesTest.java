package com.jiakao.ydt.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AiAgentPropertiesTest {

    @Test
    void graphDefaultsMatchTheApprovedBudgets() {
        AiAgentProperties.Graph graph = new AiAgentProperties().getGraph();
        assertThat(graph.getSyncMaxExecutionMillis()).isEqualTo(40_000L);
        assertThat(graph.getAsyncMaxExecutionMillis()).isEqualTo(120_000L);
        assertThat(graph.getMaxRounds()).isEqualTo(10);
        assertThat(graph.getMaxLlmCalls()).isEqualTo(24);
        assertThat(graph.getMaxTotalTokens()).isEqualTo(60_000L);
        assertThat(graph.getExecutor().getWorkers()).isEqualTo(4);
        assertThat(graph.getExecutor().getQueueCapacity()).isEqualTo(8);
        assertThat(graph.getTrajectory().isDatabaseEnabled()).isTrue();
        assertThat(graph.getTrajectory().isJsonlEnabled()).isFalse();
    }
}
