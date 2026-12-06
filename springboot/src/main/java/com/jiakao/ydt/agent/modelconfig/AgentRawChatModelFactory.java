package com.jiakao.ydt.agent.modelconfig;

import org.springframework.ai.chat.model.ChatModel;

import java.time.Duration;

/**
 * Protocol-neutral factory for creating raw {@link ChatModel} clients from a resolved
 * role-agent model configuration (SPEC-01 FR-01-10 / §11 / §12).
 */
public interface AgentRawChatModelFactory {

    ChatModel create(ResolvedAgentModelConfig config, Duration timeout);
}
