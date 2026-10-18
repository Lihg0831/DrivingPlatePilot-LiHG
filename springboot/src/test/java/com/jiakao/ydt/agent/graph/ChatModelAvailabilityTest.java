package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

import static org.assertj.core.api.Assertions.assertThat;

class ChatModelAvailabilityTest {

    private final GraphTestContext graphTestContext = new GraphTestContext();

    @Test
    void graphRuntimeResolvesExactlyOneGraphModelCandidate() {
        graphTestContext.run(ctx -> {
            ChatModel resolved = graphTestContext.graphModelForGraphRuntime(ctx);
            assertThat(resolved).isInstanceOf(TracedChatModel.class);
            assertThat(graphTestContext.graphModelBeanName(ctx)).isEqualTo("agentGraphChatModel");
            assertThat(ctx.getBean("agentGraphModelName", String.class)).isEqualTo("qwen-plus");
        });
    }
}
