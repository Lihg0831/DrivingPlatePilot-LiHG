package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-04 FR-04-08 / FR-04-02 / T4-10: Model tiering policy & batch supervisor routing tests.
 */
class ModelTieringAndBatchRoutingTest {

    @Test
    void tieringDisabledAlwaysPreservesPinnedModel() {
        AgentModelTieringPolicy policy = new AgentModelTieringPolicy();
        ResolvedAgentModelConfig pinned = pinnedConfig("qwen-plus");
        AiAgentProperties.Graph.ModelTiering tiering = new AiAgentProperties.Graph.ModelTiering();
        tiering.setEnabled(false);
        tiering.getRouterModels().put("STUDENT", "qwen-turbo");

        for (AgentModelTieringPolicy.NodeRole role : AgentModelTieringPolicy.NodeRole.values()) {
            AgentModelTieringPolicy.TieringDecision decision = policy.resolve(pinned, tiering, "STUDENT", role);
            assertThat(decision.effectiveModelName()).isEqualTo("qwen-plus");
            assertThat(decision.tiered()).isFalse();
            assertThat(decision.toEffectiveConfig()).isSameAs(pinned);
        }
    }

    @Test
    void tieringEnabledOverridesOnlyRouterAndPreservesSameProviderAndRevision() {
        AgentModelTieringPolicy policy = new AgentModelTieringPolicy();
        ResolvedAgentModelConfig pinned = pinnedConfig("qwen-plus");
        AiAgentProperties.Graph.ModelTiering tiering = new AiAgentProperties.Graph.ModelTiering();
        tiering.setEnabled(true);
        tiering.getRouterModels().put("STUDENT", "qwen-turbo");
        tiering.getRouterModels().put("COACH", "qwen-flash");

        // ROUTER on configured role -> uses router model, SAME provider/baseUrl/apiKey/revisions
        AgentModelTieringPolicy.TieringDecision routerDecision = policy.resolve(
                pinned, tiering, "STUDENT", AgentModelTieringPolicy.NodeRole.ROUTER);
        assertThat(routerDecision.effectiveModelName()).isEqualTo("qwen-turbo");
        assertThat(routerDecision.tiered()).isTrue();

        ResolvedAgentModelConfig effective = routerDecision.toEffectiveConfig();
        assertThat(effective.modelName()).isEqualTo("qwen-turbo");
        assertThat(effective.provider()).isEqualTo(pinned.provider());
        assertThat(effective.baseUrl()).isEqualTo(pinned.baseUrl());
        assertThat(effective.apiKey()).isEqualTo(pinned.apiKey());
        assertThat(effective.apiKeyBoundOrigin()).isEqualTo(pinned.apiKeyBoundOrigin());
        assertThat(effective.globalRevision()).isEqualTo(pinned.globalRevision());
        assertThat(effective.roleRevision()).isEqualTo(pinned.roleRevision());
        assertThat(effective.keyVersion()).isEqualTo(pinned.keyVersion());
        assertThat(effective.source()).isEqualTo(pinned.source());

        // ROUTER on unconfigured role -> stays on pinned model
        AgentModelTieringPolicy.TieringDecision unconfiguredRole = policy.resolve(
                pinned, tiering, "ADMIN", AgentModelTieringPolicy.NodeRole.ROUTER);
        assertThat(unconfiguredRole.effectiveModelName()).isEqualTo("qwen-plus");
        assertThat(unconfiguredRole.tiered()).isFalse();

        // EXPERT and AUTHOR -> NEVER downgraded
        assertThat(policy.resolve(pinned, tiering, "STUDENT", AgentModelTieringPolicy.NodeRole.EXPERT)
                .effectiveModelName()).isEqualTo("qwen-plus");
        assertThat(policy.resolve(pinned, tiering, "STUDENT", AgentModelTieringPolicy.NodeRole.AUTHOR)
                .effectiveModelName()).isEqualTo("qwen-plus");

        // Never auto-switch provider on failure
        assertThat(policy.allowProviderSwitchOnFailure()).isFalse();
    }

    @Test
    void batchRoutingParsesValidJsonRejectsDisallowedTargetsAndCapsBatchSize() {
        Set<String> allowed = Set.of("coach_roster_expert", "theory_weakness_expert", "readiness_expert");
        List<String> fallbackAll = List.of("coach_roster_expert", "theory_weakness_expert", "readiness_expert");

        // Valid JSON with markdown fence
        String validJson = """
                ```json
                {"experts":["coach_roster_expert","readiness_expert"],"reason":"先取名册与准备度"}
                ```
                """;
        BatchSupervisorRouting.BatchRoutingDecision ok = BatchSupervisorRouting.parse(
                validJson, allowed, fallbackAll, 2);
        assertThat(ok.fallback()).isFalse();
        assertThat(ok.selectedExperts()).containsExactly("coach_roster_expert", "readiness_expert");
        assertThat(ok.rejectedTargets()).isEmpty();
        assertThat(ok.deferredExperts()).isEmpty();
        assertThat(ok.reason()).isEqualTo("先取名册与准备度");

        // Mixed valid + disallowed/FINISH/unknown + cap batch size = 2
        String mixed = """
                思考后决定批量调度：
                {"experts":["coach_roster_expert","ghost_13800138000","FINISH","theory_weakness_expert","readiness_expert"],"reason":"全量补证"}
                """;
        BatchSupervisorRouting.BatchRoutingDecision capped = BatchSupervisorRouting.parse(
                mixed, allowed, fallbackAll, 2);
        assertThat(capped.fallback()).isFalse();
        assertThat(capped.selectedExperts()).containsExactly("coach_roster_expert", "theory_weakness_expert");
        assertThat(capped.deferredExperts()).containsExactly("readiness_expert");
        assertThat(capped.rejectedTargets()).hasSize(2);
        assertThat(String.join(",", capped.rejectedTargets())).doesNotContain("13800138000");

        // Deduplication + escaped quotes inside reason
        String dedup = "{\"experts\":[\"coach_roster_expert\",\"coach_roster_expert\",\"readiness_expert\"],\"reason\":\"优先查看\\\"重点\\\"学员\"}";
        BatchSupervisorRouting.BatchRoutingDecision deduped = BatchSupervisorRouting.parse(
                dedup, allowed, fallbackAll, 3);
        assertThat(deduped.fallback()).isFalse();
        assertThat(deduped.selectedExperts()).containsExactly("coach_roster_expert", "readiness_expert");
        assertThat(deduped.reason()).contains("重点");
    }

    @Test
    void batchRoutingFallsBackDeterministicallyToAllNonAuthorExpertsWhenInvalidOrEmpty() {
        AgentGraphDefinition graph = new AgentGraphDefinition(
                "coach_teaching_graph",
                "COACH",
                "COACH_TEACHING",
                new AgentGraphDefinition.Supervisor(
                        "coach_supervisor", "prompt", "instruction",
                        List.of("e1", "e2", "e3", "author", "FINISH")),
                List.of(
                        new AgentGraphDefinition.Expert("e1", "d1", "p1", "o1", List.of("COACH_FACTS"), false),
                        new AgentGraphDefinition.Expert("e2", "d2", "p2", "o2", List.of("COACH_READINESS"), false),
                        new AgentGraphDefinition.Expert("e3", "d3", "p3", "o3", List.of("KNOWLEDGE_SEARCH"), false),
                        new AgentGraphDefinition.Expert("author", "da", "pa", "oa", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60_000L));

        // 1. Malformed JSON
        BatchSupervisorRouting.BatchRoutingDecision malformed = BatchSupervisorRouting.parse(
                "not a json at all", graph, 2);
        assertThat(malformed.fallback()).isTrue();
        assertThat(malformed.selectedExperts()).containsExactly("e1", "e2", "e3");
        assertThat(malformed.fallbackReason()).isNotBlank();

        // 2. Empty experts array
        BatchSupervisorRouting.BatchRoutingDecision empty = BatchSupervisorRouting.parse(
                "{\"experts\":[],\"reason\":\"none\"}", graph, 2);
        assertThat(empty.fallback()).isTrue();
        assertThat(empty.selectedExperts()).containsExactly("e1", "e2", "e3");

        // 3. Only disallowed targets (author / unknown)
        BatchSupervisorRouting.BatchRoutingDecision allRejected = BatchSupervisorRouting.parse(
                "{\"experts\":[\"author\",\"unknown_node\"],\"reason\":\"bad\"}", graph, 2);
        assertThat(allRejected.fallback()).isTrue();
        assertThat(allRejected.selectedExperts()).containsExactly("e1", "e2", "e3");
        assertThat(allRejected.rejectedTargets()).containsExactly("author", "unknown_node");
    }

    private static ResolvedAgentModelConfig pinnedConfig(String modelName) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.STUDENT,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com",
                modelName,
                "sk-test-secret-do-not-log",
                "fp-1234",
                "https://dashscope.aliyuncs.com",
                3,
                5,
                1,
                AgentModelConfigSource.ROLE);
    }
}
