package com.jiakao.ydt.ai.chatagent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Runtime flags and bounded resource budgets for the homepage read-only chat agent.
 *
 * <p>Java POJO defaults keep {@code agentEnabled=false} so lightweight unit tests and emergency
 * rollbacks stay cleanly on the legacy {@code OpenAiChatService} path unless explicitly enabled.</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai.chat")
public class HomeChatAgentProperties {

    private boolean agentEnabled = false;
    private boolean suggestionsEnabled = true;
    private int maxToolRounds = 2;
    private int maxTotalToolCalls = 4;
    private int toolConcurrency = 2;
    private long toolTimeoutMillis = 3000L;
    private int maxTokens = 1500;
    private int requestTimeoutSeconds = 60;
    private long suggestionTimeoutMillis = 3000L;
    private int suggestionMaxTokens = 180;
    private double temperature = 0.4;

    public int boundedMaxToolRounds() {
        return Math.max(1, Math.min(3, maxToolRounds));
    }

    public int boundedMaxTotalToolCalls() {
        return Math.max(1, Math.min(6, maxTotalToolCalls));
    }

    public int boundedToolConcurrency() {
        return Math.max(1, Math.min(4, toolConcurrency));
    }

    public long boundedToolTimeoutMillis() {
        return Math.max(200L, Math.min(15_000L, toolTimeoutMillis));
    }

    public int boundedMaxTokens() {
        return Math.max(256, Math.min(4096, maxTokens));
    }

    public int boundedRequestTimeoutSeconds() {
        return Math.max(5, Math.min(115, requestTimeoutSeconds));
    }

    public long boundedSuggestionTimeoutMillis() {
        return Math.max(200L, Math.min(10_000L, suggestionTimeoutMillis));
    }

    public int boundedSuggestionMaxTokens() {
        return Math.max(64, Math.min(300, suggestionMaxTokens));
    }
}
