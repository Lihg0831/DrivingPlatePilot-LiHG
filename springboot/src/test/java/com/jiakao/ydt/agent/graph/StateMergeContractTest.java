package com.jiakao.ydt.agent.graph;

import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M1 状态合并合同：append 通道永不覆盖，专家输出键与全部单值键走 REPLACE，
 * 初始状态必须携带 §6.2 列出的键，且 {@code known_outputs} 必须是 String
 * （框架的 {@code AgentLlmNode.renderTemplatedUserMessage()} 会跳过所有 List 值，
 * 用 List 会让占位符静默渲染为空）。
 */
class StateMergeContractTest {

    @Test
    void messagesDecisionsAndTrajectoryAppendWhileOutputsReplace() {
        KeyStrategyFactory factory = AgentGraphStateFactory.keyStrategies(
                List.of("first_output", "final_output"));
        Map<String, KeyStrategy> keys = factory.apply();

        assertThat(keys.get("messages")).isEqualTo(KeyStrategy.APPEND);
        assertThat(keys.get("decisions")).isEqualTo(KeyStrategy.APPEND);
        assertThat(keys.get("trajectory_events")).isEqualTo(KeyStrategy.APPEND);
        assertThat(keys.get("first_output")).isEqualTo(KeyStrategy.REPLACE);
        assertThat(keys.get("final_output")).isEqualTo(KeyStrategy.REPLACE);
    }

    @Test
    void everyExpertOutputKeyIsRegisteredWithReplaceAndNothingElseIsAppended() {
        Map<String, KeyStrategy> keys = AgentGraphStateFactory
                .keyStrategies(List.of("first_output", "final_output"))
                .apply();

        assertThat(keys).containsOnlyKeys(
                "messages", "decisions", "trajectory_events", "first_output", "final_output");
        assertThat(keys.values()).filteredOn(KeyStrategy.APPEND::equals).hasSize(3);
    }

    @Test
    void initialGraphStateCarriesTheM1KeysWithAStringKnownOutputs() {
        Map<String, Object> state = AgentGraphStateFactory.initialState(
                "verify graph", "placeholder_delivery");

        assertThat(state).containsEntry("input", "verify graph");
        assertThat(state).containsEntry("turn", 0);
        assertThat(state.get("known_outputs")).isInstanceOf(String.class);
        assertThat(state).containsEntry("known_outputs", "");
        assertThat(state).containsEntry("final_author_locked", false);
        assertThat(state).containsEntry("final_author_key", "placeholder_delivery");
        assertThat(state).containsEntry("llm_call_count", 0);
        // 计数器是 Integer：框架的 Jackson 状态克隆不会正确回读装箱 Long
        // （见 AgentGraphStateFactory.initialState 的类型说明）。
        assertThat(state).containsEntry("total_tokens", 0);
        assertThat(state.get("guardrail_tripped")).isInstanceOf(String.class);
        assertThat(state.get("guardrail_state")).isInstanceOf(String.class);
        assertThat(state).containsEntry("messages", List.of());
        assertThat(state).containsEntry("decisions", List.of());
        assertThat(state).containsEntry("trajectory_events", List.of());
    }
}
