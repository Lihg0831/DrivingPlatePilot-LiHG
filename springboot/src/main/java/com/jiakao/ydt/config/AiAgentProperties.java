package com.jiakao.ydt.config;

import com.jiakao.ydt.agent.role.model.RoleAgentType;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Runtime guardrails for the in-process driving advice Agent.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.agent")
public class AiAgentProperties {

    private boolean enabled = false;
    private RoleAgents roleAgents = new RoleAgents();
    private Graph graph = new Graph();

    @Getter
    @Setter
    public static class RoleAgents {

        private boolean enabled = false;
        private boolean coachEnabled = false;
        private boolean schoolEnabled = false;
        private boolean adminEnabled = false;
        private DataQuality dataQuality = new DataQuality();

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

        @Getter
        @Setter
        public static class DataQuality {
            public static final int DEFAULT_STALE_ENROLLMENT_DAYS = 90;
            public static final int MIN_STALE_ENROLLMENT_DAYS = 1;
            public static final int MAX_STALE_ENROLLMENT_DAYS = 3650;

            private int staleEnrollmentDays = DEFAULT_STALE_ENROLLMENT_DAYS;

            public int validatedStaleEnrollmentDays() {
                if (staleEnrollmentDays < MIN_STALE_ENROLLMENT_DAYS
                        || staleEnrollmentDays > MAX_STALE_ENROLLMENT_DAYS) {
                    throw new IllegalArgumentException(
                            "staleEnrollmentDays 必须在 " + MIN_STALE_ENROLLMENT_DAYS
                                    + " 到 " + MAX_STALE_ENROLLMENT_DAYS + " 天之间");
                }
                return staleEnrollmentDays;
            }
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
        private int maxPromptTokens = 8_000;
        private int messageWindow = 8;
        private Trajectory trajectory = new Trajectory(true, false, "logs/agent-trajectory.jsonl");
        private Executor executor = new Executor(4, 8);

        /** SPEC-04 / AC-04-11: 448m resource baseline concurrency bounds. */
        public static final int MIN_STAGE4_CONCURRENCY = 1;
        public static final int MAX_STAGE4_CONCURRENCY = 2;

        private boolean deterministicFactsEnabled = false;
        private List<String> deterministicFactsRoles = new ArrayList<>();
        private int deterministicFactsConcurrency = MAX_STAGE4_CONCURRENCY;
        private boolean parallelGraphEnabled = false;
        private List<String> parallelRoles = new ArrayList<>();
        private int parallelMaxConcurrency = MAX_STAGE4_CONCURRENCY;
        public static final String STUDENT_REPORT_V1 = "v1";
        public static final String STUDENT_REPORT_V2 = "v2";
        public static final String REPORT_V1 = "v1";
        public static final String REPORT_V2 = "v2";

        private boolean streamProgressEnabled = true;
        private boolean structuredAuthorEnabled = true;
        private boolean toolDistillationEnabled = true;
        private String studentReportVersion = STUDENT_REPORT_V1;
        private String coachReportVersion = REPORT_V1;
        private String schoolReportVersion = REPORT_V1;
        private String adminReportVersion = REPORT_V1;
        private boolean factGroundedInsightsEnabled = false;
        private ModelTiering modelTiering = new ModelTiering();

        public String effectiveStudentReportVersion() {
            return normalizeReportVersion(studentReportVersion);
        }

        public boolean isStudentV2Enabled() {
            return STUDENT_REPORT_V2.equals(effectiveStudentReportVersion());
        }

        public String effectiveCoachReportVersion() {
            return normalizeReportVersion(coachReportVersion);
        }

        public boolean isCoachV2Enabled() {
            return REPORT_V2.equals(effectiveCoachReportVersion());
        }

        public String effectiveSchoolReportVersion() {
            return normalizeReportVersion(schoolReportVersion);
        }

        public boolean isSchoolV2Enabled() {
            return REPORT_V2.equals(effectiveSchoolReportVersion());
        }

        public String effectiveAdminReportVersion() {
            return normalizeReportVersion(adminReportVersion);
        }

        public boolean isAdminV2Enabled() {
            return REPORT_V2.equals(effectiveAdminReportVersion());
        }

        private static String normalizeReportVersion(String raw) {
            if (raw == null || raw.isBlank()) {
                return REPORT_V1;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            return REPORT_V2.equals(normalized) ? REPORT_V2 : REPORT_V1;
        }

        public boolean isDeterministicFactsEnabledFor(String roleCode) {
            return isRoleEnabled(deterministicFactsEnabled, deterministicFactsRoles, roleCode);
        }

        public int effectiveDeterministicFactsConcurrency() {
            return clampConcurrency(deterministicFactsConcurrency);
        }

        public boolean isParallelGraphEnabledFor(String roleCode) {
            return isRoleEnabled(parallelGraphEnabled, parallelRoles, roleCode);
        }

        public int effectiveParallelMaxConcurrency() {
            return clampConcurrency(parallelMaxConcurrency);
        }

        private static int clampConcurrency(int configured) {
            return Math.max(MIN_STAGE4_CONCURRENCY, Math.min(MAX_STAGE4_CONCURRENCY, configured));
        }

        private static boolean isRoleEnabled(boolean masterSwitch, List<String> configuredRoles, String roleCode) {
            if (!masterSwitch || roleCode == null || roleCode.isBlank()) {
                return false;
            }
            Set<String> normalized = normalizeRoles(configuredRoles);
            if (normalized.isEmpty()) {
                return true;
            }
            return normalized.contains(roleCode.trim().toUpperCase(Locale.ROOT));
        }

        private static Set<String> normalizeRoles(List<String> rawRoles) {
            if (rawRoles == null || rawRoles.isEmpty()) {
                return Set.of();
            }
            Set<String> result = new LinkedHashSet<>();
            for (String entry : rawRoles) {
                if (entry == null || entry.isBlank()) {
                    continue;
                }
                for (String token : entry.split(",")) {
                    String trimmed = token.trim();
                    if (!trimmed.isEmpty()) {
                        result.add(trimmed.toUpperCase(Locale.ROOT));
                    }
                }
            }
            return result;
        }

        @Getter
        @Setter
        public static class ModelTiering {

            private boolean enabled = false;
            private Map<String, String> routerModels = new LinkedHashMap<>();

            /**
             * Returns the trimmed non-blank router model configured for {@code roleCode}
             * (case-insensitive), or {@code null} when none is configured.
             */
            public String routerModelFor(String roleCode) {
                if (roleCode == null || roleCode.isBlank() || routerModels == null || routerModels.isEmpty()) {
                    return null;
                }
                String target = roleCode.trim().toUpperCase(Locale.ROOT);
                for (Map.Entry<String, String> entry : routerModels.entrySet()) {
                    if (entry.getKey() != null && entry.getKey().trim().toUpperCase(Locale.ROOT).equals(target)) {
                        String value = entry.getValue();
                        if (value != null && !value.isBlank()) {
                            return value.trim();
                        }
                        return null;
                    }
                }
                return null;
            }
        }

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
