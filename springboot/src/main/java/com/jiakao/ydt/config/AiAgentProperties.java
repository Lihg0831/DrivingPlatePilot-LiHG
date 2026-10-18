package com.jiakao.ydt.config;

import com.jiakao.ydt.agent.role.model.RoleAgentType;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Runtime guardrails for the in-process driving advice Agent.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.agent")
public class AiAgentProperties {

    private boolean enabled = false;
    private int maxToolCalls = 6;
    private int maxReplans = 1;
    private long maxExecutionMillis = 15000;
    private RoleAgents roleAgents = new RoleAgents();
    private Graph graph = new Graph();

    @Getter
    @Setter
    public static class RoleAgents {

        private boolean enabled = false;
        private boolean coachEnabled = false;
        private boolean schoolEnabled = false;
        private boolean adminEnabled = false;

        public boolean enabledFor(RoleAgentType roleAgentType) {
            if (!enabled || roleAgentType == null) {
                return false;
            }
            return switch (roleAgentType) {
                case COACH_TEACHING -> coachEnabled;
                case SCHOOL_OPERATION -> schoolEnabled;
                case ADMIN_GOVERNANCE -> adminEnabled;
            };
        }
    }

    /**
     * Graph-runtime budgets, windowing and executor sizing.
     */
    @Getter
    @Setter
    public static class Graph {

        private long syncMaxExecutionMillis = 40_000L;
        private long asyncMaxExecutionMillis = 120_000L;
        private int maxRounds = 10;
        private int maxLlmCalls = 24;
        private long maxTotalTokens = 60_000L;
        private int maxPromptTokens = 8_000;
        private int messageWindow = 8;
        private Trajectory trajectory = new Trajectory(true, false, "logs/agent-trajectory.jsonl");
        private Executor executor = new Executor(4, 8);

        @Getter
        @Setter
        public static class Trajectory {

            private boolean databaseEnabled;
            private boolean jsonlEnabled;
            private String jsonlPath;

            public Trajectory() {
            }

            public Trajectory(boolean databaseEnabled, boolean jsonlEnabled, String jsonlPath) {
                this.databaseEnabled = databaseEnabled;
                this.jsonlEnabled = jsonlEnabled;
                this.jsonlPath = jsonlPath;
            }
        }

        @Getter
        @Setter
        public static class Executor {

            private int workers;
            private int queueCapacity;

            public Executor() {
            }

            public Executor(int workers, int queueCapacity) {
                this.workers = workers;
                this.queueCapacity = queueCapacity;
            }
        }
    }
}
