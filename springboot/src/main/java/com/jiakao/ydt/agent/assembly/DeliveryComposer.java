package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 共享交付物组合器（SPEC-06 FR-06-02 / §7）。
 *
 * <p>按 §10.1.6 顺序串联 {@link ChapterSanitizer}、{@link RoleAgentNarrativeVerifier}、
 * {@link FinalAuthorRetryPolicy}、{@link DegradationPolicy} 与 {@link FactGate}，
 * 并负责把装配结果投影到兼容响应 DTO。</p>
 */
public final class DeliveryComposer {

    private static final int MAX_WARNING_FIELDS = 8;
    private static final int MAX_WARNING_FIELD_CODE_POINTS = 64;
    private static final int MAX_WARNING_CODE_POINTS = 256;

    private static final Map<String, String> NARRATIVE_FIELD_LABELS = Map.of(
            "summary", "结论摘要",
            "priorities", "优先事项",
            "recommendations", "建议",
            "actions", "下一步行动",
            "situation", "当前状态",
            "warnings", "提示");

    private final RoleAgentNarrativeVerifier verifier;
    private final AgentCompatibilityFormatter formatter;
    private final RoleAgentNarrativeTemplates templates;

    public DeliveryComposer(
            RoleAgentNarrativeVerifier verifier,
            AgentCompatibilityFormatter formatter,
            RoleAgentNarrativeTemplates templates) {
        this.verifier = verifier == null ? new RoleAgentNarrativeVerifier() : verifier;
        this.formatter = formatter;
        this.templates = templates == null ? new RoleAgentNarrativeTemplates() : templates;
    }

    public AgentGraphResultAssembler.Assembly compose(AgentGraphResultAssembler.AssemblyRequest request) {
        Objects.requireNonNull(request, "request");
        AgentGraphResult run = request.run();
        RoleAgentFactBundle facts = request.trustedRoleData();
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge = request.knowledgeEvidence();

        String produced = ChapterSanitizer.cleanDelivery(run.delivery());
        if (run.degraded()) {
            return new AgentGraphResultAssembler.Assembly(
                    withDelivery(request, produced, run.status(), run.orchestration()),
                    AgentCompatibilityFormatter.Narrative.empty(), false, "");
        }

        String violation = verifier.deliveryViolation(
                produced, facts, knowledge, request.analysisPeriodDays());
        if (violation.isEmpty() && ChapterSanitizer.isFencedBareList(produced)) {
            violation = ChapterSanitizer.NOT_A_REPORT_REASON;
        }
        if (violation.isEmpty() && !ChapterSanitizer.isCompleteReportFor(run, produced)) {
            violation = ChapterSanitizer.NOT_A_COMPLETE_REPORT_REASON;
        }

        boolean retried = false;
        if (!violation.isEmpty() && request.finalAuthorRetry() != null) {
            retried = true;
            String firstViolation = violation;
            String factDigest = FinalAuthorRetryPolicy.factDigestBlock(
                    verifier.deliveryVocabulary(facts, knowledge));
            String retryDelivery = ChapterSanitizer.cleanDelivery(
                    FinalAuthorRetryPolicy.retryOnce(
                            request.finalAuthorRetry(), firstViolation, produced, factDigest));
            if (FinalAuthorRetryPolicy.isAcceptableRetry(
                    verifier, retryDelivery, produced, facts, knowledge,
                    request.analysisPeriodDays(), ChapterSanitizer.isStudentGraph(run.graphId()))) {
                AgentGraphResult accepted = withDelivery(
                        request, retryDelivery, run.status(), run.orchestration());
                AgentCompatibilityFormatter.Narrative retryNarrative = format(request, retryDelivery);
                if (retryNarrative.failed()) {
                    return formatterFailure(request, retryDelivery, retryNarrative, true);
                }
                return new AgentGraphResultAssembler.Assembly(accepted, retryNarrative, true, "");
            }
            String retryViolation = retryDelivery.isBlank() || ChapterSanitizer.isMetaRequest(retryDelivery)
                    ? ""
                    : verifier.deliveryViolation(retryDelivery, facts, knowledge, request.analysisPeriodDays());
            if (FinalAuthorRetryPolicy.joinsDelivery(produced, retryDelivery, retryViolation)) {
                produced = FinalAuthorRetryPolicy.joinProduced(produced, retryDelivery);
                String joinedViolation = verifier.deliveryViolation(
                        produced, facts, knowledge, request.analysisPeriodDays());
                violation = joinedViolation.isBlank() ? retryViolation : joinedViolation;
            } else {
                violation = firstViolation;
            }
        }

        if (!violation.isEmpty()) {
            return deliveryFactConstraint(request, violation, produced, retried);
        }
        if (run.degraded() || !run.orchestration().guardrailTripped().isEmpty()) {
            return new AgentGraphResultAssembler.Assembly(
                    withDelivery(request, produced, run.status(), run.orchestration()),
                    AgentCompatibilityFormatter.Narrative.empty(), retried, "");
        }
        AgentCompatibilityFormatter.Narrative narrative = format(request, produced);
        if (narrative.failed()) {
            return formatterFailure(request, produced, narrative, retried);
        }
        return new AgentGraphResultAssembler.Assembly(
                withDelivery(request, produced, run.status(), run.orchestration()),
                narrative, retried, "");
    }

    public RoleAgentAnalysisResponse attachDelivery(
            RoleAgentAnalysisResponse serverFacts,
            AgentGraphResultAssembler.Assembly assembly) {
        Objects.requireNonNull(serverFacts, "serverFacts");
        Objects.requireNonNull(assembly, "assembly");
        AgentCompatibilityFormatter.Narrative narrative = assembly.narrative();
        boolean degraded = !assembly.run().deliveredUsableContent();

        String summary = narrative.summary().isBlank() ? serverFacts.summary() : narrative.summary();
        List<RoleAgentPriority> priorities = narrative.priorities().isEmpty()
                ? serverFacts.priorities() : narrative.priorities();
        List<RoleAgentRecommendation> recommendations = narrative.recommendations().isEmpty()
                ? serverFacts.recommendations() : narrative.recommendations();
        List<String> actions = narrative.actions().isEmpty() ? null : narrative.actions();
        RoleAgentSituation situation = narrative.situation() == null
                ? serverFacts.situation() : narrative.situation();
        List<String> warnings = mergeWarnings(serverFacts.warnings(), narrative.degradedFields());

        String resultState = degraded
                && ("ANALYZED".equals(serverFacts.resultState())
                || "NO_DATA".equals(serverFacts.resultState()))
                ? "PARTIAL" : serverFacts.resultState();

        return new RoleAgentAnalysisResponse(
                serverFacts.runId(),
                serverFacts.agentType(),
                serverFacts.analysisType(),
                resultState,
                serverFacts.degraded() || degraded,
                serverFacts.scopeLabel(),
                serverFacts.generatedAt(),
                summary,
                priorities,
                recommendations,
                actions,
                serverFacts.dataCaveats(),
                serverFacts.sources(),
                serverFacts.steps(),
                situation,
                serverFacts.facts(),
                serverFacts.coverage(),
                warnings,
                assembly.run().delivery(),
                assembly.run().orchestration(),
                serverFacts.dashboard());
    }

    public DrivingAgentResponse attachDelivery(
            DrivingAgentResponse serverFacts,
            AgentGraphResultAssembler.Assembly assembly) {
        Objects.requireNonNull(serverFacts, "serverFacts");
        Objects.requireNonNull(assembly, "assembly");
        String summary = assembly.narrative().summary();
        String advice = summary.isBlank() ? serverFacts.getAdvice() : summary;
        return serverFacts.attachDelivery(assembly.run().delivery(), advice,
                !assembly.run().deliveredUsableContent());
    }

    private AgentGraphResultAssembler.Assembly deliveryFactConstraint(
            AgentGraphResultAssembler.AssemblyRequest request,
            String violation,
            String produced,
            boolean retried) {
        DegradationPolicy.DeliveryFallback fallback = DegradationPolicy.buildFactConstraintFallback(
                templates, violation, produced);
        AgentGraphResult degraded = DegradationPolicy.buildDegradedResult(
                request.run(), request.recorder(), fallback.delivery(),
                DegradationPolicy.DELIVERY_FACT_CONSTRAINT, violation);
        return new AgentGraphResultAssembler.Assembly(
                degraded, AgentCompatibilityFormatter.Narrative.empty(), retried, violation);
    }

    private AgentGraphResultAssembler.Assembly formatterFailure(
            AgentGraphResultAssembler.AssemblyRequest request,
            String delivery,
            AgentCompatibilityFormatter.Narrative narrative,
            boolean retried) {
        DegradationPolicy.DeliveryFallback fallback = DegradationPolicy.buildFormatterFailureFallback(delivery);
        AgentGraphResult degraded = DegradationPolicy.buildDegradedResult(
                request.run(), request.recorder(), fallback.delivery(),
                DegradationPolicy.FORMATTER_FAILURE, narrative.failureReason());
        return new AgentGraphResultAssembler.Assembly(degraded, narrative, retried, "");
    }

    private AgentCompatibilityFormatter.Narrative format(
            AgentGraphResultAssembler.AssemblyRequest request,
            String delivery) {
        if (formatter == null) {
            return AgentCompatibilityFormatter.Narrative.empty();
        }
        return formatter.format(new AgentCompatibilityFormatter.FormatterInput(
                request.run().graphId(),
                request.run().orchestration().roleCode(),
                request.analysisType(),
                delivery,
                request.trustedRoleData(),
                FactGate.coverage(request.trustedRoleData()),
                request.sources(),
                request.trajectorySummary()));
    }

    private static AgentGraphResult withDelivery(
            AgentGraphResultAssembler.AssemblyRequest request,
            String delivery,
            String status,
            AgentOrchestration orchestration) {
        return new AgentGraphResult(request.run().graphId(), status, delivery, orchestration,
                request.recorder().events());
    }

    private static List<String> mergeWarnings(List<String> warnings, Set<String> degradedFields) {
        List<String> merged = new ArrayList<>(warnings == null ? List.of() : warnings);
        if (degradedFields != null && !degradedFields.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (String field : degradedFields) {
                String safe = safeFieldName(field);
                if (!safe.isBlank()) {
                    names.add(safe);
                }
                if (names.size() >= MAX_WARNING_FIELDS) {
                    break;
                }
            }
            if (!names.isEmpty()) {
                String notice = bound("兼容格式化字段未通过事实校验：" + String.join("、", names),
                        MAX_WARNING_CODE_POINTS);
                if (!merged.contains(notice)) {
                    merged.add(notice);
                }
            }
        }
        return List.copyOf(merged);
    }

    private static String safeFieldName(String field) {
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(field == null ? "" : field)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        String labelled = NARRATIVE_FIELD_LABELS.get(redacted);
        return bound(labelled != null ? labelled : ChapterSanitizer.readableIdentifiers(redacted),
                MAX_WARNING_FIELD_CODE_POINTS);
    }

    private static String bound(String value, int maxCodePoints) {
        String text = value == null ? "" : value;
        return text.codePointCount(0, text.length()) <= maxCodePoints
                ? text
                : text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }
}
