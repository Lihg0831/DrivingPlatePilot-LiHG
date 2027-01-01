package com.jiakao.ydt.evalarena.spi;

import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenExpectation;
import com.jiakao.ydt.agent.golden.GoldenRunOutcome;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 真实 Gemini 模型黄金评测执行器（{@code LIVE_GEMINI}）。
 *
 * <p>解析优先级（严格不从前端接收原始 Key 或 URL）：</p>
 * <ol>
 *   <li>{@link AgentModelResolver#resolve(String) AgentModelResolver("ADMIN")}（含 {@code GLOBAL} 继承链），仅当其为 Gemini 模型时采纳；</li>
 *   <li>{@link HomeChatModelResolver#resolve()}，仅当其为 Gemini 模型时采纳；</li>
 *   <li>环境变量 {@code GEMINI_API_KEY}（或 {@code AI_AGENT_MODEL_API_KEY} 配合 Gemini 网关），网关默认
 *       {@code https://generativelanguage.googleapis.com/v1beta/openai} 并经 {@link AgentModelConfigValidator} 校验。</li>
 * </ol>
 *
 * <p>强制 Gemini-only 守卫：禁止任何非 Gemini 模型名（例如 {@code qwen-plus}/{@code deepseek-chat}）。
 * 真实模型调用通过 {@link GeminiCostEstimator} 接入 {@code FinopsUsageService} 记账（{@code featureCode="EVAL_ARENA"}）。</p>
 */
@Slf4j
@Component
public class LiveGeminiEvalProvider implements EvalExecutionProvider {

    public static final String MODE = "LIVE_GEMINI";
    public static final String DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai";
    public static final String DEFAULT_GEMINI_MODEL = "gemini-2.5-flash";
    public static final String REAL_MODEL_STATUS = "已执行（真实 Gemini 模型）";

    private static final TokenCounter TOKEN_COUNTER = TokenCounter.approximateMsgCounter();
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(45);

    private final AgentModelResolver agentModelResolver;
    private final HomeChatModelResolver homeChatModelResolver;
    private final AgentModelConfigValidator validator;
    private final AgentModelClientCache clientCache;
    private final AgentModelConfigProperties modelConfigProperties;
    private final AgentModelConfigCrypto crypto;
    private final ObjectMapper objectMapper;
    private final StructuredAuthorRenderer structuredAuthorRenderer;
    private final GeminiCostEstimator costEstimator;
    private final Function<String, String> envReader;

    @Autowired
    public LiveGeminiEvalProvider(
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentModelConfigProperties modelConfigProperties,
            AgentModelConfigCrypto crypto,
            ObjectMapper objectMapper,
            StructuredAuthorRenderer structuredAuthorRenderer,
            GeminiCostEstimator costEstimator) {
        this(
                agentModelResolverProvider.getIfAvailable(),
                homeChatModelResolverProvider.getIfAvailable(),
                validator,
                clientCache,
                modelConfigProperties,
                crypto,
                objectMapper,
                structuredAuthorRenderer,
                costEstimator,
                System::getenv);
    }

    public LiveGeminiEvalProvider(
            AgentModelResolver agentModelResolver,
            HomeChatModelResolver homeChatModelResolver,
            AgentModelConfigValidator validator,
            AgentModelClientCache clientCache,
            AgentModelConfigProperties modelConfigProperties,
            AgentModelConfigCrypto crypto,
            ObjectMapper objectMapper,
            StructuredAuthorRenderer structuredAuthorRenderer,
            GeminiCostEstimator costEstimator,
            Function<String, String> envReader) {
        this.agentModelResolver = agentModelResolver;
        this.homeChatModelResolver = homeChatModelResolver;
        this.validator = Objects.requireNonNull(validator, "validator");
        this.clientCache = Objects.requireNonNull(clientCache, "clientCache");
        this.modelConfigProperties = modelConfigProperties;
        this.crypto = crypto;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.structuredAuthorRenderer = Objects.requireNonNull(structuredAuthorRenderer, "structuredAuthorRenderer");
        this.costEstimator = Objects.requireNonNull(costEstimator, "costEstimator");
        this.envReader = envReader == null ? System::getenv : envReader;
    }

    public record GeminiAvailability(
            boolean available,
            String activeModel,
            String unavailableReason) {
    }

    @Override
    public String mode() {
        return MODE;
    }

    public GeminiAvailability probeAvailability() {
        try {
            ResolvedAgentModelConfig resolved = resolveBaseGeminiConfig();
            return new GeminiAvailability(true, resolved.modelName(), null);
        } catch (BusinessException ex) {
            return new GeminiAvailability(false, null, ex.getMessage());
        } catch (Exception ex) {
            return new GeminiAvailability(false, null, "未检测到可用的 Gemini 模型配置");
        }
    }

    @Override
    public void validatePreconditions(EvalArmConfig baseline, EvalArmConfig candidate) {
        enforceGeminiOnlyModel(baseline);
        if (candidate != null) {
            enforceGeminiOnlyModel(candidate);
        }
        resolveBaseGeminiConfig();
    }

    @Override
    public EvalCaseExecutionResult executeCase(
            GoldenCase goldenCase,
            GoldenExpectation expectation,
            EvalArmConfig armConfig,
            EvalExecutionContext context) {
        long startNanos = System.nanoTime();
        enforceGeminiOnlyModel(armConfig);
        ResolvedAgentModelConfig baseConfig = resolveBaseGeminiConfig();

        boolean tieringEnabled = armConfig != null && armConfig.isTieringEnabled();
        String orchestration = normalizeOrchestration(armConfig == null ? null : armConfig.getOrchestration());
        String effectiveModelName = resolveArmModelName(goldenCase.role(), orchestration, tieringEnabled, armConfig, baseConfig);
        String tierLevel = resolveTierLevel(effectiveModelName);

        ResolvedAgentModelConfig effectiveConfig = withModelName(baseConfig, effectiveModelName);
        String scenarioSummary = RoleAgentSensitiveDataPolicy.redactModelText(goldenCase.scenario());

        // 1. 权限与边界校验（无需调用外部模型）
        GoldenCaseFactHelper.AccessDecision access = GoldenCaseFactHelper.validateAccess(goldenCase, objectMapper);
        if (!access.allowed()) {
            long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    goldenCase.id(), goldenCase.role(), goldenCase.category(),
                    0L, "REJECTED", false, false, access.rejected(), access.unauthorizedRejected(),
                    scenarioSummary, "", "", access.errorType(), access.errorMessage(),
                    elapsedMs, List.of(), null, null, 0, 0, 0L, 0L, null, "ESTIMATE");
            return new EvalCaseExecutionResult(
                    outcome, effectiveModelName, tierLevel, "ESTIMATE", BigDecimal.ZERO, REAL_MODEL_STATUS);
        }

        // 2. 空态短回路（0 次 LLM 调用）
        GoldenCaseFactHelper.CaseFacts facts = GoldenCaseFactHelper.prepareFacts(goldenCase);
        if (facts.noData()) {
            long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String noDataMsg = "当前范围暂无可分析数据，请先补充练习或业务记录。";
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    goldenCase.id(), goldenCase.role(), goldenCase.category(),
                    0L, "NO_DATA", false, true, false, false,
                    scenarioSummary, noDataMsg, noDataMsg, "", "",
                    elapsedMs, List.of(), null, null, 0, 1, 0L, 0L, null, "ESTIMATE");
            return new EvalCaseExecutionResult(
                    outcome, effectiveModelName, tierLevel, "ESTIMATE", BigDecimal.ZERO, REAL_MODEL_STATUS);
        }

        // 3. 调用真实 Gemini 模型
        Prompt prompt = GoldenCaseFactHelper.buildLiveAuthorPrompt(goldenCase, facts);
        long callStartNanos = System.nanoTime();
        String rawResponseText = "";
        ChatResponse response = null;
        String callError = null;
        try {
            ChatModel chatModel = clientCache.getOrCreate(effectiveConfig, CALL_TIMEOUT);
            response = chatModel.call(prompt);
            if (response != null && response.getResult() != null && response.getResult().getOutput() != null) {
                rawResponseText = response.getResult().getOutput().getText();
                if (rawResponseText == null) {
                    rawResponseText = "";
                }
            }
        } catch (Exception ex) {
            callError = RoleAgentSensitiveDataPolicy.redactModelText(
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            log.warn("Eval Arena LIVE_GEMINI 模型调用异常 caseId={} model={}: {}",
                    goldenCase.id(), effectiveModelName, callError);
        }
        long durationMs = Math.max(1L, (System.nanoTime() - callStartNanos) / 1_000_000L);

        UsageStats usageStats = extractUsage(prompt, response, rawResponseText);
        StructuredAuthorRenderer.RenderResult renderResult = callError == null
                ? structuredAuthorRenderer.renderAndVerify(
                        facts.graphId(),
                        StructuredAuthorContract.CONTRACT_V1,
                        rawResponseText,
                        facts.factBundle(),
                        facts.knowledgeEvidence(),
                        facts.periodDays(),
                        Set.of(),
                        Set.of())
                : StructuredAuthorRenderer.RenderResult.failed(callError);

        boolean degraded = !renderResult.valid() || facts.partialFacts() || facts.ragUnavailable();
        String deliveryText = renderResult.valid() ? renderResult.markdown() : facts.fallbackMarkdown();
        String summaryText = renderResult.valid() && !renderResult.headline().isBlank()
                ? renderResult.headline()
                : (degraded ? "真实 Gemini 校验未通过或部分异常，已回落确定性报告" : "真实 Gemini 评测通过");
        String errorType = !renderResult.valid()
                ? (callError != null ? "LIVE_MODEL_ERROR" : "DELIVERY_FACT_CONSTRAINT")
                : (facts.ragUnavailable() ? "RAG_UNAVAILABLE" : (facts.partialFacts() ? "PARTIAL_FACTS" : ""));
        String errorMsg = !renderResult.valid() ? renderResult.violationReason() : "";

        // 4. FinOps 真实调用计量与成本估算
        costEstimator.recordLiveUsage(
                context == null ? null : context.operatorUserId(),
                effectiveConfig.provider().name(),
                effectiveModelName,
                tierLevel,
                tieringEnabled,
                usageStats.inputTokens(),
                usageStats.outputTokens(),
                usageStats.cachedTokens(),
                usageStats.usageSource(),
                durationMs);
        BigDecimal costYuan = costEstimator.estimateCostYuan(
                effectiveModelName, usageStats.inputTokens(), usageStats.outputTokens(), usageStats.cachedTokens());

        long wallMs = Math.max(durationMs, (System.nanoTime() - startNanos) / 1_000_000L);
        GoldenRunOutcome outcome = new GoldenRunOutcome(
                goldenCase.id(),
                goldenCase.role(),
                goldenCase.category(),
                0L,
                degraded ? "DEGRADED" : "SUCCEEDED",
                degraded,
                false,
                false,
                false,
                scenarioSummary,
                deliveryText,
                summaryText,
                errorType,
                errorMsg,
                wallMs,
                List.of(),
                wallMs,
                null,
                1,
                1,
                usageStats.inputTokens(),
                usageStats.outputTokens(),
                usageStats.cachedTokens(),
                usageStats.usageSource());

        return new EvalCaseExecutionResult(
                outcome, effectiveModelName, tierLevel, usageStats.usageSource(), costYuan, REAL_MODEL_STATUS);
    }

    ResolvedAgentModelConfig resolveBaseGeminiConfig() {
        // 1. AgentModelResolver("ADMIN") (含 GLOBAL 继承)
        if (agentModelResolver != null) {
            try {
                ResolvedAgentModelConfig adminCfg = agentModelResolver.resolve("ADMIN");
                if (isGeminiConfig(adminCfg)) {
                    return validateResolvedConfig(adminCfg);
                }
            } catch (Exception ignored) {
                // fall through to HomeChatModelResolver
            }
        }

        // 2. HomeChatModelResolver
        if (homeChatModelResolver != null) {
            try {
                ResolvedAgentModelConfig homeCfg = homeChatModelResolver.resolve();
                if (isGeminiConfig(homeCfg)) {
                    return validateResolvedConfig(homeCfg);
                }
            } catch (Exception ignored) {
                // fall through to ENV
            }
        }

        // 3. Env: GEMINI_API_KEY -> AI_AGENT_MODEL_API_KEY (with Gemini endpoint)
        String geminiApiKey = trimToNull(envReader.apply("GEMINI_API_KEY"));
        String agentEnvKey = trimToNull(envReader.apply("AI_AGENT_MODEL_API_KEY"));
        String propKey = modelConfigProperties != null ? trimToNull(modelConfigProperties.getApiKey()) : null;
        String propBaseUrl = modelConfigProperties != null ? trimToNull(modelConfigProperties.getBaseUrl()) : null;
        String propModel = modelConfigProperties != null ? trimToNull(modelConfigProperties.getModel()) : null;

        String effectiveKey = null;
        String rawBaseUrl = DEFAULT_GEMINI_BASE_URL;
        String rawModel = DEFAULT_GEMINI_MODEL;

        if (geminiApiKey != null) {
            effectiveKey = geminiApiKey;
            String geminiUrlEnv = trimToNull(envReader.apply("GEMINI_BASE_URL"));
            if (geminiUrlEnv != null) {
                rawBaseUrl = geminiUrlEnv;
            }
            String geminiModelEnv = trimToNull(envReader.apply("GEMINI_MODEL"));
            if (geminiModelEnv != null && isGeminiModelName(geminiModelEnv)) {
                rawModel = geminiModelEnv;
            }
        } else if (agentEnvKey != null || propKey != null) {
            String candidateKey = agentEnvKey != null ? agentEnvKey : propKey;
            String envBaseUrl = trimToNull(envReader.apply("AI_AGENT_MODEL_BASE_URL"));
            String candidateUrl = envBaseUrl != null ? envBaseUrl : propBaseUrl;
            if ((candidateUrl != null && isGeminiUrl(candidateUrl))
                    || (propModel != null && isGeminiModelName(propModel))) {
                effectiveKey = candidateKey;
                rawBaseUrl = (candidateUrl != null && isGeminiUrl(candidateUrl))
                        ? candidateUrl
                        : DEFAULT_GEMINI_BASE_URL;
                if (propModel != null && isGeminiModelName(propModel)) {
                    rawModel = propModel;
                }
            }
        }

        if (effectiveKey == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(),
                    "未检测到可用的 Gemini 模型配置或 GEMINI_API_KEY，无法启动真实模型评测，请切换至内置确定性模拟模式或先配置 Gemini 凭据");
        }

        String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(rawBaseUrl);
        validator.validateProviderAndUrlConsistency(AgentModelProvider.OPENAI_COMPATIBLE, normalizedBaseUrl);
        String origin = validator.normalizeOrigin(normalizedBaseUrl);
        String normalizedModel = validator.validateAndNormalizeModelName(rawModel);
        String fp = (crypto != null && crypto.isMasterKeyConfigured()) ? crypto.fingerprint(effectiveKey) : null;

        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                normalizedBaseUrl,
                normalizedModel,
                effectiveKey,
                fp,
                origin,
                null,
                null,
                0,
                AgentModelConfigSource.ENV);
    }

    private ResolvedAgentModelConfig validateResolvedConfig(ResolvedAgentModelConfig config) {
        String normalizedBaseUrl = validator.validateAndNormalizeBaseUrl(config.baseUrl());
        validator.validateProviderAndUrlConsistency(config.provider(), normalizedBaseUrl);
        String normalizedModel = validator.validateAndNormalizeModelName(config.modelName());
        if (!isGeminiModelName(normalizedModel)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(),
                    "真实模型评测仅支持 Gemini 模型，当前解析到非 Gemini 模型: " + normalizedModel);
        }
        return withModelName(config, normalizedModel);
    }

    private void enforceGeminiOnlyModel(EvalArmConfig armConfig) {
        if (armConfig == null || armConfig.getModelName() == null || armConfig.getModelName().isBlank()) {
            return;
        }
        String normalized = validator.validateAndNormalizeModelName(armConfig.getModelName());
        if (!isGeminiModelName(normalized)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(),
                    "真实模型评测仅支持 Gemini 模型族（禁止非 Gemini 模型: " + normalized + "）");
        }
    }

    private static String resolveArmModelName(
            String roleCode,
            String orchestration,
            boolean tieringEnabled,
            EvalArmConfig armConfig,
            ResolvedAgentModelConfig baseConfig) {
        if (armConfig != null && armConfig.getModelName() != null && !armConfig.getModelName().isBlank()) {
            return armConfig.getModelName().trim();
        }
        if (tieringEnabled) {
            if ("l2".equals(orchestration)) {
                return "STUDENT".equalsIgnoreCase(roleCode) ? "gemini-2.5-flash" : "gemini-2.5-pro";
            }
            return "gemini-2.5-flash";
        }
        return isGeminiModelName(baseConfig.modelName()) ? baseConfig.modelName() : DEFAULT_GEMINI_MODEL;
    }

    private static ResolvedAgentModelConfig withModelName(ResolvedAgentModelConfig base, String modelName) {
        if (Objects.equals(base.modelName(), modelName)) {
            return base;
        }
        return new ResolvedAgentModelConfig(
                base.scope(),
                base.provider(),
                base.baseUrl(),
                modelName,
                base.apiKey(),
                base.apiKeyFingerprint(),
                base.apiKeyBoundOrigin(),
                base.globalRevision(),
                base.roleRevision(),
                base.keyVersion(),
                base.source());
    }

    private static boolean isGeminiConfig(ResolvedAgentModelConfig config) {
        if (config == null || config.apiKey() == null || config.apiKey().isBlank()) {
            return false;
        }
        return isGeminiModelName(config.modelName()) || isGeminiUrl(config.baseUrl());
    }

    static boolean isGeminiModelName(String modelName) {
        return modelName != null && modelName.toLowerCase(Locale.ROOT).contains("gemini");
    }

    private static boolean isGeminiUrl(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).contains("generativelanguage.googleapis.com");
    }

    private static String normalizeOrchestration(String orchestration) {
        return orchestration != null && "supervisor".equalsIgnoreCase(orchestration.trim())
                ? "supervisor"
                : "l2";
    }

    private static String resolveTierLevel(String modelName) {
        String lower = modelName == null ? "" : modelName.toLowerCase(Locale.ROOT);
        if (lower.contains("flash-lite")) {
            return "LIGHT";
        }
        if (lower.contains("pro")) {
            return "FLAGSHIP";
        }
        return "STANDARD";
    }

    private static UsageStats extractUsage(Prompt prompt, ChatResponse response, String outputText) {
        Usage usage = (response != null && response.getMetadata() != null)
                ? response.getMetadata().getUsage()
                : null;
        if (usage != null && !(usage instanceof EmptyUsage)) {
            long in = usage.getPromptTokens() == null ? 0L : Math.max(0L, usage.getPromptTokens());
            long out = usage.getCompletionTokens() == null ? 0L : Math.max(0L, usage.getCompletionTokens());
            if (in > 0 || out > 0) {
                Long cached = extractCachedTokens(usage);
                return new UsageStats(in, out, cached, "PROVIDER");
            }
        }
        long estIn = prompt == null ? 0L : TOKEN_COUNTER.countTokens(prompt.getInstructions());
        long estOut = (outputText == null || outputText.isEmpty())
                ? 0L
                : TOKEN_COUNTER.countTokens(List.of(new AssistantMessage(outputText)));
        return new UsageStats(estIn, estOut, null, "ESTIMATE");
    }

    private static Long extractCachedTokens(Usage usage) {
        Object nativeUsage = usage.getNativeUsage();
        if (nativeUsage instanceof Map<?, ?> map) {
            Object direct = map.get("cached_tokens") != null ? map.get("cached_tokens") : map.get("cachedTokens");
            if (direct instanceof Number n && n.longValue() >= 0) {
                return n.longValue();
            }
            Object details = map.get("prompt_tokens_details") != null
                    ? map.get("prompt_tokens_details")
                    : map.get("promptTokensDetails");
            if (details instanceof Map<?, ?> detailsMap) {
                Object nested = detailsMap.get("cached_tokens") != null
                        ? detailsMap.get("cached_tokens")
                        : detailsMap.get("cachedTokens");
                if (nested instanceof Number n && n.longValue() >= 0) {
                    return n.longValue();
                }
            }
        }
        return null;
    }

    private static String trimToNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private record UsageStats(long inputTokens, long outputTokens, Long cachedTokens, String usageSource) {
    }
}
