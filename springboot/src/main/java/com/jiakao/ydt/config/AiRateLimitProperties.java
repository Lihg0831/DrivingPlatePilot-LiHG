package com.jiakao.ydt.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Request size and per-user rate limits for the in-process AI endpoints.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.rate-limit")
public class AiRateLimitProperties {

    private boolean enabled = true;
    private int windowSeconds = 60;
    private int chatRequestsPerWindow = 30;
    private int agentRequestsPerWindow = 10;
    private int maxMessageChars = 4000;
    private int maxHistoryMessages = 12;
    private int maxHistoryItemChars = 2000;
    private int maxAgentGoalChars = 200;
    private int roleAgentRequestsPerWindow = 10;
    private int maxRoleAgentFocusChars = 200;
    private int adminModelTestRequestsPerWindow = 10;
    private int suggestionsRequestsPerWindow = 60;
    private int examTutorRequestsPerWindow = 20;
    private int guestExamTutorRequestsPerWindow = 12;
    private int examReviewRequestsPerWindow = 15;
    private int guestSmartDrillRequestsPerWindow = 10;
    private int reviewInsightRefreshRequestsPerWindow = 3;
    private int venueTipsRequestsPerWindow = 15;
    private int coachCopilotRequestsPerWindow = 20;
    private int chatCopilotRequestsPerWindow = 20;
    private int feedbackCopilotRequestsPerWindow = 20;
    private int questionCopilotRequestsPerWindow = 20;
    private int opsBriefRequestsPerWindow = 10;
}
