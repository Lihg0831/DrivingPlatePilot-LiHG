package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-02A FR-2A-06 / §9 / AC-2A-06:
 * Verifies per-expert ReAct tool round limit (6 calls scenario), EXPERT_ROUND_LIMIT event recording,
 * and isolation so other experts / final author can still run.
 */
class ExpertReactRoundLimitTest {

    @Test
    void singleExpertExceedingMaxToolRoundsStopsBoundedlyWithoutBreakingOtherExperts() {
        AgentGraphDefinition.Guardrails guardrails = new AgentGraphDefinition.Guardrails(
                24, 40, 60_000L, null, 0.30, 5_000L, 30_000L, 5);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        AgentGraphGuardrail guardrail = new AgentGraphGuardrail("student_driving_graph", guardrails, recorder);

        AtomicInteger calls = new AtomicInteger();
        ToolCallback fakeTool = new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return DefaultToolDefinition.builder().name("MOCK_EXAM_STATS").description("test").inputSchema("{}").build();
            }

            @Override
            public String call(String toolInput) {
                calls.incrementAndGet();
                return "{\"ok\":true}";
            }
        };

        List<ToolCallback> expertATools = guardrail.guardedTools("exam_analyst", List.of(fakeTool));
        List<ToolCallback> expertBTools = guardrail.guardedTools("wrong_book_analyst", List.of(fakeTool));

        // 5 calls succeed for expert A
        for (int i = 0; i < 5; i++) {
            assertThat(expertATools.get(0).call("{}")).isEqualTo("{\"ok\":true}");
        }
        assertThat(calls.get()).isEqualTo(5);

        // 6th call exceeds maxExpertToolRounds (5) -> throws ExpertRoundLimitException & records EXPERT_ROUND_LIMIT
        assertThatThrownBy(() -> expertATools.get(0).call("{}"))
                .isInstanceOf(AgentGraphGuardrail.ExpertRoundLimitException.class)
                .hasMessageContaining("exam_analyst");
        assertThat(calls.get()).isEqualTo(5);

        assertThat(recorder.events())
                .anySatisfy(ev -> {
                    assertThat(ev.event()).isEqualTo(AgentGraphGuardrail.EXPERT_ROUND_LIMIT);
                    assertThat(ev.agent()).isEqualTo("exam_analyst");
                });

        // Graph-wide guardrail is NOT permanently tripped; expert B can still execute normally
        assertThat(guardrail.snapshot().tripped()).isEmpty();
        assertThat(expertBTools.get(0).call("{}")).isEqualTo("{\"ok\":true}");
        assertThat(calls.get()).isEqualTo(6);
    }
}
