package com.jiakao.ydt.agent.role.model;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 角色 Agent 的公开同步结果。
 *
 * <p>尾部两个组件是加性扩展：{@code delivery}（图链路的完整交付物）与 {@code orchestration}
 * （图运行摘要，设计 §8.3）。两者对旧构造点都是空态：19 参构造器默认
 * {@code orchestration = null}，因此本记录之前的所有装配点继续<b>原样编译</b>，声明式字段集只增不减。</p>
 *
 * @param orchestration 本次图运行的编排摘要；{@code null} 表示这次结果没有摘要（手工构造或未经过图链路）
 */
public record RoleAgentAnalysisResponse(
        Long runId,
        String agentType,
        String analysisType,
        String resultState,
        boolean degraded,
        String scopeLabel,
        LocalDateTime generatedAt,
        String summary,
        List<RoleAgentPriority> priorities,
        List<RoleAgentRecommendation> recommendations,
        List<String> actions,
        List<String> dataCaveats,
        List<AiSource> sources,
        List<AiAgentToolTrace> steps,
        RoleAgentSituation situation,
        RoleAgentPublicFacts facts,
        RoleAgentCoverage coverage,
        List<String> warnings,
        String delivery,
        AgentOrchestration orchestration,
        BusinessDashboardView dashboard
) {
    private static final int MAX_ACTIONS = 10;
    private static final int MAX_ALERTS = 10;

    /**
     * Compatibility constructor for the pre-dashboard 20-component signature: the business
     * dashboard view is an additive field (SPEC-04 FR-04-10 / AC-04-12), so every caller written
     * against the previous shape keeps compiling and behaving identically (dashboard defaults to null).
     */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> actions,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation,
            RoleAgentPublicFacts facts,
            RoleAgentCoverage coverage,
            List<String> warnings,
            String delivery,
            AgentOrchestration orchestration) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, actions, dataCaveats, sources, steps,
                situation, facts, coverage, warnings, delivery, orchestration, null);
    }

    /**
     * Compatibility constructor for the pre-orchestration 19-component signature: the sync
     * orchestration summary is an additive field (design §8.3), so every caller written against the
     * previous shape keeps compiling and behaving exactly as before (orchestration defaults to null).
     */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> actions,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation,
            RoleAgentPublicFacts facts,
            RoleAgentCoverage coverage,
            List<String> warnings,
            String delivery) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, actions, dataCaveats, sources, steps,
                situation, facts, coverage, warnings, delivery, null);
    }

    /**
     * Compatibility constructor for the pre-delivery 18-component signature: the graph runtime's
     * delivery field is an addition, and every caller that predates it keeps compiling and
     * behaving exactly as before (delivery defaults to an empty string).
     */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> actions,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation,
            RoleAgentPublicFacts facts,
            RoleAgentCoverage coverage,
            List<String> warnings) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, actions, dataCaveats, sources, steps,
                situation, facts, coverage, warnings, "", null);
    }
    /** Compatibility constructor for persisted/history callers that predate situation feedback. */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, null, dataCaveats, sources, steps, null,
                RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(), List.of());
    }

    /** Compatibility constructor for callers that already provide situation feedback. */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, null, dataCaveats, sources, steps, situation,
                RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(), List.of());
    }

    /** Compatibility constructor for callers that already provide the structured public sections. */
    public RoleAgentAnalysisResponse(
            Long runId,
            String agentType,
            String analysisType,
            String resultState,
            boolean degraded,
            String scopeLabel,
            LocalDateTime generatedAt,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> dataCaveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            RoleAgentSituation situation,
            RoleAgentPublicFacts facts,
            RoleAgentCoverage coverage,
            List<String> warnings) {
        this(runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, null, dataCaveats, sources, steps, situation,
                facts, coverage, warnings);
    }

    public RoleAgentAnalysisResponse {
        priorities = List.copyOf(priorities == null ? List.of() : priorities);
        recommendations = List.copyOf(recommendations == null ? List.of() : recommendations);
        actions = normalizeActions(actions, recommendations, situation);
        List<String> alerts = normalizeAlerts(agentType, dataCaveats, warnings);
        dataCaveats = alerts;
        sources = List.copyOf(sources == null ? List.of() : sources);
        steps = List.copyOf(steps == null ? List.of() : steps);
        facts = facts == null ? RoleAgentPublicFacts.empty() : facts;
        coverage = coverage == null ? RoleAgentCoverage.empty() : coverage;
        warnings = alerts;
        // 交付物原文<strong>不做</strong>长度截断与换行压平：它是完整 Markdown 报告，
        // 任何截断都会破坏 §10.1.1 的"超过 180 字且含换行的合法 delivery 保持原样"。
        delivery = delivery == null ? "" : delivery;
    }

    public RoleAgentAnalysisResponse withDashboard(BusinessDashboardView newDashboard) {
        if (newDashboard == null) {
            return this;
        }
        return new RoleAgentAnalysisResponse(
                runId, agentType, analysisType, resultState, degraded, scopeLabel, generatedAt,
                summary, priorities, recommendations, actions, dataCaveats, sources, steps,
                situation, facts, coverage, warnings, delivery, orchestration, newDashboard);
    }

    private static List<String> normalizeActions(
            List<String> explicitActions,
            List<RoleAgentRecommendation> recommendations,
            RoleAgentSituation situation) {
        LinkedHashSet<String> traceable = new LinkedHashSet<>();
        if (recommendations != null) {
            for (RoleAgentRecommendation recommendation : recommendations) {
                if (recommendation != null) {
                    addAction(traceable, recommendation.text());
                }
            }
        }
        if (situation != null && !"HEALTHY".equals(situation.status())) {
            for (String nextAction : situation.nextActions()) {
                addAction(traceable, nextAction);
            }
        }

        if (explicitActions == null) {
            return List.copyOf(traceable);
        }

        LinkedHashSet<String> actions = new LinkedHashSet<>();
        for (String action : explicitActions) {
            String normalized = normalizeAction(action);
            if (!normalized.isBlank() && traceable.contains(normalized)) {
                actions.add(normalized);
            }
            if (actions.size() == MAX_ACTIONS) {
                break;
            }
        }
        return List.copyOf(actions);
    }

    private static void addAction(Set<String> target, String action) {
        String normalized = normalizeAction(action);
        if (!normalized.isBlank() && target.size() < MAX_ACTIONS) {
            target.add(normalized);
        }
    }

    private static String normalizeAction(String value) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(value == null ? "" : value)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        int maxCodePoints = 256;
        return safe.codePointCount(0, safe.length()) <= maxCodePoints
                ? safe
                : safe.substring(0, safe.offsetByCodePoints(0, maxCodePoints));
    }

    private static List<String> normalizeAlerts(
            String agentType,
            List<String> dataCaveats,
            List<String> warnings) {
        LinkedHashSet<String> alerts = new LinkedHashSet<>();
        addAlerts(alerts, agentType, dataCaveats);
        addAlerts(alerts, agentType, warnings);
        return List.copyOf(alerts);
    }

    private static void addAlerts(
            Set<String> target,
            String agentType,
            List<String> values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            String normalized = normalizeAlert(agentType, value);
            if (!normalized.isBlank() && target.size() < MAX_ALERTS) {
                target.add(normalized);
            }
        }
    }

    private static String normalizeAlert(String agentType, String value) {
        String safe = normalizeAction(value);
        if (safe.isBlank()) {
            return "";
        }
        if (!RoleAgentType.ADMIN_GOVERNANCE.agentType().equals(agentType)) {
            return safe;
        }
        if (safe.matches("聚合事实超过安全上限，(?:已截取，)?仅保留前\\d+条(?:，省略类别：[^\\r\\n]+（共\\d+条）)?。")) {
            return safe;
        }
        return "管理员结果仅保留平台聚合事实，不含个人明细。";
    }
}
