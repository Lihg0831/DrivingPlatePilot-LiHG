package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;

import java.util.Objects;

/**
 * 共享降级策略（SPEC-06 FR-06-02 / FR-06-04 / §7 / AC-06-02 / AC-06-03）。
 *
 * <p>集中产出降级原因码、部分降级状态转换与显式 {@code DEGRADED} 交付物兜底，
 * 底层统一委托 {@link FailureClassifier} 与 {@link DegradedReasonCodeMapper}。</p>
 */
public final class DegradationPolicy {

    /** §10.1.6③ 的出口标签：交付物未通过事实约束。 */
    public static final String DELIVERY_FACT_CONSTRAINT = "DELIVERY_FACT_CONSTRAINT";

    /** §12.2 的出口标签：兼容格式化失败（交付物与事实保留）。 */
    public static final String FORMATTER_FAILURE = "FORMATTER_FAILURE";

    private static final String LINE_SEPARATOR = System.lineSeparator();

    private DegradationPolicy() {
    }

    public record DeliveryFallback(
            String reasonCode,
            String notice,
            String delivery) {
    }

    public static ClassifiedFailure classify(Throwable failure) {
        return FailureClassifier.classify(failure);
    }

    public static String degradedReasonCode(Throwable failure) {
        if (failure == null) {
            return "UNKNOWN";
        }
        ClassifiedFailure classified = FailureClassifier.classify(failure);
        String normalized = DegradedReasonCodeMapper.normalizeCode(classified.runErrorCode());
        if (normalized != null && !"AGENT_FAILURE".equals(normalized) && !"UNKNOWN".equals(normalized)) {
            return normalized;
        }
        String graphKind = DegradedReasonCodeMapper.normalizeCode(classified.graphKind());
        return graphKind == null || graphKind.isBlank() ? "UNKNOWN" : graphKind;
    }

    public static String degradedReasonCode(
            boolean degraded,
            boolean deliveryDegraded,
            String guardrailTripped,
            boolean partialFacts,
            boolean deliveredUsableContent) {
        if (!degraded) {
            return null;
        }
        if (deliveryDegraded) {
            return DELIVERY_FACT_CONSTRAINT;
        }
        if (guardrailTripped != null && !guardrailTripped.isBlank()) {
            return DegradedReasonCodeMapper.normalizeCode(guardrailTripped);
        }
        if (partialFacts) {
            return "PARTIAL_FACTS";
        }
        if (!deliveredUsableContent) {
            return "NO_DELIVERY";
        }
        return "UNKNOWN";
    }

    /**
     * 将“部分事实缺失”标记到角色兼容响应上。
     */
    public static RoleAgentAnalysisResponse markPartial(RoleAgentAnalysisResponse base) {
        Objects.requireNonNull(base, "base");
        String resultState = ("ANALYZED".equals(base.resultState()) || "NO_DATA".equals(base.resultState()))
                ? "PARTIAL"
                : base.resultState();
        return new RoleAgentAnalysisResponse(
                base.runId(), base.agentType(), base.analysisType(), resultState, true,
                base.scopeLabel(), base.generatedAt(), base.summary(), base.priorities(),
                base.recommendations(), base.actions(), base.dataCaveats(), base.sources(),
                base.steps(), base.situation(), base.facts(), base.coverage(), base.warnings(),
                base.delivery(), base.orchestration(), base.dashboard());
    }

    public static String deliveryFactConstraintNotice(RoleAgentNarrativeTemplates templates, String violation) {
        RoleAgentNarrativeTemplates effective = templates == null ? new RoleAgentNarrativeTemplates() : templates;
        String fallback = effective.deliveryFactConstraintFallback(violation);
        return AgentGraphResult.DEGRADE_LABEL + "本次运行提前结束（交付物事实约束）：" + fallback;
    }

    public static String formatterFailureNotice() {
        return AgentGraphResult.DEGRADE_LABEL + "本次运行提前结束（兼容格式化失败）：交付物保持不变。";
    }

    public static DeliveryFallback buildFactConstraintFallback(
            RoleAgentNarrativeTemplates templates,
            String violation,
            String produced) {
        String notice = deliveryFactConstraintNotice(templates, violation);
        return new DeliveryFallback(DELIVERY_FACT_CONSTRAINT, notice, prependNotice(notice, produced));
    }

    public static DeliveryFallback buildFormatterFailureFallback(String produced) {
        String notice = formatterFailureNotice();
        return new DeliveryFallback(FORMATTER_FAILURE, notice, prependNotice(notice, produced));
    }

    public static String prependNotice(String notice, String produced) {
        if (produced == null || produced.isBlank()) {
            return notice;
        }
        return notice + LINE_SEPARATOR + produced;
    }

    public static AgentGraphResult buildDegradedResult(
            AgentGraphResult run,
            AgentTrajectoryRecorder recorder,
            String delivery,
            String kind,
            String reason) {
        Objects.requireNonNull(run, "run");
        AgentOrchestration base = run.orchestration();
        String safeReason = RoleAgentSensitiveDataPolicy.redactModelText(reason == null ? "" : reason);
        AgentOrchestration orchestration = new AgentOrchestration(
                base.graphId(),
                base.roleCode(),
                base.turns(),
                base.llmCallCount(),
                base.promptTokens(),
                base.completionTokens(),
                base.totalTokens(),
                base.finalAuthor(),
                kind,
                true,
                safeReason);

        if (recorder != null) {
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE,
                    base.finalAuthor().isBlank() ? AgentGraphBuilder.FINALIZE_NODE : base.finalAuthor(),
                    recorder.graphModel(),
                    "",
                    delivery,
                    kind + ": " + safeReason);
        }
        return new AgentGraphResult(
                run.graphId(),
                AgentGraphResult.STATUS_DEGRADED,
                delivery,
                orchestration,
                recorder == null ? run.trajectory() : recorder.events());
    }
}
