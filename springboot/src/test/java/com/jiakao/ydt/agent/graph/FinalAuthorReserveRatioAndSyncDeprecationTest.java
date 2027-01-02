package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.controller.DrivingAgentController;
import com.jiakao.ydt.controller.RoleAgentController;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02A FR-2A-05 / §8 / AC-2A-05:
 * Verifies proportional finalAuthorReserveRatio, legacy reserve compatibility cap (<=50% budget),
 * production agent-graphs.yml configuration, and @Deprecated on sync analysis endpoints.
 */
class FinalAuthorReserveRatioAndSyncDeprecationTest {

    @Test
    void proportionalReservePreventsSyncStarvationAndClampsMinMaxAndTinyBudgets() {
        AgentGraphDefinition.Guardrails ratioGuardrails = new AgentGraphDefinition.Guardrails(
                24, 40, 60_000L, null, 0.30, 5_000L, 30_000L, 5);

        // 40s sync budget -> 12s reserve (28s remaining for experts, no longer 10s!)
        assertThat(ratioGuardrails.effectiveFinalAuthorReserveMillis(40_000L)).isEqualTo(12_000L);
        // 120s async budget -> 36s clamped to max 30s
        assertThat(ratioGuardrails.effectiveFinalAuthorReserveMillis(120_000L)).isEqualTo(30_000L);
        // 10s small budget -> 3s clamped to min 5s
        assertThat(ratioGuardrails.effectiveFinalAuthorReserveMillis(10_000L)).isEqualTo(5_000L);
        // 4s tiny budget -> min >= budget -> max(1s, budget / 4) = 1s
        assertThat(ratioGuardrails.effectiveFinalAuthorReserveMillis(4_000L)).isEqualTo(1_000L);
        assertThat(ratioGuardrails.usesLegacyReserve()).isFalse();
    }

    @Test
    void legacyAbsoluteReserveIsCappedAtFiftyPercentOfBudgetAndFlaggedForWarning() {
        AgentGraphDefinition.Guardrails legacy = new AgentGraphDefinition.Guardrails(24, 40, 60_000L, 30_000L);
        assertThat(legacy.usesLegacyReserve()).isTrue();
        assertThat(legacy.effectiveFinalAuthorReserveMillis(40_000L)).isEqualTo(20_000L);
        assertThat(legacy.effectiveFinalAuthorReserveMillis(120_000L)).isEqualTo(30_000L);
    }

    @Test
    void productionYamlConfiguresRatioReserveAndExpertToolRoundsForAllFourGraphs() throws Exception {
        List<AgentGraphDefinition> graphs = new AgentGraphConfigurationLoader(
                new ClassPathResource("agent-graphs.yml")).load();
        assertThat(graphs).hasSize(4);
        for (AgentGraphDefinition graph : graphs) {
            AgentGraphDefinition.Guardrails g = graph.guardrails();
            assertThat(g.usesLegacyReserve()).as(graph.graphId()).isFalse();
            assertThat(g.finalAuthorReserveRatio()).as(graph.graphId()).isEqualTo(0.30);
            assertThat(g.finalAuthorReserveMinMillis()).as(graph.graphId()).isEqualTo(5_000L);
            assertThat(g.finalAuthorReserveMaxMillis()).as(graph.graphId()).isEqualTo(30_000L);
            assertThat(g.effectiveFinalAuthorReserveMillis(40_000L)).as(graph.graphId()).isEqualTo(12_000L);
            assertThat(g.effectiveMaxExpertToolRounds()).as(graph.graphId()).isGreaterThanOrEqualTo(3);
        }
    }

    @Test
    void syncAnalysisEndpointsAreRetiredAndReplacedByAsyncEndpoints() throws NoSuchMethodException {
        List<String> studentMethods = Arrays.stream(DrivingAgentController.class.getMethods())
                .map(Method::getName)
                .toList();
        List<String> roleMethods = Arrays.stream(RoleAgentController.class.getMethods())
                .map(Method::getName)
                .toList();

        assertThat(studentMethods).doesNotContain("advice").contains("adviceAsync");
        assertThat(roleMethods).doesNotContain("analyze").contains("analyzeAsync");
    }
}
