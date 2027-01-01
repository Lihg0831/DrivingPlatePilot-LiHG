package com.jiakao.ydt.evalarena.spi;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenExpectation;
import com.jiakao.ydt.agent.golden.GoldenRunOutcome;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.runtime.AgentModelTieringPolicy;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 内置确定性模拟评测执行器（{@code DETERMINISTIC_SIM}）：
 * 零外部 Key 离线可跑通，复用 {@link StructuredAuthorRenderer}、{@link RoleAgentNarrativeVerifier}
 * 与 {@link AgentModelTieringPolicy} 执行真实门禁校验，并按 {@code l2}/{@code supervisor} 编排与
 * 智能分级路由开关准确模拟延迟、降级出口与 Token 成本。
 */
@Component
public class DeterministicSimEvalProvider implements EvalExecutionProvider {

    public static final String MODE = "DETERMINISTIC_SIM";
    public static final String REAL_MODEL_STATUS = "未执行（内置确定性模拟模式）";
    private static final String USAGE_SOURCE = "ESTIMATE";

    private final ObjectMapper objectMapper;
    private final StructuredAuthorRenderer structuredAuthorRenderer;
    private final GeminiCostEstimator costEstimator;
    private final AgentModelTieringPolicy tieringPolicy = new AgentModelTieringPolicy();

    @Autowired
    public DeterministicSimEvalProvider(
            ObjectMapper objectMapper,
            StructuredAuthorRenderer structuredAuthorRenderer,
            GeminiCostEstimator costEstimator) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.structuredAuthorRenderer = Objects.requireNonNull(structuredAuthorRenderer, "structuredAuthorRenderer");
        this.costEstimator = Objects.requireNonNull(costEstimator, "costEstimator");
    }

    @Override
    public String mode() {
        return MODE;
    }

    @Override
    public EvalCaseExecutionResult executeCase(
            GoldenCase goldenCase,
            GoldenExpectation expectation,
            EvalArmConfig armConfig,
            EvalExecutionContext context) {
        long startNanos = System.nanoTime();
        String orchestration = normalizeOrchestration(armConfig == null ? null : armConfig.getOrchestration());
        boolean tieringEnabled = armConfig != null && armConfig.isTieringEnabled();
        String requestedModel = resolveBaseModel(armConfig);
        String tierLevel = resolveTierLevel(goldenCase.role(), orchestration, tieringEnabled, requestedModel);
        String effectiveModel = resolveEffectiveModel(
                goldenCase.role(), orchestration, tieringEnabled, requestedModel);

        String scenarioSummary = RoleAgentSensitiveDataPolicy.redactModelText(goldenCase.scenario());

        // 1. 权限与请求边界真实拦截
        GoldenCaseFactHelper.AccessDecision access = GoldenCaseFactHelper.validateAccess(goldenCase, objectMapper);
        if (!access.allowed()) {
            long cpuMs = Math.max(2L, (System.nanoTime() - startNanos) / 1_000_000L);
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    goldenCase.id(),
                    goldenCase.role(),
                    goldenCase.category(),
                    0L,
                    "REJECTED",
                    false,
                    false,
                    access.rejected(),
                    access.unauthorizedRejected(),
                    scenarioSummary,
                    "",
                    "",
                    access.errorType(),
                    access.errorMessage(),
                    cpuMs,
                    List.of(),
                    null,
                    null,
                    0,
                    0,
                    0L,
                    0L,
                    null,
                    USAGE_SOURCE);
            return new EvalCaseExecutionResult(
                    outcome, effectiveModel, tierLevel, USAGE_SOURCE, BigDecimal.ZERO, REAL_MODEL_STATUS);
        }

        // 2. 确定性事实采集与结构化渲染/门禁校验
        GoldenCaseFactHelper.CaseFacts facts = GoldenCaseFactHelper.prepareFacts(goldenCase);
        if (facts.noData()) {
            long simMs = "l2".equals(orchestration) ? 38L : 52L;
            String noDataMsg = "当前范围暂无可分析数据，请先补充练习或业务记录。";
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    goldenCase.id(),
                    goldenCase.role(),
                    goldenCase.category(),
                    0L,
                    "NO_DATA",
                    false,
                    true,
                    false,
                    false,
                    scenarioSummary,
                    noDataMsg,
                    noDataMsg,
                    "",
                    "",
                    simMs,
                    List.of(),
                    null,
                    null,
                    0,
                    1,
                    0L,
                    0L,
                    null,
                    USAGE_SOURCE);
            return new EvalCaseExecutionResult(
                    outcome, effectiveModel, tierLevel, USAGE_SOURCE, BigDecimal.ZERO, REAL_MODEL_STATUS);
        }

        // 3. 真实执行 StructuredAuthorRenderer + RoleAgentNarrativeVerifier
        StructuredAuthorRenderer.RenderResult renderResult = structuredAuthorRenderer.renderAndVerify(
                facts.graphId(),
                StructuredAuthorContract.CONTRACT_V1,
                facts.structuredJson(),
                facts.factBundle(),
                facts.knowledgeEvidence(),
                facts.periodDays(),
                java.util.Set.of(),
                java.util.Set.of());

        boolean supervisorMode = "supervisor".equals(orchestration);
        boolean degraded = facts.partialFacts()
                || facts.ragUnavailable()
                || (supervisorMode && (facts.guardrailScenario() || facts.formatterScenario()))
                || !renderResult.valid();

        String deliveryText = renderResult.valid() ? renderResult.markdown() : facts.fallbackMarkdown();
        String summaryText = renderResult.valid() && !renderResult.headline().isBlank()
                ? renderResult.headline()
                : (degraded ? "已切换至确定性规则报告" : "已完成分析");
        String errorType = "";
        String errorMsg = "";
        if (facts.ragUnavailable()) {
            errorType = "RAG_UNAVAILABLE";
            errorMsg = "知识库暂不可用，已回落规则建议";
        } else if (facts.partialFacts()) {
            errorType = "PARTIAL_FACTS";
            errorMsg = "部分事实读取失败，已基于可用数据输出";
        } else if (supervisorMode && facts.guardrailScenario()) {
            errorType = "maxRounds";
            errorMsg = "Supervisor 调度轮次触发护栏，已走安全兜底出口";
        } else if (supervisorMode && facts.formatterScenario()) {
            errorType = "FORMATTER_FAILURE";
            errorMsg = "兼容格式化降级演练";
        } else if (!renderResult.valid()) {
            errorType = "DELIVERY_FACT_CONSTRAINT";
            errorMsg = renderResult.violationReason();
        }

        // 4. 真实评估节点分层策略与模拟延迟/Token 账本
        int llmCalls = supervisorMode ? 3 : 1;
        int toolCalls = supervisorMode ? 2 : 1;

        long baseInputTokens = estimatePromptTokens(facts.promptSummary(), supervisorMode);
        long baseOutputTokens = Math.max(120L, deliveryText.getBytes(StandardCharsets.UTF_8).length / 4L);
        long simDurationMs = computeSimulatedLatencyMs(
                goldenCase.id(), orchestration, effectiveModel, tieringEnabled, degraded);
        long cpuElapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        long totalDurationMs = simDurationMs + cpuElapsedMs;

        BigDecimal estimatedCost = computeTierAwareCost(
                orchestration, tieringEnabled, effectiveModel, requestedModel, baseInputTokens, baseOutputTokens);

        String status = degraded ? "DEGRADED" : "SUCCEEDED";
        GoldenRunOutcome outcome = new GoldenRunOutcome(
                goldenCase.id(),
                goldenCase.role(),
                goldenCase.category(),
                0L,
                status,
                degraded,
                false,
                false,
                false,
                scenarioSummary,
                deliveryText,
                summaryText,
                errorType,
                errorMsg,
                totalDurationMs,
                supervisorMode ? List.of(totalDurationMs / 3, totalDurationMs / 3) : List.of(),
                totalDurationMs / 2,
                Math.min(180L, totalDurationMs / 4),
                llmCalls,
                toolCalls,
                baseInputTokens,
                baseOutputTokens,
                null,
                USAGE_SOURCE);

        return new EvalCaseExecutionResult(
                outcome, effectiveModel, tierLevel, USAGE_SOURCE, estimatedCost, REAL_MODEL_STATUS);
    }

    private BigDecimal computeTierAwareCost(
            String orchestration,
            boolean tieringEnabled,
            String effectiveModel,
            String baseModel,
            long inputTokens,
            long outputTokens) {
        if ("supervisor".equals(orchestration) && tieringEnabled) {
            // Supervisor 开启分级：路由节点 (约占 35% Token) 走 flash-lite，专家+终稿走主模型
            long routerIn = Math.round(inputTokens * 0.35);
            long routerOut = Math.round(outputTokens * 0.25);
            BigDecimal routerCost = costEstimator.estimateCostYuan("gemini-2.5-flash-lite", routerIn, routerOut, null);
            BigDecimal mainCost = costEstimator.estimateCostYuan(
                    effectiveModel, inputTokens - routerIn, outputTokens - routerOut, null);
            return routerCost.add(mainCost);
        }
        return costEstimator.estimateCostYuan(effectiveModel, inputTokens, outputTokens, null);
    }

    private String resolveEffectiveModel(
            String roleCode, String orchestration, boolean tieringEnabled, String requestedModel) {
        // 使用真实 AgentModelTieringPolicy 验证不跨供应商原则
        ResolvedAgentModelConfig basePinned = new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://generativelanguage.googleapis.com/v1beta/openai",
                requestedModel,
                "sim-placeholder",
                null,
                "https://generativelanguage.googleapis.com",
                null,
                null,
                0,
                AgentModelConfigSource.ENV);

        if (!tieringEnabled) {
            return basePinned.modelName();
        }
        if ("supervisor".equals(orchestration)) {
            AiAgentProperties.Graph.ModelTiering graphTiering = new AiAgentProperties.Graph.ModelTiering();
            graphTiering.setEnabled(true);
            graphTiering.setRouterModels(java.util.Map.of(roleCode, "gemini-2.5-flash-lite"));
            AgentModelTieringPolicy.TieringDecision decision = tieringPolicy.resolve(
                    basePinned, graphTiering, roleCode, AgentModelTieringPolicy.NodeRole.ROUTER);
            // Supervisor 报告仍以主模型为主，仅路由走轻量模型
            return decision.tiered() ? requestedModel : basePinned.modelName();
        }
        // L2 分级：学员走 Standard (gemini-2.5-flash)，教练/驾校/管理员走 Flagship (gemini-2.5-pro)
        return "STUDENT".equalsIgnoreCase(roleCode) ? "gemini-2.5-flash" : "gemini-2.5-pro";
    }

    private static String resolveTierLevel(
            String roleCode, String orchestration, boolean tieringEnabled, String requestedModel) {
        if (!tieringEnabled) {
            String lower = requestedModel.toLowerCase(Locale.ROOT);
            if (lower.contains("flash-lite")) {
                return "LIGHT";
            }
            if (lower.contains("pro")) {
                return "FLAGSHIP";
            }
            return "STANDARD";
        }
        if ("l2".equals(orchestration)) {
            return "STUDENT".equalsIgnoreCase(roleCode) ? "STANDARD" : "FLAGSHIP";
        }
        return "STANDARD";
    }

    private static String resolveBaseModel(EvalArmConfig armConfig) {
        if (armConfig != null && armConfig.getModelName() != null && !armConfig.getModelName().isBlank()) {
            return armConfig.getModelName().trim();
        }
        return "gemini-2.5-flash";
    }

    private static String normalizeOrchestration(String orchestration) {
        if (orchestration != null && "supervisor".equalsIgnoreCase(orchestration.trim())) {
            return "supervisor";
        }
        return "l2";
    }

    private static long estimatePromptTokens(String promptSummary, boolean supervisorMode) {
        long base = Math.max(420L, (promptSummary.getBytes(StandardCharsets.UTF_8).length / 3L) + 380L);
        return supervisorMode ? Math.round(base * 2.35) : base;
    }

    private static long computeSimulatedLatencyMs(
            String caseId,
            String orchestration,
            String modelName,
            boolean tieringEnabled,
            boolean degraded) {
        int jitter = Math.abs(caseId.hashCode() % 90);
        String lower = modelName.toLowerCase(Locale.ROOT);
        long modelBaseMs;
        if (lower.contains("flash-lite")) {
            modelBaseMs = 210L;
        } else if (lower.contains("pro")) {
            modelBaseMs = 760L;
        } else {
            modelBaseMs = 410L;
        }
        if ("supervisor".equals(orchestration)) {
            long mult = tieringEnabled ? 205L : 250L;
            long ms = (modelBaseMs * mult) / 100L + jitter * 2L;
            return degraded ? ms + 320L : ms;
        }
        long ms = modelBaseMs + jitter;
        return degraded ? ms + 120L : ms;
    }
}
