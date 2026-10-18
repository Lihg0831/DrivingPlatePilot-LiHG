package com.jiakao.ydt.agent.graph.config;

import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Wires the single graph-chain {@link ChatModel}.
 *
 * <p>The auto-configured native {@code DashScopeChatModel} stays registered under its
 * own bean name; this configuration only adds the {@link TracedChatModel} wrapper as the
 * {@code @Primary} {@link ChatModel}, so graph-chain injection points resolve uniquely
 * to the traced qwen-plus model while the container keeps both beans (spec §7.1).</p>
 *
 * <p>结构化日志（§11.5）在这里注入：{@link TrajectoryStructuredLogger} 用
 * {@link ObjectProvider} 取，因此最小图上下文（{@code GraphTestContext} 之类没有该 Bean 的
 * 装配）仍然能建立模型——只是不发射日志，而不是启动失败。</p>
 */
@Configuration(proxyBeanMethods = false)
public class AgentGraphModelConfiguration {

    public static final String AGENT_GRAPH_CHAT_MODEL_BEAN = "agentGraphChatModel";
    public static final String AGENT_GRAPH_MODEL_NAME_BEAN = "agentGraphModelName";
    public static final String AGENT_GRAPH_MODEL = "qwen-plus";

    @Bean(AGENT_GRAPH_MODEL_NAME_BEAN)
    public String agentGraphModelName() {
        return AGENT_GRAPH_MODEL;
    }

    @Bean(AGENT_GRAPH_CHAT_MODEL_BEAN)
    @Primary
    public ChatModel agentGraphChatModel(
            @Qualifier("dashScopeChatModel") ChatModel delegate,
            ObjectProvider<TrajectoryStructuredLogger> structuredLogger) {
        return new TracedChatModel(delegate, AGENT_GRAPH_MODEL, structuredLogger.getIfAvailable());
    }
}
