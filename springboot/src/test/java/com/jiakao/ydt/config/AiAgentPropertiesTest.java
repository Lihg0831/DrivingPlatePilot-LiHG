package com.jiakao.ydt.config;

import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AiAgentPropertiesTest {

    @Test
    void graphDefaultsMatchTheApprovedBudgets() {
        AiAgentProperties.Graph graph = new AiAgentProperties().getGraph();
        assertThat(graph.getSyncMaxExecutionMillis()).isEqualTo(40_000L);
        assertThat(graph.getAsyncMaxExecutionMillis()).isEqualTo(120_000L);
        assertThat(graph.getMaxPromptTokens()).isEqualTo(8_000);
        assertThat(graph.getMessageWindow()).isEqualTo(8);
        assertThat(graph.getExecutor().getWorkers()).isEqualTo(4);
        assertThat(graph.getExecutor().getQueueCapacity()).isEqualTo(8);
        assertThat(graph.getTrajectory().isDatabaseEnabled()).isTrue();
        assertThat(graph.getTrajectory().isJsonlEnabled()).isFalse();
    }

    @Test
    void stage4SwitchesHaveSafeDefaultsAndClampConcurrencyTo448mCeiling() {
        AiAgentProperties properties = new AiAgentProperties();
        assertThat(properties.isEnabled()).isFalse();

        AiAgentProperties.Graph graph = properties.getGraph();
        assertThat(graph.isDeterministicFactsEnabled()).isFalse();
        assertThat(graph.getDeterministicFactsRoles()).isEmpty();
        assertThat(graph.isDeterministicFactsEnabledFor("STUDENT")).isFalse();
        assertThat(graph.getDeterministicFactsConcurrency()).isEqualTo(2);
        assertThat(graph.effectiveDeterministicFactsConcurrency()).isEqualTo(2);

        assertThat(graph.isParallelGraphEnabled()).isFalse();
        assertThat(graph.getParallelRoles()).isEmpty();
        assertThat(graph.isParallelGraphEnabledFor("COACH")).isFalse();
        assertThat(graph.getParallelMaxConcurrency()).isEqualTo(2);
        assertThat(graph.effectiveParallelMaxConcurrency()).isEqualTo(2);

        assertThat(graph.isStreamProgressEnabled()).isTrue();
        assertThat(graph.isStructuredAuthorEnabled()).isTrue();
        assertThat(graph.isToolDistillationEnabled()).isTrue();
        assertThat(graph.getModelTiering().isEnabled()).isFalse();
        assertThat(graph.getModelTiering().routerModelFor("STUDENT")).isNull();

        // Concurrency clamping [1, 2] per 448m baseline / AC-04-11
        graph.setDeterministicFactsConcurrency(0);
        assertThat(graph.effectiveDeterministicFactsConcurrency()).isEqualTo(1);
        graph.setDeterministicFactsConcurrency(8);
        assertThat(graph.effectiveDeterministicFactsConcurrency()).isEqualTo(2);
        graph.setParallelMaxConcurrency(-3);
        assertThat(graph.effectiveParallelMaxConcurrency()).isEqualTo(1);
        graph.setParallelMaxConcurrency(16);
        assertThat(graph.effectiveParallelMaxConcurrency()).isEqualTo(2);
    }

    @Test
    void roleScopedSwitchesAndModelTieringLookupHandleCaseAndBlankEntries() {
        AiAgentProperties.Graph graph = new AiAgentProperties().getGraph();

        // Enabled with blank role list -> enabled for all roles
        graph.setDeterministicFactsEnabled(true);
        assertThat(graph.isDeterministicFactsEnabledFor("STUDENT")).isTrue();
        assertThat(graph.isDeterministicFactsEnabledFor("admin")).isTrue();
        assertThat(graph.isDeterministicFactsEnabledFor("  ")).isFalse();

        // Enabled with explicit roles -> only matching roles
        graph.setDeterministicFactsRoles(java.util.List.of("COACH", "school"));
        assertThat(graph.isDeterministicFactsEnabledFor("COACH")).isTrue();
        assertThat(graph.isDeterministicFactsEnabledFor("SCHOOL")).isTrue();
        assertThat(graph.isDeterministicFactsEnabledFor("STUDENT")).isFalse();

        graph.setParallelGraphEnabled(true);
        graph.setParallelRoles(java.util.List.of("COACH,SCHOOL"));
        assertThat(graph.isParallelGraphEnabledFor("coach")).isTrue();
        assertThat(graph.isParallelGraphEnabledFor("SCHOOL")).isTrue();
        assertThat(graph.isParallelGraphEnabledFor("ADMIN")).isFalse();

        graph.getModelTiering().getRouterModels().put("STUDENT", "  qwen-turbo  ");
        graph.getModelTiering().getRouterModels().put("COACH", "   ");
        assertThat(graph.getModelTiering().routerModelFor("student")).isEqualTo("qwen-turbo");
        assertThat(graph.getModelTiering().routerModelFor("COACH")).isNull();
        assertThat(graph.getModelTiering().routerModelFor("ADMIN")).isNull();
    }

    @Test
    void applicationYamlBindsAllStage4SwitchesWithApprovedPostStage6Defaults() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));

        new ApplicationContextRunner()
                .withUserConfiguration(BindConfig.class)
                .withInitializer(ctx -> sources.forEach(s -> ctx.getEnvironment().getPropertySources().addLast(s)))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AiAgentProperties props = context.getBean(AiAgentProperties.class);
                    assertThat(props.isEnabled()).isTrue();
                    AiAgentProperties.Graph graph = props.getGraph();
                    assertThat(graph.isDeterministicFactsEnabled()).isTrue();
                    assertThat(graph.effectiveDeterministicFactsConcurrency()).isEqualTo(2);
                    assertThat(graph.isParallelGraphEnabled()).isFalse();
                    assertThat(graph.effectiveParallelMaxConcurrency()).isEqualTo(2);
                    assertThat(graph.isStreamProgressEnabled()).isTrue();
                    assertThat(graph.isStructuredAuthorEnabled()).isTrue();
                    assertThat(graph.isToolDistillationEnabled()).isTrue();
                    assertThat(graph.getModelTiering().isEnabled()).isTrue();
                    assertThat(graph.getModelTiering().routerModelFor("STUDENT")).isNull();

                    AgentModelConfigProperties modelProps = context.getBean(AgentModelConfigProperties.class);
                    assertThat(modelProps.isConfigEnabled()).isTrue();
                });

        // Explicit rollback via env-style overrides remains supported
        new ApplicationContextRunner()
                .withUserConfiguration(BindConfig.class)
                .withPropertyValues(
                        "AI_AGENT_DETERMINISTIC_FACTS_ENABLED=false",
                        "AI_AGENT_MODEL_CONFIG_ENABLED=false",
                        "AI_AGENT_MODEL_TIERING_ENABLED=false")
                .withInitializer(ctx -> sources.forEach(s -> ctx.getEnvironment().getPropertySources().addLast(s)))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AiAgentProperties props = context.getBean(AiAgentProperties.class);
                    AgentModelConfigProperties modelProps = context.getBean(AgentModelConfigProperties.class);
                    assertThat(props.getGraph().isDeterministicFactsEnabled()).isFalse();
                    assertThat(props.getGraph().getModelTiering().isEnabled()).isFalse();
                    assertThat(modelProps.isConfigEnabled()).isFalse();
                });
    }

    @EnableConfigurationProperties({AiAgentProperties.class, AgentModelConfigProperties.class})
    static class BindConfig {
    }
}
