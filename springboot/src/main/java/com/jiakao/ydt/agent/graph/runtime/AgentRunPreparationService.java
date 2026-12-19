package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Agent 运行准备服务（SPEC-06 FR-06-05 / §10 / T6-5）。
 *
 * <p>负责开关与角色范围预检、图 ID 服务端选定与复核、窗口/科目规范化、
 * 模型配置快照解析（先解析后建行）、预算与 deadline 计算、脱敏请求摘要构造及
 * {@code RUNNING} 运行记录创建。</p>
 */
@Service
public class AgentRunPreparationService {

    static final String MESSAGE_TIMEOUT = "Agent 执行超时";
    private static final int MAX_INPUT_CODE_POINTS = 200;

    private enum Mode {
        SYNC,
        ASYNC
    }

    private final AiAgentProperties properties;
    private final RoleAgentProfileRegistry profileRegistry;
    private final AiAgentRunService runService;
    private final AgentModelResolver modelResolver;

    @Autowired
    public AgentRunPreparationService(
            AiAgentProperties properties,
            RoleAgentProfileRegistry profileRegistry,
            AiAgentRunService runService,
            ObjectProvider<AgentModelResolver> modelResolver) {
        this(properties, profileRegistry, runService,
                modelResolver == null ? null : modelResolver.getIfAvailable());
    }

    public AgentRunPreparationService(
            AiAgentProperties properties,
            RoleAgentProfileRegistry profileRegistry,
            AiAgentRunService runService,
            AgentModelResolver modelResolver) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.profileRegistry = Objects.requireNonNull(profileRegistry, "profileRegistry");
        this.runService = Objects.requireNonNull(runService, "runService");
        this.modelResolver = modelResolver;
    }

    public AgentGraphExecutionService.Prepared prepareSync(SecurityUser user, AgentGraphRequest request) {
        return prepare(user, request, Mode.SYNC);
    }

    public AgentGraphExecutionService.Prepared prepareAsync(
            SecurityUser user,
            AgentGraphRequest request,
            AgentGraphAsyncExecutor.Admission admission) {
        if (admission == null || !admission.isHeld()) {
            throw new IllegalArgumentException(
                    "异步运行必须由 AgentGraphAsyncExecutor 在持有容量租约时准备，绝不允许先建行后占容量");
        }
        return prepare(user, request, Mode.ASYNC);
    }

    private AgentGraphExecutionService.Prepared prepare(
            SecurityUser user, AgentGraphRequest request, Mode mode) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(request, "request");
        RoleAgentType roleAgentType = roleEntrance(request);
        requireEnabled(user, roleAgentType);

        String graphId = requireGraphId(request, roleAgentType);
        String agentType = roleAgentType == null
                ? AgentGraphExecutionService.STUDENT_AGENT_TYPE
                : roleAgentType.agentType();
        int periodDays = resolvePeriodDays(request, roleAgentType);
        if (roleAgentType == null) {
            studentSubject(request);
        }
        AgentGraphRequest normalized = request.withEntrance(graphId, agentType)
                .withNormalized(normalizedInput(request, roleAgentType), periodDays);

        ResolvedAgentModelConfig modelSnapshot = null;
        AgentModelRunPin modelPin = null;
        if (modelResolver != null) {
            modelSnapshot = modelResolver.resolve(user == null ? null : user.getRoleCode());
            modelPin = AgentModelRunPin.from(modelSnapshot);
        }

        long budgetMillis = mode == Mode.ASYNC ? asyncExecutionBudgetMillis() : executionBudgetMillis();
        long deadlineNanos = deadlineFor(System.nanoTime(), budgetMillis);
        Map<String, Object> persisted = persistedRequest(request, graphId, agentType, periodDays);
        String requestId = TrajectoryStructuredLogger.currentRequestId();
        String title = runTitle(normalized);
        LocalDateTime factCutoffAt = LocalDateTime.now();
        LocalDateTime queuedAt = mode == Mode.ASYNC ? factCutoffAt : null;
        final AgentModelRunPin effectivePin = modelPin;
        long runId = AiAgentRunService.withPendingQueuedAt(queuedAt, () -> {
            if (modelResolver != null) {
                return runService.start(
                        user,
                        agentType,
                        title,
                        persisted,
                        budgetMillis,
                        mode == Mode.ASYNC
                                ? asyncStaleGraceMillis(budgetMillis)
                                : AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS,
                        mode == Mode.ASYNC ? graphId : null,
                        effectivePin);
            }
            return mode == Mode.ASYNC
                    ? runService.start(user, agentType, title, persisted, budgetMillis,
                            asyncStaleGraceMillis(budgetMillis), graphId)
                    : runService.start(user, agentType, title, persisted, budgetMillis);
        });
        return AgentGraphExecutionService.issuePrepared(
                user, normalized, roleAgentType, runId, requestId, deadlineNanos, factCutoffAt, modelSnapshot);
    }

    public static String graphIdFor(RoleAgentType roleAgentType) {
        Objects.requireNonNull(roleAgentType, "roleAgentType");
        return switch (roleAgentType) {
            case COACH_TEACHING -> "coach_teaching_graph";
            case SCHOOL_OPERATION -> "school_operation_graph";
            case ADMIN_GOVERNANCE -> "admin_governance_graph";
        };
    }

    public static String normalizeRequestText(String value) {
        return redactBounded(value);
    }

    public static long deadlineFor(long nowNanos, long budgetMillis) {
        long budgetNanos = Duration.ofMillis(Math.max(1L, budgetMillis)).toNanos();
        return nowNanos > Long.MAX_VALUE - budgetNanos ? Long.MAX_VALUE : nowNanos + budgetNanos;
    }

    public static Duration remainingFor(long nowNanos, long deadlineNanos) {
        if (deadlineNanos == Long.MAX_VALUE) {
            return Duration.ofDays(1);
        }
        long remaining = deadlineNanos - nowNanos;
        if (remaining <= 0) {
            throw new BusinessException(504, "TIMEOUT: " + MESSAGE_TIMEOUT);
        }
        return Duration.ofNanos(remaining);
    }

    static int studentSubject(AgentGraphRequest request) {
        Integer subject = request.subject() == null ? 1 : request.subject();
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return subject;
    }

    static String subjectLabel(Integer subject) {
        return Integer.valueOf(4).equals(subject) ? "科目四" : "科目一";
    }

    static String bound(String value, int maxCodePoints) {
        String text = value == null ? "" : value;
        return text.codePointCount(0, text.length()) <= maxCodePoints
                ? text
                : text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }

    private RoleAgentType roleEntrance(AgentGraphRequest request) {
        if (!request.roleEntrance()) {
            return null;
        }
        String agentType = request.agentType();
        if (agentType != null) {
            for (RoleAgentType type : RoleAgentType.values()) {
                if (type.agentType().equals(agentType)) {
                    return type;
                }
            }
        }
        return profileRegistry.profileForRole(agentType).agentType();
    }

    private void requireEnabled(SecurityUser user, RoleAgentType roleAgentType) {
        if (roleAgentType == null) {
            if (properties == null || !properties.isEnabled()) {
                throw new BusinessException("驾考 Agent 功能未启用");
            }
            return;
        }
        if (properties == null || properties.getRoleAgents() == null
                || !properties.getRoleAgents().enabledFor(roleAgentType)) {
            throw new BusinessException(403, "当前角色 Agent 未启用");
        }
        if (user == null || user.getId() == null || user.getRoleCode() == null) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
        try {
            if (RoleAgentType.forRole(user.getRoleCode()) != roleAgentType) {
                throw new BusinessException(403, "当前角色未授权使用角色 Agent");
            }
        } catch (IllegalArgumentException notARole) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
    }

    private static String requireGraphId(AgentGraphRequest request, RoleAgentType roleAgentType) {
        String expected = roleAgentType == null
                ? AgentGraphExecutionService.STUDENT_GRAPH_ID
                : graphIdFor(roleAgentType);
        if (request.graphId() != null && !request.graphId().isBlank() && !expected.equals(request.graphId())) {
            throw new IllegalArgumentException("服务端选定的图是 " + expected
                    + "，请求里的 graphId 不可被客户端覆盖: " + request.graphId());
        }
        return expected;
    }

    private int resolvePeriodDays(AgentGraphRequest request, RoleAgentType roleAgentType) {
        Integer requested = request.periodDays();
        if (roleAgentType == null) {
            return StudentAgentScopeResolver.periodDays(requested);
        }
        int periodDays = requested == null ? AgentGraphExecutionService.DEFAULT_PERIOD_DAYS : requested;
        if (periodDays < StudentAgentScopeResolver.MIN_PERIOD_DAYS
                || periodDays > StudentAgentScopeResolver.MAX_PERIOD_DAYS) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
        return periodDays;
    }

    private String normalizedInput(AgentGraphRequest request, RoleAgentType roleAgentType) {
        String raw = request.input();
        if (raw == null || raw.isBlank()) {
            raw = request.goal() == null ? "" : request.goal();
        }
        if (roleAgentType != null && request.analysisType() != null) {
            raw = request.analysisType() + (raw.isBlank() ? "" : "：" + raw);
        }
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim(), MAX_INPUT_CODE_POINTS);
    }

    private Map<String, Object> persistedRequest(
            AgentGraphRequest request, String graphId, String agentType, int periodDays) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("graphId", graphId);
        summary.put("agentType", agentType);
        if (request.roleEntrance()) {
            summary.put("analysisType", request.analysisType());
            summary.put("periodDays", periodDays);
            summary.put("focus", redactBounded(request.input()));
            return Map.copyOf(summary);
        }
        summary.put("subject", request.subject() == null ? 1 : request.subject());
        summary.put("windowDays", periodDays);
        summary.put("goal", redactBounded(request.input()));
        summary.put(AgentGraphExecutionService.INTERNAL_GOAL_KEY, AgentGraphExecutionService.STUDENT_GOAL);
        summary.put("topK", request.topK() == null ? AgentGraphExecutionService.DEFAULT_TOP_K : request.topK());
        if (request.studentPreferences() != null && !request.studentPreferences().isEmpty()) {
            summary.put("preferences", request.studentPreferences().toSummaryMap());
        }
        return Map.copyOf(summary);
    }

    private static String redactBounded(String value) {
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(value == null ? "" : value)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim(), MAX_INPUT_CODE_POINTS);
    }

    private String runTitle(AgentGraphRequest request) {
        if (request.roleEntrance()) {
            try {
                return RoleAgentAnalysisType.valueOf(request.analysisType()).title();
            } catch (IllegalArgumentException ignored) {
                return "角色 Agent 分析";
            }
        }
        return subjectLabel(request.subject()) + "练习建议";
    }

    private long executionBudgetMillis() {
        AiAgentProperties.Graph graph = properties.getGraph();
        long graphSync = graph == null ? 40_000L : graph.getSyncMaxExecutionMillis();
        return Math.min(AgentGraphExecutionService.MAX_BROWSER_SAFE_EXECUTION_MILLIS, Math.max(1L, graphSync));
    }

    private long asyncExecutionBudgetMillis() {
        AiAgentProperties.Graph graph = properties.getGraph();
        long graphAsync = graph == null ? 120_000L : graph.getAsyncMaxExecutionMillis();
        return Math.max(1L, graphAsync);
    }

    private long asyncStaleGraceMillis(long budgetMillis) {
        AiAgentProperties.Graph graph = properties.getGraph();
        AiAgentProperties.Graph.Executor executor = graph == null ? null : graph.getExecutor();
        int workers = executor == null ? 1 : Math.max(1, executor.getWorkers());
        int queue = executor == null ? 0 : Math.max(0, executor.getQueueCapacity());
        long worstCaseQueueWait = ((queue + workers - 1L) / workers) * budgetMillis;
        return worstCaseQueueWait + AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS;
    }
}
