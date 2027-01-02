package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.assembly.DegradationPolicy;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedPromptFactory;
import com.jiakao.ydt.agent.graph.l2.grounded.InsightSafetyGate;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared L2 author invocation, transient/section retry, fact-grounded safety gate, SSE progress publishing,
 * and common v1 role pipeline execution support.
 */
@Slf4j
public final class L2AuthorInvocationSupport {

    private static final String LEGACY_NO_JSON_LINE = "不要输出 JSON，直接用 Markdown 输出。";
    private static final long MIN_TRANSIENT_RETRY_BUDGET_MS = 5_000L;

    private final AiAgentProperties properties;
    private final DeterministicFactCollector deterministicFactCollector;
    private final ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode;
    private final ToolResultProjector toolResultProjector;
    private final StructuredAuthorRenderer structuredAuthorRenderer;
    private final BusinessDashboardAssembler businessDashboardAssembler;
    private final RoleAgentResultAssembler roleResultAssembler;
    private final RagContextAssembler ragContextAssembler;
    private final RagSearchService ragSearchService;
    private final RoleAgentNarrativeVerifier verifier;
    private final RoleAgentNarrativeTemplates templates;
    private final AgentRunEventHub eventHub;
    private final FactGroundedPromptFactory factGroundedPromptFactory;
    private final InsightSafetyGate insightSafetyGate;
    private final StablePrefixPromptBuilder promptBuilder = new StablePrefixPromptBuilder();
    private volatile FinopsBudgetGuard finopsBudgetGuard;

    public L2AuthorInvocationSupport(
            AiAgentProperties properties,
            DeterministicFactCollector deterministicFactCollector,
            ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode,
            ToolResultProjector toolResultProjector,
            StructuredAuthorRenderer structuredAuthorRenderer,
            BusinessDashboardAssembler businessDashboardAssembler,
            RoleAgentResultAssembler roleResultAssembler,
            RagContextAssembler ragContextAssembler,
            RagSearchService ragSearchService,
            RoleAgentNarrativeVerifier verifier,
            RoleAgentNarrativeTemplates templates,
            AgentRunEventHub eventHub,
            FactGroundedPromptFactory factGroundedPromptFactory,
            InsightSafetyGate insightSafetyGate) {
        this.properties = properties;
        this.deterministicFactCollector = deterministicFactCollector;
        this.conditionalKnowledgeSearchNode = conditionalKnowledgeSearchNode;
        this.toolResultProjector = toolResultProjector;
        this.structuredAuthorRenderer = structuredAuthorRenderer;
        this.businessDashboardAssembler = businessDashboardAssembler;
        this.roleResultAssembler = roleResultAssembler;
        this.ragContextAssembler = ragContextAssembler;
        this.ragSearchService = ragSearchService;
        this.verifier = verifier;
        this.templates = templates;
        this.eventHub = eventHub;
        this.factGroundedPromptFactory = factGroundedPromptFactory;
        this.insightSafetyGate = insightSafetyGate;
    }

    public record AuthorOutcome(
            AgentGraphResult graphResult,
            AgentGraphResultAssembler.Assembly assembly,
            String delivery,
            String headline,
            List<String> plainActions,
            boolean degraded,
            String guardrailTripped,
            String degradedReason) {
    }

    public void setFinopsBudgetGuard(FinopsBudgetGuard finopsBudgetGuard) {
        this.finopsBudgetGuard = finopsBudgetGuard;
    }

    public AiAgentProperties properties() {
        return properties;
    }

    public DeterministicFactCollector deterministicFactCollector() {
        return deterministicFactCollector;
    }

    public ConditionalKnowledgeSearchNode conditionalKnowledgeSearchNode() {
        return conditionalKnowledgeSearchNode;
    }

    public ToolResultProjector toolResultProjector() {
        return toolResultProjector;
    }

    public BusinessDashboardAssembler businessDashboardAssembler() {
        return businessDashboardAssembler;
    }

    public RoleAgentResultAssembler roleResultAssembler() {
        return roleResultAssembler;
    }

    public RagContextAssembler ragContextAssembler() {
        return ragContextAssembler;
    }

    public RagSearchService ragSearchService() {
        return ragSearchService;
    }

    public FactGroundedPromptFactory factGroundedPromptFactory() {
        return factGroundedPromptFactory;
    }

    public StablePrefixPromptBuilder promptBuilder() {
        return promptBuilder;
    }

    public boolean isStructuredAuthorEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null || graph.isStructuredAuthorEnabled();
    }

    public boolean isFactGroundedEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph != null && graph.isFactGroundedInsightsEnabled();
    }

    public boolean isAdminV2Enabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph != null && graph.isAdminV2Enabled();
    }

    public static AgentGraphDefinition.Expert finalAuthorOf(AgentGraphDefinition definition) {
        return definition.experts().stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("图 " + definition.graphId() + " 缺少 final author"));
    }

    public static AgentGraphRunContext authorRunContextFor(
            AgentGraphDefinition definition,
            String finalAuthorName,
            Duration remaining) {
        long remainingMillis = remaining == null ? 0L : remaining.toMillis();
        if (remainingMillis <= 0L || finalAuthorName == null || finalAuthorName.isBlank()) {
            return AgentGraphRunContext.of(remaining);
        }
        long configuredReserve = definition == null || definition.guardrails() == null
                ? 0L
                : definition.guardrails().effectiveFinalAuthorReserveMillis(remainingMillis);
        long l2Preferred = Math.min(60_000L, Math.round(remainingMillis * 0.6d));
        long reserveMillis = Math.max(configuredReserve, l2Preferred);
        if (reserveMillis >= remainingMillis) {
            reserveMillis = Math.max(0L, remainingMillis - 1L);
        }
        if (reserveMillis <= 0L) {
            return AgentGraphRunContext.of(remaining);
        }
        return AgentGraphRunContext.withFinalAuthorReserve(
                remaining, finalAuthorName, Duration.ofMillis(reserveMillis));
    }

    public DeterministicFactSnapshot.RoleFactsSnapshot collectRoleFactsSnapshot(
            RoleL2ExecutionStrategy.RoleExecutionContext ctx, int periodDays) {
        String roleCode = ctx.definition().roleCode();
        publishStage(ctx.runId(), roleCode, ctx.definition().graphId(),
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        Duration remainingBeforeFacts = AgentGraphExecutionService.remainingFor(System.nanoTime(), ctx.deadlineNanos());
        return ctx.roleToolRegistry() != null
                ? deterministicFactCollector.collectRoleFacts(
                        ctx.analysisType(), ctx.roleScope(), periodDays, ctx.factCutoffAt(),
                        ctx.roleToolRegistry(), ctx.recorder(), remainingBeforeFacts.toMillis())
                : deterministicFactCollector.collectRoleFacts(
                        ctx.analysisType(), ctx.roleScope(), periodDays, ctx.factCutoffAt(),
                        ctx.fallbackFactCollector(), ctx.recorder(), remainingBeforeFacts.toMillis());
    }

    public L2GraphExecutionPipeline.L2Outcome buildRoleNoDataOutcome(
            RoleL2ExecutionStrategy.RoleExecutionContext ctx, RoleAgentFactBundle bundle,
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot) {
        RoleAgentAnalysisResponse baseline = roleResultAssembler.assemble(
                ctx.runId(), ctx.roleScope(), ctx.analysisType(), bundle, snapshot.steps());
        BusinessDashboardView dashboard = businessDashboardAssembler.assembleRole(
                ctx.roleScope().agentType(), ctx.analysisType(), bundle, baseline, "", List.of());
        RoleAgentAnalysisResponse response = baseline.withDashboard(dashboard);
        return new L2GraphExecutionPipeline.L2Outcome(null, null, bundle, null, response,
                response.degraded() ? "PARTIAL_FACTS" : null);
    }

    public L2GraphExecutionPipeline.L2Outcome executeRoleV1AfterFacts(
            RoleL2ExecutionStrategy.RoleExecutionContext ctx,
            int periodDays,
            String focus,
            AgentGraphDefinition.Expert finalAuthor,
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot,
            RoleAgentFactBundle bundle,
            RoleAgentAnalysisResponse baseline,
            Set<String> roleDataNumbers,
            Set<String> roleMetaNumbers) {
        String roleCode = ctx.definition().roleCode();
        publishDashboardPreview(ctx.runId(), roleCode, ctx.definition().graphId(),
                businessDashboardAssembler.assembleRole(
                        ctx.roleScope().agentType(), ctx.analysisType(), bundle, baseline, "", List.of()));

        if (ctx.analysisType().roleAgentType() == RoleAgentType.COACH_TEACHING
                && (ctx.analysisType().usesKnowledge()
                || L2GraphExecutionPipeline.containsDrivingKnowledgeKeyword(focus))) {
            publishStage(ctx.runId(), roleCode, ctx.definition().graphId(),
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
        }
        ConditionalKnowledgeSearchNode.Result ragResult = conditionalKnowledgeSearchNode.evaluateForRole(
                ctx.analysisType(), focus, bundle, AgentGraphExecutionService.DEFAULT_TOP_K,
                ragSearchService, ragContextAssembler, ctx.recorder());
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence = ragResult.snippets().isEmpty()
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                : new RoleAgentNarrativeVerifier.KnowledgeEvidence(ragResult.snippets());

        ToolResultProjector.DistilledFacts distilled = toolResultProjector.projectRoleFacts(roleCode, bundle, ragResult);

        boolean structuredMode = isStructuredAuthorEnabled()
                && StructuredAuthorContract.isSupportedGraph(ctx.definition().graphId());
        StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildAuthorPrompt(
                ctx.definition().graphId(), finalAuthor, structuredMode,
                ctx.contractVersion(), ctx.sharedWritingContract(),
                focus, "本次分析范围内", ctx.factCutoffAt(), ctx.roleScope().scopeLabel(),
                distilled, ragResult);

        AuthorOutcome authorOutcome = invokeAuthorWithPrompt(
                ctx.runId(), ctx.definition(), finalAuthor, roleCode, structuredMode,
                StructuredAuthorContract.CONTRACT_V1, stablePrompt,
                bundle, knowledgeEvidence, periodDays,
                roleDataNumbers, roleMetaNumbers,
                () -> L2FallbackTextCatalog.roleFallbackMarkdown(
                        ctx.definition().graphId(), ctx.analysisType(), bundle, templates),
                ctx.runModel(), ctx.recorder(), ctx.deadlineNanos());

        boolean anyDegraded = snapshot.degraded() || authorOutcome.degraded();

        BusinessDashboardView dashboard = businessDashboardAssembler.assembleRole(
                ctx.roleScope().agentType(), ctx.analysisType(), bundle, baseline,
                authorOutcome.headline(), authorOutcome.plainActions());

        String summary = !authorOutcome.headline().isBlank() ? authorOutcome.headline() : baseline.summary();
        String resultState = anyDegraded && "ANALYZED".equals(baseline.resultState())
                ? "PARTIAL" : baseline.resultState();
        List<String> caveats = mergeCaveats(baseline.dataCaveats(), snapshot.degraded());

        RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                baseline.runId(),
                baseline.agentType(),
                baseline.analysisType(),
                resultState,
                baseline.degraded() || anyDegraded,
                baseline.scopeLabel(),
                baseline.generatedAt(),
                summary,
                baseline.priorities(),
                baseline.recommendations(),
                null,
                caveats,
                ragResult.sources().isEmpty() ? baseline.sources() : ragResult.sources(),
                baseline.steps(),
                baseline.situation(),
                baseline.facts(),
                baseline.coverage(),
                baseline.warnings(),
                authorOutcome.delivery(),
                authorOutcome.graphResult().orchestration(),
                dashboard);

        String reasonCode = resolveReasonCode(anyDegraded, authorOutcome, snapshot.degraded(), false);
        return new L2GraphExecutionPipeline.L2Outcome(
                authorOutcome.graphResult(), authorOutcome.assembly(), bundle, null, response, reasonCode);
    }

    public AuthorOutcome invokeAuthor(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            String focusOrGoal,
            String periodDescription,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            String contractVersion,
            List<String> sharedWritingContract,
            Supplier<String> fallbackMarkdownSupplier,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        boolean structuredMode = isStructuredAuthorEnabled()
                && StructuredAuthorContract.isSupportedGraph(definition.graphId());
        StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt = buildAuthorPrompt(
                definition.graphId(), finalAuthor, structuredMode,
                contractVersion, sharedWritingContract,
                focusOrGoal, periodDescription, factCutoffAt, scopeNote,
                distilled, ragResult);
        return invokeAuthorWithPrompt(
                runId, definition, finalAuthor, roleCode, structuredMode,
                StructuredAuthorContract.CONTRACT_V1, stablePrompt,
                factBundle, knowledgeEvidence, periodDays,
                Set.of(), Set.of(),
                fallbackMarkdownSupplier, runModel, recorder, deadlineNanos);
    }

    public AuthorOutcome invokeAuthorWithPrompt(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            boolean structuredMode,
            String authorContractVersion,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers,
            Supplier<String> fallbackMarkdownSupplier,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        recorder.useRunContext(authorRunContextFor(definition, finalAuthor.name(), remaining));
        recorder.beginTurn(1);
        recorder.useOutputKey(finalAuthor.outputKey());

        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(definition, recorder);
        AgentModelCallScope authorScope = new AgentModelCallScope(
                definition.graphId(), roleCode, finalAuthor.name(),
                AgentTrajectoryEvent.MODEL, recorder, guardrail);

        String rawDraft = "";
        String failureKind = "";
        String failureReason = "";

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.forRoleAgent(roleCode),
                    roleCode,
                    null,
                    null,
                    runId,
                    runModel.getProvider().name(),
                    runModel.getModelName(),
                    "COACH".equalsIgnoreCase(roleCode) || "SCHOOL".equalsIgnoreCase(roleCode) || "ADMIN".equalsIgnoreCase(roleCode)
                            ? "FLAGSHIP" : "STANDARD");
            if (budget.blocked()) {
                failureKind = "FINOPS_BUDGET_EXCEEDED";
                failureReason = budget.fallbackMessage();
            }
        }

        AgentTrajectoryRecorder.SpanHandle authorSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, finalAuthor.name(), "",
                structuredMode ? "L2 结构化作者合成" : "L2 作者合成");
        publishAuthorStarted(runId, roleCode, definition.graphId(), finalAuthor.name());
        String authorSpanStatus = failureKind.isEmpty()
                ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_SKIPPED;
        String authorSpanErr = failureKind.isEmpty() ? "" : failureKind;
        boolean retried = false;
        if (failureKind.isEmpty()) {
            try {
                ChatResponse firstResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                recorder.markFirstFeedbackIfUnset();
                rawDraft = extractText(firstResp);
                if (rawDraft.isBlank() && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    ChatResponse retryBlankResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                    rawDraft = extractText(retryBlankResp);
                }
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                if (isTransientProviderFailure(classified) && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    log.warn("l2_author_first_call_transient_retry graphId={} category={} errorType={}",
                            definition.graphId(), classified.category(), ex.getClass().getSimpleName());
                    try {
                        ChatResponse retryResp = runModel.call(stablePrompt.toSpringPrompt(), authorScope);
                        recorder.markFirstFeedbackIfUnset();
                        rawDraft = extractText(retryResp);
                    } catch (RuntimeException retryEx) {
                        ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = retryClassified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(retryClassified);
                        failureReason = resolveL2FailureReason(retryClassified);
                        log.warn("l2_author_transient_retry_failed graphId={} errorType={}",
                                definition.graphId(), retryEx.getClass().getSimpleName());
                    }
                } else {
                    authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                    authorSpanErr = classified.spanErrorCategory();
                    failureKind = resolveL2FailureKind(classified);
                    failureReason = resolveL2FailureReason(classified);
                    log.warn("l2_author_first_call_failed graphId={} errorType={}",
                            definition.graphId(), ex.getClass().getSimpleName());
                }
            } finally {
                recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "L2 作者首次合成");
            }
        } else {
            recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "FinOps 预算熔断跳过模型调用");
        }

        StructuredAuthorRenderer.RenderResult renderResult = null;
        String violation = "";
        String verifySpanSummary = "L2 校验通过";

        if (failureKind.isEmpty()) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_VERIFYING, finalAuthor.name(), null);
            AgentTrajectoryRecorder.SpanHandle verifySpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor.name(), "", "L2 事实门禁与渲染校验");
            try {
                if (structuredMode) {
                    StructuredAuthorRenderer.PerSectionRenderResult firstPass =
                            structuredAuthorRenderer.renderAndVerifyPerSection(
                                    definition.graphId(), authorContractVersion, rawDraft,
                                    factBundle, knowledgeEvidence, periodDays,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                    Map<String, String> mergedValid = new LinkedHashMap<>(firstPass.validSections());
                    Map<String, String> remainingFailures = new LinkedHashMap<>(firstPass.failedViolations());
                    String safeHeadline = firstPass.headline();
                    List<String> safePlainActions = firstPass.plainActions();
                    String structuralErr = firstPass.structuralError();

                    if (firstPass.allValid()) {
                        renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                definition.graphId(), authorContractVersion, mergedValid,
                                safeHeadline, safePlainActions);
                        if (!renderResult.valid()) {
                            violation = renderResult.violationReason();
                        }
                    }

                    if (renderResult == null || !renderResult.valid()) {
                        retried = true;
                        if (firstPass.structuralOk() && !mergedValid.isEmpty() && !remainingFailures.isEmpty()) {
                            String partialRetryRaw = retryFailedSectionsOnce(
                                    runModel, authorScope, stablePrompt,
                                    definition.graphId(), authorContractVersion,
                                    remainingFailures, factBundle, knowledgeEvidence,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                            Map<String, String> repaired = structuredAuthorRenderer.verifyPartialRetrySections(
                                    definition.graphId(), authorContractVersion, partialRetryRaw,
                                    remainingFailures.keySet(), factBundle, knowledgeEvidence,
                                    periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                            repaired.forEach((k, v) -> {
                                mergedValid.put(k, v);
                                remainingFailures.remove(k);
                            });
                        } else {
                            String firstViolation = !violation.isBlank()
                                    ? violation
                                    : (!structuralErr.isBlank()
                                    ? structuralErr
                                    : String.join("; ", remainingFailures.values()));
                            String retryRaw = retryAuthorOnce(
                                    runModel, authorScope, stablePrompt, firstViolation, rawDraft,
                                    factBundle, knowledgeEvidence, true, planBudgetNumbers);
                            if (!retryRaw.isBlank()) {
                                StructuredAuthorRenderer.PerSectionRenderResult retryPass =
                                        structuredAuthorRenderer.renderAndVerifyPerSection(
                                                definition.graphId(), authorContractVersion, retryRaw,
                                                factBundle, knowledgeEvidence, periodDays,
                                                diagnosticTimingNumbers, planBudgetNumbers);
                                if (retryPass.structuralOk()) {
                                    mergedValid.clear();
                                    mergedValid.putAll(retryPass.validSections());
                                    remainingFailures.clear();
                                    remainingFailures.putAll(retryPass.failedViolations());
                                    safeHeadline = retryPass.headline();
                                    safePlainActions = retryPass.plainActions();
                                    structuralErr = "";
                                } else {
                                    structuralErr = retryPass.structuralError();
                                }
                            }
                        }

                        List<StructuredAuthorContract.SectionSpec> contract =
                                StructuredAuthorContract.sectionsFor(definition.graphId(), authorContractVersion);
                        List<String> missingKeys = new ArrayList<>();
                        for (StructuredAuthorContract.SectionSpec spec : contract) {
                            if (!mergedValid.containsKey(spec.key())) {
                                missingKeys.add(spec.key());
                            }
                        }

                        if (missingKeys.isEmpty()) {
                            renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                    definition.graphId(), authorContractVersion, mergedValid,
                                    safeHeadline, safePlainActions);
                            violation = renderResult.valid() ? "" : renderResult.violationReason();
                        } else if (!mergedValid.isEmpty()
                                && missingKeys.size() <= contract.size() / 2) {
                            Map<String, String> fallbackSections = splitMarkdownIntoSections(
                                    definition.graphId(), authorContractVersion, fallbackMarkdownSupplier.get());
                            boolean allPatched = true;
                            for (String missingKey : missingKeys) {
                                String fallbackSec = fallbackSections.get(missingKey);
                                if (fallbackSec == null || fallbackSec.isBlank()) {
                                    allPatched = false;
                                    break;
                                }
                                mergedValid.put(missingKey, fallbackSec);
                            }
                            if (allPatched) {
                                renderResult = structuredAuthorRenderer.assembleVerifiedSections(
                                        definition.graphId(), authorContractVersion, mergedValid,
                                        safeHeadline, safePlainActions);
                                if (renderResult.valid()) {
                                    violation = "";
                                    verifySpanSummary = "L2 校验通过（section_patched="
                                            + String.join(",", missingKeys) + "）";
                                } else {
                                    violation = renderResult.violationReason();
                                }
                            } else {
                                violation = !structuralErr.isBlank()
                                        ? structuralErr
                                        : String.join("; ", remainingFailures.values());
                                renderResult = StructuredAuthorRenderer.RenderResult.failed(violation);
                            }
                        } else {
                            violation = !structuralErr.isBlank()
                                    ? structuralErr
                                    : (!remainingFailures.isEmpty()
                                    ? String.join("; ", remainingFailures.values())
                                    : "结构化交付物校验未通过");
                            renderResult = StructuredAuthorRenderer.RenderResult.failed(violation);
                        }
                    }
                } else {
                    renderResult = verifyOutput(false, definition.graphId(), authorContractVersion, rawDraft,
                            factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                    if (!renderResult.valid()) {
                        violation = renderResult.violationReason();
                        retried = true;
                        String retryRaw = retryAuthorOnce(
                                runModel, authorScope, stablePrompt, violation, rawDraft,
                                factBundle, knowledgeEvidence, false, planBudgetNumbers);
                        if (!retryRaw.isBlank()) {
                            StructuredAuthorRenderer.RenderResult retryResult = verifyOutput(
                                    false, definition.graphId(), authorContractVersion, retryRaw,
                                    factBundle, knowledgeEvidence, periodDays,
                                    diagnosticTimingNumbers, planBudgetNumbers);
                            if (retryResult.valid()) {
                                renderResult = retryResult;
                                violation = "";
                            } else {
                                violation = retryResult.violationReason();
                            }
                        }
                    }
                }
                recorder.endSpan(verifySpan,
                        violation.isEmpty() ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_FAILED,
                        violation.isEmpty() ? "" : "VALIDATION",
                        violation.isEmpty() ? verifySpanSummary : "L2 校验未通过，触发降级");
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED,
                        classified.spanErrorCategory(), "L2 校验异常");
                failureKind = resolveL2FailureKind(classified);
                failureReason = resolveL2FailureReason(classified);
            }
        }

        boolean degraded = !failureKind.isEmpty() || renderResult == null || !renderResult.valid();
        String finalDelivery;
        String headline = "";
        List<String> plainActions = List.of();
        String guardrailTripped = "";
        String degradedReason = "";
        String factConstraint = "";

        if (!degraded) {
            finalDelivery = renderResult.markdown();
            headline = renderResult.headline();
            plainActions = renderResult.plainActions();
            AgentModelCallScope finalizeScope = new AgentModelCallScope(
                    definition.graphId(), roleCode, finalAuthor.name(),
                    AgentTrajectoryEvent.FINALIZE, recorder, guardrail);
            runModel.recordFinalize(finalizeScope, finalDelivery);
        } else {
            if (!failureKind.isEmpty()) {
                guardrailTripped = failureKind;
                degradedReason = failureReason;
            } else {
                guardrailTripped = AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT;
                factConstraint = violation.isBlank() ? "结构化交付物校验未通过" : violation;
                degradedReason = templates.deliveryFactConstraintFallback(factConstraint);
            }
            String fallbackBody = fallbackMarkdownSupplier.get();
            finalDelivery = AgentGraphResult.DEGRADE_LABEL + degradedReason + "\n\n" + fallbackBody;
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE, finalAuthor.name(), runModel.getModelName(),
                    "", finalDelivery, guardrailTripped);
        }

        long promptTokens = recorder.providerPromptTokens();
        long completionTokens = recorder.providerCompletionTokens();
        long totalTokens = promptTokens + completionTokens + recorder.estimatedTokens();

        AgentOrchestration orchestration = new AgentOrchestration(
                definition.graphId(),
                roleCode,
                1,
                recorder.llmCallCount(),
                promptTokens,
                completionTokens,
                totalTokens,
                finalAuthor.name(),
                guardrailTripped,
                degraded,
                degradedReason);

        AgentGraphResult graphResult = new AgentGraphResult(
                definition.graphId(),
                degraded ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                finalDelivery,
                orchestration,
                recorder.events());

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                graphResult, AgentCompatibilityFormatter.Narrative.empty(), retried, factConstraint);

        return new AuthorOutcome(
                graphResult, assembly, finalDelivery, headline, plainActions,
                degraded, guardrailTripped, degradedReason);
    }

    public AuthorOutcome invokeFactGroundedAuthor(
            long runId,
            AgentGraphDefinition definition,
            AgentGraphDefinition.Expert finalAuthor,
            String roleCode,
            FactCatalog catalog,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            Function<InsightSafetyGate.SanitizedInsights, String> reportComposerFn,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        recorder.useRunContext(authorRunContextFor(definition, finalAuthor.name(), remaining));
        recorder.beginTurn(1);
        recorder.useOutputKey(finalAuthor.outputKey());

        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(definition, recorder);
        AgentModelCallScope authorScope = new AgentModelCallScope(
                definition.graphId(), roleCode, finalAuthor.name(),
                AgentTrajectoryEvent.MODEL, recorder, guardrail);

        List<Message> baseMessages = List.of(
                new SystemMessage(stablePrompt.staticSystemPrefix()),
                new UserMessage(stablePrompt.dynamicUserSuffix()));
        ChatOptions structuredOptions = FactGroundedAuthorOptions.buildStructuredOptions(
                runModel.getProvider(), runModel.getModelName(), runModel.isDashScopeCompatibleEndpoint());
        ChatOptions plainOptions = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                runModel.getProvider(), runModel.getModelName());

        String rawDraft = "";
        String failureKind = "";
        String failureReason = "";
        boolean retried = false;
        boolean usedPlainOptions = false;

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.forRoleAgent(roleCode),
                    roleCode,
                    null,
                    null,
                    runId,
                    runModel.getProvider().name(),
                    runModel.getModelName(),
                    "COACH".equalsIgnoreCase(roleCode) || "SCHOOL".equalsIgnoreCase(roleCode) || "ADMIN".equalsIgnoreCase(roleCode)
                            ? "FLAGSHIP" : "STANDARD");
            if (budget.blocked()) {
                failureKind = "FINOPS_BUDGET_EXCEEDED";
                failureReason = budget.fallbackMessage();
            }
        }

        AgentTrajectoryRecorder.SpanHandle authorSpan = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, finalAuthor.name(), "", "L2 轻量洞察合成");
        publishAuthorStarted(runId, roleCode, definition.graphId(), finalAuthor.name());
        String authorSpanStatus = failureKind.isEmpty()
                ? AgentTrajectoryEvent.SPAN_SUCCEEDED : AgentTrajectoryEvent.SPAN_SKIPPED;
        String authorSpanErr = failureKind.isEmpty() ? "" : failureKind;

        if (failureKind.isEmpty()) {
            try {
                ChatResponse firstResp = runModel.call(new Prompt(baseMessages, structuredOptions), authorScope);
                recorder.markFirstFeedbackIfUnset();
                rawDraft = extractText(firstResp);
                if (rawDraft.isBlank() && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    usedPlainOptions = true;
                    ChatResponse retryBlankResp = runModel.call(new Prompt(baseMessages, plainOptions), authorScope);
                    rawDraft = extractText(retryBlankResp);
                }
            } catch (RuntimeException ex) {
                if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)
                        && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    usedPlainOptions = true;
                    log.warn("l2_fact_grounded_http400_strip_options_retry graphId={} model={} errorType={}",
                            definition.graphId(), runModel.getModelName(), ex.getClass().getSimpleName());
                    try {
                        ChatResponse plainResp = runModel.call(new Prompt(baseMessages, plainOptions), authorScope);
                        recorder.markFirstFeedbackIfUnset();
                        rawDraft = extractText(plainResp);
                    } catch (RuntimeException retryEx) {
                        ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = retryClassified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(retryClassified);
                        failureReason = resolveL2FailureReason(retryClassified);
                    }
                } else {
                    ClassifiedFailure classified = FailureClassifier.classify(ex);
                    if (isTransientProviderFailure(classified) && canRetryTransientAuthor(deadlineNanos)) {
                        retried = true;
                        log.warn("l2_fact_grounded_transient_retry graphId={} category={} errorType={}",
                                definition.graphId(), classified.category(), ex.getClass().getSimpleName());
                        try {
                            ChatResponse retryResp = runModel.call(new Prompt(baseMessages, structuredOptions), authorScope);
                            recorder.markFirstFeedbackIfUnset();
                            rawDraft = extractText(retryResp);
                        } catch (RuntimeException retryEx) {
                            ClassifiedFailure retryClassified = FailureClassifier.classify(retryEx);
                            authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                            authorSpanErr = retryClassified.spanErrorCategory();
                            failureKind = resolveL2FailureKind(retryClassified);
                            failureReason = resolveL2FailureReason(retryClassified);
                        }
                    } else {
                        authorSpanStatus = AgentTrajectoryEvent.SPAN_FAILED;
                        authorSpanErr = classified.spanErrorCategory();
                        failureKind = resolveL2FailureKind(classified);
                        failureReason = resolveL2FailureReason(classified);
                    }
                }
            } finally {
                recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "L2 轻量洞察合成");
            }
        } else {
            recorder.endSpan(authorSpan, authorSpanStatus, authorSpanErr, "FinOps 预算熔断跳过模型调用");
        }

        InsightSafetyGate.SanitizedInsights sanitized = null;
        String violation = "";

        if (failureKind.isEmpty()) {
            publishStage(runId, roleCode, definition.graphId(),
                    AgentRunSseEvent.STAGE_VERIFYING, finalAuthor.name(), null);
            AgentTrajectoryRecorder.SpanHandle verifySpan = recorder.beginSpan(
                    AgentTrajectoryEvent.SPAN_VERIFY, finalAuthor.name(), "", "L2 分层安全门禁与骨架回填");
            try {
                sanitized = insightSafetyGate.parseAndSanitize(rawDraft, catalog);
                if (!sanitized.hasUsableContent() && !retried && canRetryTransientAuthor(deadlineNanos)) {
                    retried = true;
                    List<Message> retryMessages = List.of(
                            new SystemMessage(stablePrompt.staticSystemPrefix()),
                            new UserMessage(stablePrompt.dynamicUserSuffix()),
                            new UserMessage("上一版输出未包含有效且通过安全校验的结构化洞察 JSON，请仅返回一个合法 JSON 对象，"
                                    + "包含 headline、focusAnswer、至少 1 条通过安全红线的 insights（严禁写操作自执行声明、敏感隐私、SQL、虚构人名）"
                                    + "以及 plainActions。"));
                    try {
                        ChatResponse retryResp = runModel.call(
                                new Prompt(retryMessages, usedPlainOptions ? plainOptions : structuredOptions),
                                authorScope);
                        String retryRaw = extractText(retryResp);
                        if (!retryRaw.isBlank()) {
                            sanitized = insightSafetyGate.parseAndSanitize(retryRaw, catalog);
                        }
                    } catch (RuntimeException retryEx) {
                        log.warn("l2_fact_grounded_verify_retry_failed graphId={} errorType={}",
                                definition.graphId(), retryEx.getClass().getSimpleName());
                    }
                }

                if (sanitized != null && sanitized.hasUsableContent()) {
                    String summary = (sanitized.repairedItemsCount() > 0 || sanitized.droppedFactIdsCount() > 0)
                            ? "L2 分层安全门禁通过（repaired_items=" + sanitized.repairedItemsCount()
                            + ", dropped_fact_ids=" + sanitized.droppedFactIdsCount() + "）"
                            : "L2 分层安全门禁通过";
                    recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", summary);
                } else {
                    violation = (sanitized != null && !sanitized.parseError().isBlank())
                            ? sanitized.parseError()
                            : "未产出通过安全门禁的有效洞察条目";
                    recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED, "VALIDATION",
                            "L2 分层安全门禁未通过，触发降级");
                }
            } catch (RuntimeException ex) {
                ClassifiedFailure classified = FailureClassifier.classify(ex);
                recorder.endSpan(verifySpan, AgentTrajectoryEvent.SPAN_FAILED,
                        classified.spanErrorCategory(), "L2 安全门禁异常");
                failureKind = resolveL2FailureKind(classified);
                failureReason = resolveL2FailureReason(classified);
            }
        }

        boolean degraded = !failureKind.isEmpty() || sanitized == null || !sanitized.hasUsableContent();
        String finalDelivery;
        String headline = "";
        List<String> plainActions = List.of();
        String guardrailTripped = "";
        String degradedReason = "";
        String factConstraint = "";

        if (!degraded) {
            finalDelivery = reportComposerFn.apply(sanitized);
            headline = sanitized.headline();
            plainActions = sanitized.plainActions();
            AgentModelCallScope finalizeScope = new AgentModelCallScope(
                    definition.graphId(), roleCode, finalAuthor.name(),
                    AgentTrajectoryEvent.FINALIZE, recorder, guardrail);
            runModel.recordFinalize(finalizeScope, finalDelivery);
        } else {
            if (!failureKind.isEmpty()) {
                guardrailTripped = failureKind;
                degradedReason = failureReason;
            } else {
                guardrailTripped = AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT;
                factConstraint = violation.isBlank() ? "未产出通过安全门禁的有效洞察条目" : violation;
                degradedReason = templates.deliveryFactConstraintFallback(factConstraint);
            }
            String fallbackBody = reportComposerFn.apply(InsightSafetyGate.SanitizedInsights.empty(degradedReason));
            finalDelivery = AgentGraphResult.DEGRADE_LABEL + degradedReason + "\n\n" + fallbackBody;
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE, finalAuthor.name(), runModel.getModelName(),
                    "", finalDelivery, guardrailTripped);
        }

        long promptTokens = recorder.providerPromptTokens();
        long completionTokens = recorder.providerCompletionTokens();
        long totalTokens = promptTokens + completionTokens + recorder.estimatedTokens();

        AgentOrchestration orchestration = new AgentOrchestration(
                definition.graphId(),
                roleCode,
                1,
                recorder.llmCallCount(),
                promptTokens,
                completionTokens,
                totalTokens,
                finalAuthor.name(),
                guardrailTripped,
                degraded,
                degradedReason);

        AgentGraphResult graphResult = new AgentGraphResult(
                definition.graphId(),
                degraded ? AgentGraphResult.STATUS_DEGRADED : AgentGraphResult.STATUS_COMPLETED,
                finalDelivery,
                orchestration,
                recorder.events());

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                graphResult, AgentCompatibilityFormatter.Narrative.empty(), retried, factConstraint);

        return new AuthorOutcome(
                graphResult, assembly, finalDelivery, headline, plainActions,
                degraded, guardrailTripped, degradedReason);
    }

    public StablePrefixPromptBuilder.StablePrefixPrompt buildAuthorPrompt(
            String graphId,
            AgentGraphDefinition.Expert finalAuthor,
            boolean structuredMode,
            String contractVersion,
            List<String> sharedWritingContract,
            String focusOrGoal,
            String periodDescription,
            LocalDateTime factCutoffAt,
            String scopeNote,
            ToolResultProjector.DistilledFacts distilled,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        String roleDef = finalAuthor.systemPrompt() == null ? "" : finalAuthor.systemPrompt();
        List<String> effectiveContract = sharedWritingContract == null ? List.of() : sharedWritingContract;
        if (structuredMode) {
            roleDef = roleDef.replace(LEGACY_NO_JSON_LINE, "");
            effectiveContract = effectiveContract.stream()
                    .filter(line -> line != null && !line.contains("不要输出 JSON"))
                    .toList();
        }
        String jsonSchema = structuredMode ? StructuredAuthorContract.jsonSchemaInstruction(graphId) : "";

        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("distilledFacts", distilled.promptText());

        String ragText = ragResult == null || !ragResult.triggered() || ragResult.snippets().isEmpty()
                ? ""
                : String.join("\n", ragResult.snippets());
        String alertNote = distilled.caveats().isEmpty() ? "" : String.join("；", distilled.caveats());

        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
                contractVersion,
                roleDef,
                effectiveContract,
                jsonSchema,
                focusOrGoal,
                periodDescription,
                factCutoffAt == null ? "" : factCutoffAt.toString(),
                scopeNote,
                factsMap,
                ragText,
                alertNote));
    }

    private StructuredAuthorRenderer.RenderResult verifyOutput(
            boolean structuredMode,
            String graphId,
            String authorContractVersion,
            String rawOutput,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        if (structuredMode) {
            return structuredAuthorRenderer.renderAndVerify(
                    graphId, authorContractVersion, rawOutput, factBundle, knowledgeEvidence,
                    periodDays, diagnosticTimingNumbers, planBudgetNumbers);
        }
        if (rawOutput == null || rawOutput.isBlank()) {
            return StructuredAuthorRenderer.RenderResult.failed("交付物为空");
        }
        String cleaned = AgentGraphResultAssembler.normalizeDeliveryStructure(
                RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(rawOutput)));
        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(authorContractVersion);
        String violation = studentV2
                ? verifyStudentV2DirectMarkdown(
                        cleaned, factBundle, knowledgeEvidence, periodDays,
                        diagnosticTimingNumbers, planBudgetNumbers)
                : verifier.deliveryViolation(cleaned, factBundle, knowledgeEvidence, periodDays);
        if (!violation.isEmpty()) {
            return StructuredAuthorRenderer.RenderResult.failed(violation);
        }
        if (AgentGraphResultAssembler.isFencedBareList(cleaned)) {
            return StructuredAuthorRenderer.RenderResult.failed("交付物不是完整报告");
        }
        if (StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && !AgentGraphResultAssembler.isCompleteReport(cleaned)) {
            return StructuredAuthorRenderer.RenderResult.failed("学员交付物未写完整");
        }
        return StructuredAuthorRenderer.RenderResult.ok(cleaned, "", List.of());
    }

    private String verifyStudentV2DirectMarkdown(
            String cleanedMarkdown,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        Map<String, String> keyByTitle = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(
                StructuredAuthorContract.STUDENT_GRAPH_ID, StructuredAuthorContract.CONTRACT_V2)) {
            keyByTitle.put(spec.title(), spec.key());
        }
        String currentKey = "";
        StringBuilder currentSection = new StringBuilder();
        for (String line : cleanedMarkdown.split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.startsWith("## ")) {
                if (currentSection.length() > 0) {
                    String err = verifyDirectSection(currentKey, currentSection.toString(),
                            factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
                    if (!err.isEmpty()) {
                        return err;
                    }
                    currentSection.setLength(0);
                }
                currentKey = keyByTitle.getOrDefault(trimmed.substring(3).strip(), "");
            }
            if (currentSection.length() > 0) {
                currentSection.append('\n');
            }
            currentSection.append(line);
        }
        if (currentSection.length() > 0) {
            return verifyDirectSection(currentKey, currentSection.toString(),
                    factBundle, knowledgeEvidence, periodDays, diagnosticTimingNumbers, planBudgetNumbers);
        }
        return "";
    }

    private String verifyDirectSection(
            String sectionKey,
            String sectionText,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            int periodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        Set<String> allowed = L2GraphExecutionPipeline.allowedBudgetForStudentV2Section(
                sectionKey, diagnosticTimingNumbers, planBudgetNumbers);
        String violation = verifier.deliveryViolation(
                sectionText, factBundle, knowledgeEvidence, periodDays, allowed);
        return violation.isEmpty() ? "" : (sectionKey.isEmpty() ? violation : "[" + sectionKey + "] " + violation);
    }

    private String retryAuthorOnce(
            TracedChatModel runModel,
            AgentModelCallScope scope,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            String violation,
            String previousRaw,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            boolean structuredMode,
            Set<String> planBudgetNumbers) {
        try {
            String factDigest = AgentGraphResultAssembler.factDigestBlock(
                    verifier.deliveryVocabulary(factBundle, knowledgeEvidence));
            StringBuilder retryUser = new StringBuilder();
            retryUser.append("上一版输出未通过服务端校验：").append(violation).append('\n');
            if (structuredMode) {
                retryUser.append("请严格修正并仅输出合法的完整 JSON 对象，包含全部必需 sections 且不得自创章节，")
                        .append("所有数字逐字照抄服务端事实并保持键值成对匹配，仅使用只读动作。\n");
            } else {
                retryUser.append("请严格修正并输出完整 Markdown 报告，所有数字逐字照抄服务端事实，仅使用只读动作。\n");
            }
            if (planBudgetNumbers != null && !planBudgetNumbers.isEmpty()) {
                retryUser.append("允许在规划与行动分节引用的计划预算数字（weakness_breakdown 节严禁引用；diagnosis_overview 节仅可引用数据库事实与诊断时效数字，严禁混入每日题量配额）：")
                        .append(String.join(", ", planBudgetNumbers))
                        .append('\n');
            }
            if (!factDigest.isBlank()) {
                retryUser.append('\n').append(factDigest).append('\n');
            }
            if (previousRaw != null && !previousRaw.isBlank()) {
                String bounded = previousRaw.length() > 3000 ? previousRaw.substring(0, 3000) : previousRaw;
                retryUser.append("\n上一版输出供修订参考：\n").append(bounded);
            }

            List<Message> messages = List.of(
                    new SystemMessage(stablePrompt.staticSystemPrefix()),
                    new UserMessage(stablePrompt.dynamicUserSuffix()),
                    new UserMessage(retryUser.toString()));
            ChatResponse retryResp = runModel.call(new Prompt(messages), scope);
            return extractText(retryResp);
        } catch (RuntimeException ex) {
            log.warn("l2_author_retry_failed errorType={}", ex.getClass().getSimpleName());
            return "";
        }
    }

    private String retryFailedSectionsOnce(
            TracedChatModel runModel,
            AgentModelCallScope scope,
            StablePrefixPromptBuilder.StablePrefixPrompt stablePrompt,
            String graphId,
            String contractVersion,
            Map<String, String> failedViolations,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        try {
            Map<String, String> titleByKey = new LinkedHashMap<>();
            for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(graphId, contractVersion)) {
                titleByKey.put(spec.key(), spec.title());
            }
            String factDigest = AgentGraphResultAssembler.factDigestBlock(
                    verifier.deliveryVocabulary(factBundle, knowledgeEvidence));
            StringBuilder retryUser = new StringBuilder();
            retryUser.append("仅有以下少数章节未通过服务端校验，请**仅重写这些失败章节**（无需重复已通过的其它章节）：\n");
            failedViolations.forEach((key, reason) -> retryUser
                    .append("- key=`").append(key).append("`（标题：")
                    .append(titleByKey.getOrDefault(key, key)).append("）：").append(reason).append('\n'));
            retryUser.append("请仅输出合法 JSON：{\"sections\": [{\"key\": \"...\", \"title\": \"...\", \"markdown\": \"...\"}]}，")
                    .append("所有数字逐字照抄服务端事实并保持键值成对匹配，仅使用只读动作。\n");
            boolean studentGraph = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId);
            if (diagnosticTimingNumbers != null && !diagnosticTimingNumbers.isEmpty()) {
                retryUser.append(studentGraph
                                ? "诊断节（diagnosis_overview）允许引用的时效与考纲数字："
                                : "允许引用的客观口径数字：")
                        .append(String.join(", ", diagnosticTimingNumbers)).append('\n');
            }
            if (planBudgetNumbers != null && !planBudgetNumbers.isEmpty()) {
                retryUser.append(studentGraph
                                ? "规划与行动节允许引用的计划预算数字（weakness_breakdown 节严禁引用）："
                                : "允许引用的辅助口径数字：")
                        .append(String.join(", ", planBudgetNumbers)).append('\n');
            }
            if (!factDigest.isBlank()) {
                retryUser.append('\n').append(factDigest).append('\n');
            }

            List<Message> messages = List.of(
                    new SystemMessage(stablePrompt.staticSystemPrefix()),
                    new UserMessage(stablePrompt.dynamicUserSuffix()),
                    new UserMessage(retryUser.toString()));
            ChatResponse retryResp = runModel.call(new Prompt(messages), scope);
            return extractText(retryResp);
        } catch (RuntimeException ex) {
            log.warn("l2_author_partial_retry_failed errorType={}", ex.getClass().getSimpleName());
            return "";
        }
    }

    private static Map<String, String> splitMarkdownIntoSections(
            String graphId, String contractVersion, String markdown) {
        Map<String, String> sections = new LinkedHashMap<>();
        if (markdown == null || markdown.isBlank()) {
            return sections;
        }
        Map<String, String> keyByTitle = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : StructuredAuthorContract.sectionsFor(graphId, contractVersion)) {
            keyByTitle.put(spec.title(), spec.key());
        }
        String currentKey = "";
        StringBuilder body = new StringBuilder();
        for (String line : markdown.replace("\r\n", "\n").split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.startsWith("## ")) {
                if (!currentKey.isEmpty() && !body.toString().isBlank()) {
                    sections.put(currentKey, body.toString().trim());
                }
                currentKey = keyByTitle.getOrDefault(trimmed.substring(3).strip(), "");
                body.setLength(0);
                continue;
            }
            if (!currentKey.isEmpty()) {
                if (body.length() > 0) {
                    body.append('\n');
                }
                body.append(line);
            }
        }
        if (!currentKey.isEmpty() && !body.toString().isBlank()) {
            sections.put(currentKey, body.toString().trim());
        }
        return sections;
    }

    private static boolean isTransientProviderFailure(ClassifiedFailure classified) {
        if (classified == null) {
            return false;
        }
        return classified.category() == FailureCategory.PROVIDER_TIMEOUT
                || classified.category() == FailureCategory.PROVIDER_RATE_LIMIT
                || classified.category() == FailureCategory.INTERNAL;
    }

    private static boolean canRetryTransientAuthor(long deadlineNanos) {
        Duration remaining = AgentGraphExecutionService.remainingFor(System.nanoTime(), deadlineNanos);
        return remaining.toMillis() >= MIN_TRANSIENT_RETRY_BUDGET_MS;
    }

    private static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String resolveL2FailureKind(ClassifiedFailure classified) {
        if (classified == null) {
            return "provider";
        }
        if (classified.category() == FailureCategory.GUARDRAIL_TRIPPED) {
            return classified.graphKind();
        }
        if (classified.category() == FailureCategory.DEADLINE_EXCEEDED) {
            return AgentGraphGuardrail.MAX_DEADLINE;
        }
        return "provider";
    }

    private static String resolveL2FailureReason(ClassifiedFailure classified) {
        if (classified == null) {
            return "模型服务调用失败，已切换降级汇总输出";
        }
        if (classified.category() == FailureCategory.GUARDRAIL_TRIPPED) {
            return classified.degradedReason().isBlank()
                    ? "护栏触发，已切换降级汇总输出" : classified.degradedReason();
        }
        if (classified.category() == FailureCategory.DEADLINE_EXCEEDED) {
            return "运行预算不足，已切换降级汇总输出";
        }
        if (classified.category() == FailureCategory.PROVIDER_AUTH
                || classified.category() == FailureCategory.PROVIDER_RATE_LIMIT
                || classified.category() == FailureCategory.PROVIDER_TIMEOUT) {
            return classified.userMessage().isBlank()
                    ? "模型服务调用失败，已切换降级汇总输出" : classified.userMessage();
        }
        return "模型服务调用失败，已切换降级汇总输出";
    }

    public static List<String> mergeCaveats(List<String> existing, boolean partial) {
        List<String> out = new ArrayList<>(existing == null ? List.of() : existing);
        if (partial && !out.contains(DeterministicFactCollector.PARTIAL_FACTS_CAVEAT)) {
            out.add(DeterministicFactCollector.PARTIAL_FACTS_CAVEAT);
        }
        return List.copyOf(out);
    }

    public static String resolveReasonCode(
            boolean anyDegraded, AuthorOutcome authorOutcome, boolean partialFacts, boolean ragDegraded) {
        String code = DegradationPolicy.degradedReasonCode(
                anyDegraded,
                false,
                authorOutcome == null ? null : authorOutcome.guardrailTripped(),
                partialFacts,
                true);
        if ("UNKNOWN".equals(code) && ragDegraded) {
            return "RAG_UNAVAILABLE";
        }
        return code;
    }

    public void publishStage(long runId, String roleCode, String graphId,
                             String stage, String internalNode, Long durationMs) {
        if (eventHub != null) {
            eventHub.publishStageProgress(runId, roleCode, graphId, stage, internalNode, durationMs);
        }
    }

    public void publishAuthorStarted(long runId, String roleCode, String graphId, String authorNode) {
        if (eventHub != null) {
            eventHub.publishAuthorStarted(runId, roleCode, graphId, authorNode);
        }
    }

    public void publishDashboardPreview(long runId, String roleCode, String graphId,
                                        BusinessDashboardView preview) {
        if (eventHub != null && preview != null) {
            eventHub.publishDashboardPreview(runId, roleCode, graphId, preview);
        }
    }
}
