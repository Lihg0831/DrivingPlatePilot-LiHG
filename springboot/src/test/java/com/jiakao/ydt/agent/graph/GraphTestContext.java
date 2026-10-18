package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.mockito.Mockito.mock;

/**
 * Offline minimal-context base for the graph runtime. It assembles only the graph
 * model configuration plus a stub {@link ChatModel}, and never triggers
 * MySQL/Redis/Milvus auto-configuration (no {@code @SpringBootTest}).
 *
 * <p>The public API is frozen: {@link #run(Consumer)},
 * {@link #runWithYaml(Resource, Consumer)}, {@link #graphModelForGraphRuntime(ApplicationContext)}
 * and {@link #graphModelBeanName(ApplicationContext)}.</p>
 */
public final class GraphTestContext {

    private static final Logger log = LoggerFactory.getLogger(GraphTestContext.class);

    /** Bean name under which {@link #runWithYaml} registers the graph YAML resource. */
    public static final String GRAPH_YAML_RESOURCE_BEAN = "agentGraphYamlResource";

    /**
     * Bean name under which {@link #runWithYaml} exposes the strictly bound graph
     * definitions for the registered YAML.
     */
    public static final String GRAPH_DEFINITIONS_BEAN = "agentGraphDefinitions";

    private final ApplicationContextRunner runner;

    public GraphTestContext() {
        this.runner = new ApplicationContextRunner()
                .withUserConfiguration(AgentGraphModelConfiguration.class, StubChatModelConfiguration.class);
    }

    public void run(Consumer<ApplicationContext> assertions) {
        runner.run(context -> {
            logStarted();
            assertions.accept(context);
        });
    }

    /**
     * Registers the graph YAML resource and binds it with the production strict loader,
     * so an invalid key set (for example camelCase {@code isFinalAuthor}) fails context
     * startup instead of being silently defaulted. The bound list is available under
     * {@link #GRAPH_DEFINITIONS_BEAN}.
     */
    public void runWithYaml(Resource yaml, Consumer<ApplicationContext> assertions) {
        ApplicationContextRunner yamlRunner = runner
                .withBean(GRAPH_YAML_RESOURCE_BEAN, Resource.class, () -> yaml)
                .withUserConfiguration(GraphYamlBindingConfiguration.class);
        yamlRunner.run(context -> {
            logStarted();
            assertions.accept(context);
        });
    }

    public ChatModel graphModelForGraphRuntime(ApplicationContext context) {
        return context.getBean(ChatModel.class);
    }

    public String graphModelBeanName(ApplicationContext context) {
        ChatModel primary = context.getBean(ChatModel.class);
        for (Map.Entry<String, ChatModel> entry : context.getBeansOfType(ChatModel.class).entrySet()) {
            if (entry.getValue() == primary) {
                return entry.getKey();
            }
        }
        throw new IllegalStateException("No primary ChatModel bean resolves for the graph runtime");
    }

    private void logStarted() {
        log.info("graph-test-context started");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubChatModelConfiguration {

        /**
         * Same-named stub for the auto-configured native DashScope model so the
         * offline context never constructs a real DashScope client.
         */
        @Bean("dashScopeChatModel")
        ChatModel dashScopeChatModel() {
            return mock(ChatModel.class);
        }
    }

    /**
     * Strict binding of the YAML registered by {@link #runWithYaml}; the bean is eager,
     * so a binding failure fails context startup (never a silent default).
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class GraphYamlBindingConfiguration {

        @Bean(GRAPH_DEFINITIONS_BEAN)
        List<AgentGraphDefinition> agentGraphDefinitions(
                @Qualifier(GRAPH_YAML_RESOURCE_BEAN) Resource yaml) {
            return new AgentGraphConfigurationLoader(yaml).load();
        }
    }
}
