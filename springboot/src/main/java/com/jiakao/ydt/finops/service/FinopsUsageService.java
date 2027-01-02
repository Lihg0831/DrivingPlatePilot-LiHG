package com.jiakao.ydt.finops.service;

import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.dto.FinopsConfigUpdateRequest;
import com.jiakao.ydt.finops.dto.FinopsConfigVO;
import com.jiakao.ydt.finops.dto.FinopsOverviewVO;
import com.jiakao.ydt.finops.dto.ModelPricingUpsertRequest;
import com.jiakao.ydt.finops.dto.ModelPricingVO;
import com.jiakao.ydt.finops.entity.BizAiUsageLedger;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.entity.SysAiModelPricing;
import com.jiakao.ydt.finops.mapper.BizAiUsageLedgerMapper;
import com.jiakao.ydt.finops.mapper.SysAiFinopsConfigMapper;
import com.jiakao.ydt.finops.mapper.SysAiModelPricingMapper;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.observability.AiObservabilityMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * AI FinOps 成本计量、单价表、全局路由/预算配置与看板聚合核心服务（SPEC §3.1.4）。
 */
@Slf4j
@Service
public class FinopsUsageService {

    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    public static final String CONFIG_KEY_GLOBAL = "GLOBAL";
    public static final String USAGE_PROVIDER = "PROVIDER";
    public static final String USAGE_ESTIMATE = "ESTIMATE";
    public static final String USAGE_MIXED = "MIXED";

    private static final long CACHE_TTL_MS = 10_000L;
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");
    private static final BigDecimal MIN_SOFT_WARN_RATIO = new BigDecimal("0.1000");
    private static final BigDecimal MAX_SOFT_WARN_RATIO = new BigDecimal("0.9900");
    private static final TokenCounter TOKEN_COUNTER = TokenCounter.approximateMsgCounter();
    private static final Set<String> VALID_PRICING_TIERS = Set.of(
            FinopsTierLevel.LIGHT.name(),
            FinopsTierLevel.STANDARD.name(),
            FinopsTierLevel.FLAGSHIP.name(),
            FinopsTierLevel.EMBEDDING.name(),
            FinopsTierLevel.CUSTOM.name());

    private static final List<BuiltinPricing> BUILTIN_PRICINGS = List.of(
            new BuiltinPricing("qwen-turbo", "Qwen Turbo", "LIGHT",
                    new BigDecimal("0.3000"), new BigDecimal("0.6000"), BigDecimal.ZERO, "通义千问轻量分级默认单价"),
            new BuiltinPricing("qwen-plus", "Qwen Plus", "STANDARD",
                    new BigDecimal("0.8000"), new BigDecimal("2.0000"), BigDecimal.ZERO, "通义千问标准分级默认单价"),
            new BuiltinPricing("qwen-max", "Qwen Max", "FLAGSHIP",
                    new BigDecimal("2.4000"), new BigDecimal("9.6000"), BigDecimal.ZERO, "通义千问旗舰分级默认单价"),
            new BuiltinPricing("qwen-long", "Qwen Long", "LIGHT",
                    new BigDecimal("0.5000"), new BigDecimal("2.0000"), BigDecimal.ZERO, "通义千问长文本兼容单价"),
            new BuiltinPricing("deepseek-chat", "DeepSeek Chat", "STANDARD",
                    new BigDecimal("2.0000"), new BigDecimal("8.0000"), new BigDecimal("0.5000"), "DeepSeek 标准兼容单价"),
            new BuiltinPricing("deepseek-reasoner", "DeepSeek Reasoner", "FLAGSHIP",
                    new BigDecimal("4.0000"), new BigDecimal("16.0000"), new BigDecimal("1.0000"), "DeepSeek 旗舰推理单价"),
            new BuiltinPricing("gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite", "LIGHT",
                    new BigDecimal("0.7000"), new BigDecimal("2.8000"), new BigDecimal("0.1750"), "Gemini 轻量兼容单价"),
            new BuiltinPricing("gemini-2.5-flash", "Gemini 2.5 Flash", "STANDARD",
                    new BigDecimal("2.1000"), new BigDecimal("17.5000"), new BigDecimal("0.5250"), "Gemini 标准兼容单价"),
            new BuiltinPricing("gemini-2.5-pro", "Gemini 2.5 Pro", "FLAGSHIP",
                    new BigDecimal("8.7500"), new BigDecimal("70.0000"), new BigDecimal("2.1875"), "Gemini 旗舰兼容单价"),
            new BuiltinPricing("gemini-2.0-flash", "Gemini 2.0 Flash", "LIGHT",
                    new BigDecimal("0.7000"), new BigDecimal("2.8000"), new BigDecimal("0.1750"), "Gemini 轻量兼容单价"),
            new BuiltinPricing("text-embedding-v4", "Text Embedding v4", "EMBEDDING",
                    new BigDecimal("0.5000"), BigDecimal.ZERO, BigDecimal.ZERO, "向量化默认单价"),
            new BuiltinPricing("default", "通用兜底单价", "STANDARD",
                    new BigDecimal("1.5000"), new BigDecimal("6.0000"), BigDecimal.ZERO, "未匹配模型兜底单价")
    );

    private final FinopsProperties finopsProperties;
    private final SysAiFinopsConfigMapper configMapper;
    private final SysAiModelPricingMapper pricingMapper;
    private final BizAiUsageLedgerMapper ledgerMapper;
    private final Clock clock;
    @Autowired(required = false)
    private AiObservabilityMetrics observabilityMetrics;

    private volatile CachedConfig cachedConfig;
    private volatile CachedPricings cachedPricings;
    private volatile CachedSpent cachedSpent;

    @Autowired
    public FinopsUsageService(
            FinopsProperties finopsProperties,
            SysAiFinopsConfigMapper configMapper,
            SysAiModelPricingMapper pricingMapper,
            BizAiUsageLedgerMapper ledgerMapper) {
        this(finopsProperties, configMapper, pricingMapper, ledgerMapper, Clock.system(SHANGHAI_ZONE));
    }

    public FinopsUsageService(
            FinopsProperties finopsProperties,
            SysAiFinopsConfigMapper configMapper,
            SysAiModelPricingMapper pricingMapper,
            BizAiUsageLedgerMapper ledgerMapper,
            Clock clock) {
        this.finopsProperties = Objects.requireNonNull(finopsProperties, "finopsProperties");
        this.configMapper = Objects.requireNonNull(configMapper, "configMapper");
        this.pricingMapper = Objects.requireNonNull(pricingMapper, "pricingMapper");
        this.ledgerMapper = Objects.requireNonNull(ledgerMapper, "ledgerMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    /**
     * 按配置单价表（精确匹配 > 最长前缀匹配 > default > 内置只读单价表）估算费用（元）。
     */
    public BigDecimal estimateCostYuan(String modelName, long inputTokens, long outputTokens, Long cachedTokens) {
        long safeInput = Math.max(0L, inputTokens);
        long safeOutput = Math.max(0L, outputTokens);
        long safeCached = cachedTokens == null ? 0L : Math.min(safeInput, Math.max(0L, cachedTokens));
        long uncachedInput = Math.max(0L, safeInput - safeCached);

        EffectivePrice price = resolveEffectivePrice(modelName);
        BigDecimal inputCost = BigDecimal.valueOf(uncachedInput)
                .multiply(price.inputPer1m())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal cachedCost = BigDecimal.valueOf(safeCached)
                .multiply(price.cachedPer1m())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal outputCost = BigDecimal.valueOf(safeOutput)
                .multiply(price.outputPer1m())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        return inputCost.add(cachedCost).add(outputCost).setScale(6, RoundingMode.HALF_UP);
    }

    /**
     * 写入一条正常调用 Token 与费用账本记录（供全部业务服务及 M3 Eval Arena 调用）。
     */
    public void recordCall(
            String roleCode,
            Long userId,
            Long schoolId,
            String featureCode,
            Long runId,
            String providerType,
            String modelName,
            String tierLevel,
            boolean routedByTiering,
            long inputTokens,
            long outputTokens,
            Long cachedTokens,
            String usageSource,
            Long durationMs) {
        if (!finopsProperties.isEnabled()) {
            return;
        }
        long safeInput = Math.max(0L, inputTokens);
        long safeOutput = Math.max(0L, outputTokens);
        Long safeCached = cachedTokens == null ? null : Math.max(0L, cachedTokens);
        String normModel = normalizeModelName(modelName);
        BigDecimal costYuan = estimateCostYuan(normModel, safeInput, safeOutput, safeCached);

        BizAiUsageLedger row = new BizAiUsageLedger();
        row.setLedgerDate(todayShanghai());
        row.setUserId(userId);
        row.setRoleCode(FinopsFeatureCode.normalizeRole(roleCode));
        row.setSchoolId(schoolId);
        row.setFeatureCode(FinopsFeatureCode.normalizeFeature(featureCode));
        row.setRunId(runId);
        row.setProviderType(normalizeProviderType(providerType));
        row.setModelName(normModel);
        row.setTierLevel(normalizeTierLevel(tierLevel, row.getFeatureCode()));
        row.setRoutedByTiering(routedByTiering ? 1 : 0);
        row.setInputTokens(safeInput);
        row.setOutputTokens(safeOutput);
        row.setCachedTokens(safeCached);
        row.setUsageSource(normalizeUsageSource(usageSource));
        row.setEstimatedCostYuan(costYuan);
        row.setBudgetBlocked(0);
        row.setDurationMs(durationMs == null ? null : Math.max(0L, durationMs));
        row.setCreateTime(nowShanghai());

        if (observabilityMetrics != null) {
            observabilityMetrics.recordLlmTokens(
                    row.getFeatureCode(), normModel, row.getUsageSource(), safeInput, safeOutput, safeCached);
        }

        try {
            ledgerMapper.insert(row);
            cachedSpent = null;
        } catch (RuntimeException ex) {
            log.warn("finops_ledger_insert_failed feature={} model={} errorType={}",
                    row.getFeatureCode(), row.getModelName(), ex.getClass().getSimpleName());
        }
    }

    /**
     * 写入一条预算硬熔断拦截审计行（{@code budget_blocked=1, tokens=0, cost=0}）。
     */
    public void recordBlockedCall(
            String roleCode,
            Long userId,
            Long schoolId,
            String featureCode,
            Long runId,
            String providerType,
            String modelName,
            String tierLevel) {
        if (!finopsProperties.isEnabled()) {
            return;
        }
        BizAiUsageLedger row = new BizAiUsageLedger();
        row.setLedgerDate(todayShanghai());
        row.setUserId(userId);
        row.setRoleCode(FinopsFeatureCode.normalizeRole(roleCode));
        row.setSchoolId(schoolId);
        row.setFeatureCode(FinopsFeatureCode.normalizeFeature(featureCode));
        row.setRunId(runId);
        row.setProviderType(normalizeProviderType(providerType));
        row.setModelName(normalizeModelName(modelName));
        row.setTierLevel(normalizeTierLevel(tierLevel, row.getFeatureCode()));
        row.setRoutedByTiering(0);
        row.setInputTokens(0L);
        row.setOutputTokens(0L);
        row.setCachedTokens(null);
        row.setUsageSource(USAGE_ESTIMATE);
        row.setEstimatedCostYuan(BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP));
        row.setBudgetBlocked(1);
        row.setDurationMs(0L);
        row.setCreateTime(nowShanghai());

        try {
            ledgerMapper.insert(row);
        } catch (RuntimeException ex) {
            log.warn("finops_blocked_ledger_insert_failed feature={} errorType={}",
                    row.getFeatureCode(), ex.getClass().getSimpleName());
        }
    }

    /**
     * 从 Spring AI {@link ChatResponse} 自动提取 {@code PROVIDER} 或 {@code ESTIMATE} Token 并记账。
     */
    public void recordChatCall(
            String roleCode,
            Long userId,
            Long schoolId,
            String featureCode,
            Long runId,
            @Nullable ResolvedAgentModelConfig effectiveConfig,
            @Nullable ResolvedAgentModelConfig baseConfig,
            String tierLevel,
            @Nullable Prompt prompt,
            @Nullable ChatResponse response,
            @Nullable String fallbackOutputText,
            long durationMs) {
        if (!finopsProperties.isEnabled()) {
            return;
        }
        String modelName = effectiveConfig != null ? effectiveConfig.modelName()
                : (baseConfig != null ? baseConfig.modelName() : "default");
        String providerType = effectiveConfig != null && effectiveConfig.provider() != null
                ? effectiveConfig.provider().name()
                : "OPENAI_COMPATIBLE";
        boolean routed = effectiveConfig != null && baseConfig != null
                && !Objects.equals(effectiveConfig.modelName(), baseConfig.modelName());

        Usage usage = extractUsage(response);
        int reportedPrompt = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
        int reportedCompletion = usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();

        long inputTokens;
        long outputTokens;
        Long cachedTokens = null;
        String usageSource;
        if (reportedPrompt > 0 || reportedCompletion > 0) {
            inputTokens = Math.max(0, reportedPrompt);
            outputTokens = Math.max(0, reportedCompletion);
            Integer cached = extractCachedTokens(usage);
            cachedTokens = cached == null ? null : cached.longValue();
            usageSource = USAGE_PROVIDER;
        } else {
            inputTokens = prompt == null || prompt.getInstructions() == null
                    ? 0L : TOKEN_COUNTER.countTokens(prompt.getInstructions());
            String text = extractText(response);
            if ((text == null || text.isEmpty()) && fallbackOutputText != null) {
                text = fallbackOutputText;
            }
            outputTokens = (text == null || text.isEmpty())
                    ? 0L : TOKEN_COUNTER.countTokens(List.of(new AssistantMessage(text)));
            usageSource = USAGE_ESTIMATE;
        }

        recordCall(
                roleCode,
                userId,
                schoolId,
                featureCode,
                runId,
                providerType,
                modelName,
                tierLevel,
                routed,
                inputTokens,
                outputTokens,
                cachedTokens,
                usageSource,
                durationMs);
    }

    public void recordStreamCall(
            String roleCode,
            Long userId,
            Long schoolId,
            String featureCode,
            Long runId,
            @Nullable ResolvedAgentModelConfig effectiveConfig,
            @Nullable ResolvedAgentModelConfig baseConfig,
            String tierLevel,
            @Nullable Prompt prompt,
            @Nullable Usage usage,
            @Nullable String outputText,
            long durationMs) {
        if (!finopsProperties.isEnabled()) {
            return;
        }
        String modelName = effectiveConfig != null ? effectiveConfig.modelName()
                : (baseConfig != null ? baseConfig.modelName() : "default");
        String providerType = effectiveConfig != null && effectiveConfig.provider() != null
                ? effectiveConfig.provider().name()
                : "OPENAI_COMPATIBLE";
        boolean routed = effectiveConfig != null && baseConfig != null
                && !Objects.equals(effectiveConfig.modelName(), baseConfig.modelName());

        int reportedPrompt = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
        int reportedCompletion = usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();

        long inputTokens;
        long outputTokens;
        Long cachedTokens = null;
        String usageSource;
        if (reportedPrompt > 0 || reportedCompletion > 0) {
            inputTokens = Math.max(0, reportedPrompt);
            outputTokens = Math.max(0, reportedCompletion);
            Integer cached = extractCachedTokens(usage);
            cachedTokens = cached == null ? null : cached.longValue();
            usageSource = USAGE_PROVIDER;
        } else {
            inputTokens = prompt == null || prompt.getInstructions() == null
                    ? 0L : TOKEN_COUNTER.countTokens(prompt.getInstructions());
            outputTokens = (outputText == null || outputText.isEmpty())
                    ? 0L : TOKEN_COUNTER.countTokens(List.of(new AssistantMessage(outputText)));
            usageSource = USAGE_ESTIMATE;
        }

        recordCall(
                roleCode,
                userId,
                schoolId,
                featureCode,
                runId,
                providerType,
                modelName,
                tierLevel,
                routed,
                inputTokens,
                outputTokens,
                cachedTokens,
                usageSource,
                durationMs);
    }

    public static int estimateTextTokens(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return TOKEN_COUNTER.countTokens(List.of(new AssistantMessage(text)));
    }

    public SpentSnapshot currentSpentSnapshot() {
        long nowMs = clock.millis();
        LocalDate today = todayShanghai();
        CachedSpent current = cachedSpent;
        if (current != null && current.date().equals(today) && (nowMs - current.cachedAtMs()) < CACHE_TTL_MS) {
            return current.snapshot();
        }
        LocalDate monthStart = today.withDayOfMonth(1);
        BigDecimal daily = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);
        BigDecimal monthly = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);
        try {
            daily = nonNullCost(ledgerMapper.sumCostBetween(today, today));
            monthly = nonNullCost(ledgerMapper.sumCostBetween(monthStart, today));
            SpentSnapshot snapshot = new SpentSnapshot(today, daily, monthly);
            cachedSpent = new CachedSpent(today, nowMs, snapshot);
            return snapshot;
        } catch (RuntimeException ex) {
            log.warn("finops_spent_snapshot_fallback errorType={}", ex.getClass().getSimpleName());
            return new SpentSnapshot(today, daily, monthly);
        }
    }

    public SysAiFinopsConfig getActiveConfigEntity() {
        long nowMs = clock.millis();
        CachedConfig current = cachedConfig;
        if (current != null && (nowMs - current.cachedAtMs()) < CACHE_TTL_MS) {
            return current.config();
        }
        SysAiFinopsConfig row = null;
        try {
            row = configMapper.selectOne(new LambdaQueryWrapper<SysAiFinopsConfig>()
                    .eq(SysAiFinopsConfig::getConfigKey, CONFIG_KEY_GLOBAL)
                    .last("LIMIT 1"));
        } catch (RuntimeException ex) {
            log.warn("finops_config_read_fallback errorType={}", ex.getClass().getSimpleName());
        }
        SysAiFinopsConfig effective = row != null ? row : buildDefaultConfigEntity();
        cachedConfig = new CachedConfig(nowMs, effective);
        return effective;
    }

    public FinopsConfigVO getConfig() {
        return toConfigVo(getActiveConfigEntity());
    }

    public FinopsConfigVO updateConfig(Long adminUserId, FinopsConfigUpdateRequest req) {
        if (req == null) {
            throw new BusinessException(400, "配置参数不能为空");
        }
        SysAiFinopsConfig existing = configMapper.selectOne(new LambdaQueryWrapper<SysAiFinopsConfig>()
                .eq(SysAiFinopsConfig::getConfigKey, CONFIG_KEY_GLOBAL)
                .last("LIMIT 1"));
        SysAiFinopsConfig target = existing != null ? existing : buildDefaultConfigEntity();

        boolean tieringEnabled = req.getTieringEnabled() != null
                ? req.getTieringEnabled() : target.isTieringEnabledFlag();
        boolean geminiOnlyGuard = req.getGeminiOnlyGuard() != null
                ? req.getGeminiOnlyGuard() : target.isGeminiOnlyGuardFlag();
        String lightModel = resolveModelInput(req.getLightModelName(), target.getLightModelName());
        String standardModel = resolveModelInput(req.getStandardModelName(), target.getStandardModelName());
        String flagshipModel = resolveModelInput(req.getFlagshipModelName(), target.getFlagshipModelName());

        if (geminiOnlyGuard) {
            assertSameFamilyModels(lightModel, standardModel, flagshipModel);
        }

        BigDecimal dailyBudget = req.getDailyBudgetYuan() != null
                ? normalizeBudget(req.getDailyBudgetYuan(), "每日预算")
                : target.getDailyBudgetYuan();
        BigDecimal monthlyBudget = req.getMonthlyBudgetYuan() != null
                ? normalizeBudget(req.getMonthlyBudgetYuan(), "每月预算")
                : target.getMonthlyBudgetYuan();
        BigDecimal warnRatio = req.getSoftWarnRatio() != null
                ? validateSoftWarnRatio(req.getSoftWarnRatio())
                : target.getSoftWarnRatio();
        boolean hardCircuit = req.getHardCircuitEnabled() != null
                ? req.getHardCircuitEnabled() : target.isHardCircuitEnabledFlag();

        LocalDateTime now = nowShanghai();
        target.setConfigKey(CONFIG_KEY_GLOBAL);
        target.setTieringEnabled(tieringEnabled ? 1 : 0);
        target.setGeminiOnlyGuard(geminiOnlyGuard ? 1 : 0);
        target.setLightModelName(lightModel);
        target.setStandardModelName(standardModel);
        target.setFlagshipModelName(flagshipModel);
        target.setDailyBudgetYuan(dailyBudget);
        target.setMonthlyBudgetYuan(monthlyBudget);
        target.setSoftWarnRatio(warnRatio);
        target.setHardCircuitEnabled(hardCircuit ? 1 : 0);
        target.setUpdatedBy(adminUserId);
        target.setUpdateTime(now);

        if (target.getId() == null) {
            target.setCreateTime(now);
            configMapper.insert(target);
        } else {
            configMapper.updateById(target);
        }
        cachedConfig = null;
        return toConfigVo(target);
    }

    public ModelPricingVO upsertPricing(Long adminUserId, ModelPricingUpsertRequest req) {
        if (req == null || req.getModelPattern() == null || req.getModelPattern().isBlank()) {
            throw new BusinessException(400, "模型匹配模式不能为空");
        }
        String pattern = req.getModelPattern().trim();
        if (pattern.length() > 128) {
            throw new BusinessException(400, "模型匹配模式不能超过 128 字符");
        }
        String displayName = (req.getDisplayName() == null || req.getDisplayName().isBlank())
                ? pattern : req.getDisplayName().trim();
        if (displayName.length() > 128) {
            displayName = displayName.substring(0, 128);
        }
        String tierLevel = (req.getTierLevel() == null || req.getTierLevel().isBlank())
                ? FinopsTierLevel.STANDARD.name()
                : req.getTierLevel().trim().toUpperCase(Locale.ROOT);
        if (!VALID_PRICING_TIERS.contains(tierLevel)) {
            throw new BusinessException(400, "分级必须是 LIGHT/STANDARD/FLAGSHIP/EMBEDDING/CUSTOM 之一");
        }
        BigDecimal inputPrice = validatePrice(req.getInputPricePer1m(), "输入单价");
        BigDecimal outputPrice = validatePrice(req.getOutputPricePer1m(), "输出单价");
        BigDecimal cachedPrice = req.getCachedInputPricePer1m() == null
                ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
                : validatePrice(req.getCachedInputPricePer1m(), "缓存输入单价");
        String currency = (req.getCurrency() == null || req.getCurrency().isBlank())
                ? "CNY" : req.getCurrency().trim().toUpperCase(Locale.ROOT);
        if (currency.length() > 8) {
            currency = currency.substring(0, 8);
        }
        boolean enabled = req.getEnabled() == null || req.getEnabled();
        String remark = req.getRemark() == null ? null : req.getRemark().trim();
        if (remark != null && remark.length() > 255) {
            remark = remark.substring(0, 255);
        }

        SysAiModelPricing target = null;
        if (req.getId() != null) {
            target = pricingMapper.selectById(req.getId());
            if (target == null) {
                throw new BusinessException(404, "单价配置记录不存在");
            }
        } else {
            target = pricingMapper.selectOne(new LambdaQueryWrapper<SysAiModelPricing>()
                    .eq(SysAiModelPricing::getModelPattern, pattern)
                    .last("LIMIT 1"));
        }
        LocalDateTime now = nowShanghai();
        if (target == null) {
            target = new SysAiModelPricing();
            target.setCreateTime(now);
        }
        target.setModelPattern(pattern);
        target.setDisplayName(displayName);
        target.setTierLevel(tierLevel);
        target.setInputPricePer1m(inputPrice);
        target.setOutputPricePer1m(outputPrice);
        target.setCachedInputPricePer1m(cachedPrice);
        target.setCurrency(currency);
        target.setEnabled(enabled ? 1 : 0);
        target.setRemark(remark);
        target.setUpdatedBy(adminUserId);
        target.setUpdateTime(now);

        if (target.getId() == null) {
            pricingMapper.insert(target);
        } else {
            pricingMapper.updateById(target);
        }
        cachedPricings = null;
        return toPricingVo(target, false);
    }

    public void deletePricing(Long adminUserId, Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException(400, "单价 ID 无效");
        }
        SysAiModelPricing existing = pricingMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(404, "单价配置记录不存在");
        }
        pricingMapper.deleteById(id);
        cachedPricings = null;
    }

    public List<ModelPricingVO> listEffectivePricing() {
        List<SysAiModelPricing> dbRows = loadDbPricings();
        Map<String, ModelPricingVO> merged = new LinkedHashMap<>();
        for (SysAiModelPricing row : dbRows) {
            if (row != null && row.getModelPattern() != null) {
                merged.put(row.getModelPattern().toLowerCase(Locale.ROOT), toPricingVo(row, false));
            }
        }
        for (BuiltinPricing bp : BUILTIN_PRICINGS) {
            String key = bp.pattern().toLowerCase(Locale.ROOT);
            merged.putIfAbsent(key, new ModelPricingVO(
                    null,
                    bp.pattern(),
                    bp.displayName(),
                    bp.tierLevel(),
                    bp.inputPrice(),
                    bp.outputPrice(),
                    bp.cachedPrice(),
                    "CNY",
                    true,
                    true,
                    bp.remark(),
                    null));
        }
        return List.copyOf(merged.values());
    }

    public FinopsOverviewVO getOverview(int rawDays) {
        if (rawDays < 1 || rawDays > 365) {
            throw new BusinessException(400, "统计天数必须在 1 到 365 之间");
        }
        LocalDate today = todayShanghai();
        LocalDate startDate = today.minusDays(rawDays - 1L);

        SysAiFinopsConfig cfg = getActiveConfigEntity();
        SpentSnapshot spent = currentSpentSnapshot();
        String budgetStatus = evaluateBudgetStatusLabel(cfg, spent);

        BizAiUsageLedgerMapper.SummaryAgg summary = ledgerMapper.selectWindowSummary(startDate, today);
        long totalCalls = summary == null || summary.getTotalCalls() == null ? 0L : summary.getTotalCalls();
        long allowedCalls = summary == null || summary.getAllowedCalls() == null ? 0L : summary.getAllowedCalls();
        long blockedCalls = summary == null || summary.getBlockedCalls() == null ? 0L : summary.getBlockedCalls();
        long routedCalls = summary == null || summary.getRoutedCalls() == null ? 0L : summary.getRoutedCalls();
        long providerCalls = summary == null || summary.getProviderCalls() == null ? 0L : summary.getProviderCalls();
        long inputTokens = summary == null || summary.getInputTokens() == null ? 0L : summary.getInputTokens();
        long outputTokens = summary == null || summary.getOutputTokens() == null ? 0L : summary.getOutputTokens();
        long cachedTokens = summary == null || summary.getCachedTokens() == null ? 0L : summary.getCachedTokens();
        BigDecimal totalCost = summary == null ? BigDecimal.ZERO : nonNullCost(summary.getCostYuan());
        double providerRatio = allowedCalls <= 0L ? 0.0
                : BigDecimal.valueOf(providerCalls * 100.0 / allowedCalls)
                .setScale(2, RoundingMode.HALF_UP)
                .doubleValue();

        List<BizAiUsageLedgerMapper.DailyAgg> rawDaily = ledgerMapper.selectDailySeries(startDate, today);
        Map<LocalDate, BizAiUsageLedgerMapper.DailyAgg> byDate = new LinkedHashMap<>();
        if (rawDaily != null) {
            for (BizAiUsageLedgerMapper.DailyAgg item : rawDaily) {
                if (item != null && item.getLedgerDate() != null) {
                    byDate.put(item.getLedgerDate(), item);
                }
            }
        }
        List<FinopsOverviewVO.DailyTrendItem> dailySeries = new ArrayList<>(rawDays);
        for (int i = 0; i < rawDays; i++) {
            LocalDate d = startDate.plusDays(i);
            BizAiUsageLedgerMapper.DailyAgg agg = byDate.get(d);
            long calls = agg == null || agg.getCalls() == null ? 0L : agg.getCalls();
            long blocked = agg == null || agg.getBlockedCalls() == null ? 0L : agg.getBlockedCalls();
            long inTok = agg == null || agg.getInputTokens() == null ? 0L : agg.getInputTokens();
            long outTok = agg == null || agg.getOutputTokens() == null ? 0L : agg.getOutputTokens();
            BigDecimal cost = agg == null ? BigDecimal.ZERO : nonNullCost(agg.getCostYuan());
            dailySeries.add(new FinopsOverviewVO.DailyTrendItem(
                    d.toString(), calls, blocked, inTok, outTok, inTok + outTok, cost));
        }

        List<FinopsOverviewVO.DimensionBreakdownItem> roleBreakdown = toBreakdownItems(
                ledgerMapper.selectByRole(startDate, today), true);
        List<FinopsOverviewVO.DimensionBreakdownItem> featureBreakdown = toBreakdownItems(
                ledgerMapper.selectByFeature(startDate, today), false);

        List<BizAiUsageLedgerMapper.ModelAgg> rawModels = ledgerMapper.selectByModel(startDate, today);
        List<FinopsOverviewVO.ModelBreakdownItem> modelBreakdown = new ArrayList<>();
        if (rawModels != null) {
            for (BizAiUsageLedgerMapper.ModelAgg m : rawModels) {
                if (m == null) {
                    continue;
                }
                long inTok = m.getInputTokens() == null ? 0L : m.getInputTokens();
                long outTok = m.getOutputTokens() == null ? 0L : m.getOutputTokens();
                modelBreakdown.add(new FinopsOverviewVO.ModelBreakdownItem(
                        m.getGroupKey(),
                        m.getTierLevel(),
                        m.getCalls() == null ? 0L : m.getCalls(),
                        m.getRoutedCalls() == null ? 0L : m.getRoutedCalls(),
                        inTok,
                        outTok,
                        inTok + outTok,
                        nonNullCost(m.getCostYuan())));
            }
        }

        List<BizAiUsageLedger> latestRows = ledgerMapper.selectList(
                new LambdaQueryWrapper<BizAiUsageLedger>()
                        .orderByDesc(BizAiUsageLedger::getId)
                        .last("LIMIT 30"));
        List<FinopsOverviewVO.LedgerItem> recentRecords = new ArrayList<>();
        if (latestRows != null) {
            for (BizAiUsageLedger row : latestRows) {
                if (row == null) {
                    continue;
                }
                recentRecords.add(new FinopsOverviewVO.LedgerItem(
                        row.getId(),
                        row.getLedgerDate() == null ? "" : row.getLedgerDate().toString(),
                        row.getRoleCode(),
                        row.getFeatureCode(),
                        FinopsFeatureCode.labelOf(row.getFeatureCode()),
                        row.getRunId(),
                        row.getProviderType(),
                        row.getModelName(),
                        row.getTierLevel(),
                        row.getRoutedByTiering() != null && row.getRoutedByTiering() == 1,
                        row.getInputTokens() == null ? 0L : row.getInputTokens(),
                        row.getOutputTokens() == null ? 0L : row.getOutputTokens(),
                        row.getCachedTokens(),
                        row.getUsageSource(),
                        nonNullCost(row.getEstimatedCostYuan()),
                        row.getBudgetBlocked() != null && row.getBudgetBlocked() == 1,
                        row.getDurationMs(),
                        row.getCreateTime()));
            }
        }

        return new FinopsOverviewVO(
                rawDays,
                toConfigVo(cfg),
                budgetStatus,
                spent.dailySpentYuan(),
                spent.monthlySpentYuan(),
                totalCalls,
                allowedCalls,
                blockedCalls,
                routedCalls,
                providerCalls,
                providerRatio,
                inputTokens,
                outputTokens,
                cachedTokens,
                totalCost,
                dailySeries,
                roleBreakdown,
                featureBreakdown,
                modelBreakdown,
                listEffectivePricing(),
                recentRecords);
    }

    private EffectivePrice resolveEffectivePrice(String modelName) {
        String normalized = modelName == null ? "" : modelName.trim().toLowerCase(Locale.ROOT);
        List<SysAiModelPricing> dbRows = loadDbPricings();
        SysAiModelPricing matchedDb = matchDbPricing(normalized, dbRows);
        if (matchedDb != null) {
            return new EffectivePrice(
                    nonNullDecimal(matchedDb.getInputPricePer1m()),
                    nonNullDecimal(matchedDb.getOutputPricePer1m()),
                    nonNullDecimal(matchedDb.getCachedInputPricePer1m()));
        }
        BuiltinPricing matchedBuiltin = matchBuiltinPricing(normalized);
        return new EffectivePrice(
                matchedBuiltin.inputPrice(),
                matchedBuiltin.outputPrice(),
                matchedBuiltin.cachedPrice());
    }

    @Nullable
    private static SysAiModelPricing matchDbPricing(String normalizedModel, List<SysAiModelPricing> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        SysAiModelPricing defaultRow = null;
        SysAiModelPricing prefixRow = null;
        int bestPrefixLen = -1;
        for (SysAiModelPricing row : rows) {
            if (row == null || !row.isEnabledFlag() || row.getModelPattern() == null) {
                continue;
            }
            String pattern = row.getModelPattern().trim().toLowerCase(Locale.ROOT);
            if (pattern.isEmpty()) {
                continue;
            }
            if ("default".equals(pattern)) {
                defaultRow = row;
                continue;
            }
            if (pattern.equals(normalizedModel)) {
                return row;
            }
            if (normalizedModel.startsWith(pattern) && pattern.length() > bestPrefixLen) {
                prefixRow = row;
                bestPrefixLen = pattern.length();
            }
        }
        return prefixRow != null ? prefixRow : defaultRow;
    }

    private static BuiltinPricing matchBuiltinPricing(String normalizedModel) {
        BuiltinPricing defaultBp = BUILTIN_PRICINGS.get(BUILTIN_PRICINGS.size() - 1);
        BuiltinPricing prefixBp = null;
        int bestLen = -1;
        for (BuiltinPricing bp : BUILTIN_PRICINGS) {
            String p = bp.pattern().toLowerCase(Locale.ROOT);
            if ("default".equals(p)) {
                defaultBp = bp;
                continue;
            }
            if (p.equals(normalizedModel)) {
                return bp;
            }
            if (normalizedModel.startsWith(p) && p.length() > bestLen) {
                prefixBp = bp;
                bestLen = p.length();
            }
        }
        return prefixBp != null ? prefixBp : defaultBp;
    }

    private List<SysAiModelPricing> loadDbPricings() {
        long nowMs = clock.millis();
        CachedPricings current = cachedPricings;
        if (current != null && (nowMs - current.cachedAtMs()) < CACHE_TTL_MS) {
            return current.rows();
        }
        List<SysAiModelPricing> rows = List.of();
        try {
            List<SysAiModelPricing> fetched = pricingMapper.selectList(
                    new LambdaQueryWrapper<SysAiModelPricing>()
                            .orderByAsc(SysAiModelPricing::getId));
            if (fetched != null) {
                rows = List.copyOf(fetched);
            }
        } catch (RuntimeException ex) {
            log.warn("finops_pricing_read_fallback errorType={}", ex.getClass().getSimpleName());
        }
        cachedPricings = new CachedPricings(nowMs, rows);
        return rows;
    }

    private SysAiFinopsConfig buildDefaultConfigEntity() {
        FinopsProperties.Tiering t = finopsProperties.getTiering();
        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        cfg.setConfigKey(CONFIG_KEY_GLOBAL);
        cfg.setTieringEnabled(t != null && t.isEnabled() ? 1 : 0);
        cfg.setGeminiOnlyGuard(t == null || t.isGeminiOnlyGuard() ? 1 : 0);
        cfg.setLightModelName(t != null && t.getLightModel() != null && !t.getLightModel().isBlank()
                ? t.getLightModel().trim() : FinopsProperties.DEFAULT_LIGHT_MODEL);
        cfg.setStandardModelName(t != null && t.getStandardModel() != null && !t.getStandardModel().isBlank()
                ? t.getStandardModel().trim() : FinopsProperties.DEFAULT_STANDARD_MODEL);
        cfg.setFlagshipModelName(t != null && t.getFlagshipModel() != null && !t.getFlagshipModel().isBlank()
                ? t.getFlagshipModel().trim() : FinopsProperties.DEFAULT_FLAGSHIP_MODEL);
        cfg.setDailyBudgetYuan(nonNullDecimal(finopsProperties.getDefaultDailyBudgetYuan()));
        cfg.setMonthlyBudgetYuan(nonNullDecimal(finopsProperties.getDefaultMonthlyBudgetYuan()));
        cfg.setSoftWarnRatio(nonNullDecimal(finopsProperties.getDefaultSoftWarnRatio()));
        cfg.setHardCircuitEnabled(finopsProperties.isDefaultHardCircuitEnabled() ? 1 : 0);
        return cfg;
    }

    private FinopsConfigVO toConfigVo(SysAiFinopsConfig cfg) {
        return new FinopsConfigVO(
                finopsProperties.isEnabled(),
                cfg.isTieringEnabledFlag(),
                cfg.isGeminiOnlyGuardFlag(),
                cfg.getLightModelName(),
                cfg.getStandardModelName(),
                cfg.getFlagshipModelName(),
                nonNullDecimal(cfg.getDailyBudgetYuan()),
                nonNullDecimal(cfg.getMonthlyBudgetYuan()),
                nonNullDecimal(cfg.getSoftWarnRatio()),
                cfg.isHardCircuitEnabledFlag(),
                cfg.getUpdateTime());
    }

    private static ModelPricingVO toPricingVo(SysAiModelPricing row, boolean builtinDefault) {
        return new ModelPricingVO(
                row.getId(),
                row.getModelPattern(),
                row.getDisplayName(),
                row.getTierLevel(),
                nonNullDecimal(row.getInputPricePer1m()),
                nonNullDecimal(row.getOutputPricePer1m()),
                nonNullDecimal(row.getCachedInputPricePer1m()),
                row.getCurrency() == null ? "CNY" : row.getCurrency(),
                row.isEnabledFlag(),
                builtinDefault,
                row.getRemark(),
                row.getUpdateTime());
    }

    private static List<FinopsOverviewVO.DimensionBreakdownItem> toBreakdownItems(
            List<BizAiUsageLedgerMapper.GroupAgg> rawList,
            boolean isRole) {
        List<FinopsOverviewVO.DimensionBreakdownItem> out = new ArrayList<>();
        if (rawList == null) {
            return out;
        }
        for (BizAiUsageLedgerMapper.GroupAgg g : rawList) {
            if (g == null) {
                continue;
            }
            String code = g.getGroupKey() == null ? "" : g.getGroupKey();
            String label = isRole ? roleLabelOf(code) : FinopsFeatureCode.labelOf(code);
            long inTok = g.getInputTokens() == null ? 0L : g.getInputTokens();
            long outTok = g.getOutputTokens() == null ? 0L : g.getOutputTokens();
            out.add(new FinopsOverviewVO.DimensionBreakdownItem(
                    code,
                    label,
                    g.getCalls() == null ? 0L : g.getCalls(),
                    g.getBlockedCalls() == null ? 0L : g.getBlockedCalls(),
                    inTok,
                    outTok,
                    inTok + outTok,
                    nonNullCost(g.getCostYuan())));
        }
        return out;
    }

    private static String evaluateBudgetStatusLabel(SysAiFinopsConfig cfg, SpentSnapshot spent) {
        BigDecimal dailyLimit = nonNullDecimal(cfg.getDailyBudgetYuan());
        BigDecimal monthlyLimit = nonNullDecimal(cfg.getMonthlyBudgetYuan());
        BigDecimal warnRatio = nonNullDecimal(cfg.getSoftWarnRatio());

        boolean exceeded = (dailyLimit.compareTo(BigDecimal.ZERO) > 0
                && spent.dailySpentYuan().compareTo(dailyLimit) >= 0)
                || (monthlyLimit.compareTo(BigDecimal.ZERO) > 0
                && spent.monthlySpentYuan().compareTo(monthlyLimit) >= 0);
        if (exceeded && cfg.isHardCircuitEnabledFlag()) {
            return "HARD_BLOCKED";
        }
        if (exceeded) {
            return "SOFT_WARN";
        }
        boolean warned = (dailyLimit.compareTo(BigDecimal.ZERO) > 0
                && spent.dailySpentYuan().compareTo(dailyLimit.multiply(warnRatio)) >= 0)
                || (monthlyLimit.compareTo(BigDecimal.ZERO) > 0
                && spent.monthlySpentYuan().compareTo(monthlyLimit.multiply(warnRatio)) >= 0);
        return warned ? "SOFT_WARN" : "NORMAL";
    }

    private static String resolveModelInput(String candidate, String fallback) {
        String value = (candidate == null || candidate.isBlank()) ? fallback : candidate.trim();
        if (value == null || value.isBlank()) {
            throw new BusinessException(400, "模型名称不能为空");
        }
        if (value.length() > 128) {
            throw new BusinessException(400, "模型名称不能超过 128 字符");
        }
        return value;
    }

    private static void assertSameFamilyModels(String lightModel, String standardModel, String flagshipModel) {
        String lightFamily = FinopsModelTierRouter.detectFamilyFromModelName(lightModel);
        String standardFamily = FinopsModelTierRouter.detectFamilyFromModelName(standardModel);
        String flagshipFamily = FinopsModelTierRouter.detectFamilyFromModelName(flagshipModel);
        if (lightFamily == null || standardFamily == null || flagshipFamily == null
                || !lightFamily.equals(standardFamily) || !lightFamily.equals(flagshipFamily)) {
            throw new BusinessException(400,
                    "已开启同厂商模型族守卫，轻量/标准/旗舰三档模型必须属于同一已识别模型族（如全部为 qwen-*、deepseek-* 或 gemini-*）");
        }
    }

    private static BigDecimal normalizeBudget(BigDecimal value, String label) {
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        if (value.compareTo(new BigDecimal("99999999")) > 0) {
            throw new BusinessException(400, label + "超出允许上限");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal validateSoftWarnRatio(BigDecimal ratio) {
        if (ratio.compareTo(MIN_SOFT_WARN_RATIO) < 0 || ratio.compareTo(MAX_SOFT_WARN_RATIO) > 0) {
            throw new BusinessException(400, "软预警比例必须在 0.1000 到 0.9900 之间");
        }
        return ratio.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal validatePrice(BigDecimal value, String label) {
        if (value == null) {
            throw new BusinessException(400, label + "不能为空");
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(400, label + "不能为负数");
        }
        if (value.compareTo(new BigDecimal("99999999")) > 0) {
            throw new BusinessException(400, label + "超出允许上限");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private static String roleLabelOf(String roleCode) {
        if (roleCode == null) {
            return "系统";
        }
        return switch (roleCode.toUpperCase(Locale.ROOT)) {
            case "GUEST" -> "游客";
            case "STUDENT" -> "学员";
            case "COACH" -> "教练";
            case "SCHOOL" -> "驾校";
            case "ADMIN" -> "管理员";
            default -> "系统";
        };
    }

    private static String normalizeModelName(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return "default";
        }
        String trimmed = modelName.trim();
        return trimmed.length() <= 128 ? trimmed : trimmed.substring(0, 128);
    }

    private static String normalizeProviderType(String providerType) {
        if (providerType == null || providerType.isBlank()) {
            return "OPENAI_COMPATIBLE";
        }
        String upper = providerType.trim().toUpperCase(Locale.ROOT);
        return upper.length() <= 32 ? upper : upper.substring(0, 32);
    }

    private static String normalizeTierLevel(String tierLevel, String featureCode) {
        if (tierLevel != null && !tierLevel.isBlank()) {
            String upper = tierLevel.trim().toUpperCase(Locale.ROOT);
            if (VALID_PRICING_TIERS.contains(upper)) {
                return upper;
            }
        }
        return FinopsFeatureCode.defaultTierFor(featureCode).name();
    }

    private static String normalizeUsageSource(String usageSource) {
        if (usageSource == null || usageSource.isBlank()) {
            return USAGE_ESTIMATE;
        }
        String upper = usageSource.trim().toUpperCase(Locale.ROOT);
        if (USAGE_PROVIDER.equals(upper) || USAGE_ESTIMATE.equals(upper) || USAGE_MIXED.equals(upper)) {
            return upper;
        }
        return USAGE_ESTIMATE;
    }

    private static BigDecimal nonNullDecimal(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal nonNullCost(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP) : v;
    }

    private LocalDate todayShanghai() {
        return LocalDate.now(clock.withZone(SHANGHAI_ZONE));
    }

    private LocalDateTime nowShanghai() {
        return LocalDateTime.now(clock.withZone(SHANGHAI_ZONE));
    }

    @Nullable
    private static Usage extractUsage(@Nullable ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return null;
        }
        Usage usage = response.getMetadata().getUsage();
        return usage instanceof EmptyUsage ? null : usage;
    }

    private static String extractText(@Nullable ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    @Nullable
    public static Integer extractCachedTokens(@Nullable Usage usage) {
        if (usage == null) {
            return null;
        }
        Object nativeUsage = usage.getNativeUsage();
        if (nativeUsage == null) {
            return null;
        }
        if (nativeUsage instanceof Map<?, ?> map) {
            Integer direct = asNonNegativeInt(firstNonNull(map.get("cached_tokens"), map.get("cachedTokens")));
            if (direct != null) {
                return direct;
            }
            Object details = firstNonNull(
                    map.get("prompt_tokens_details"),
                    map.get("promptTokensDetails"),
                    map.get("input_tokens_details"));
            if (details instanceof Map<?, ?> detailsMap) {
                return asNonNegativeInt(firstNonNull(
                        detailsMap.get("cached_tokens"), detailsMap.get("cachedTokens")));
            }
            return extractPojoCachedTokens(details);
        }
        return extractPojoCachedTokens(nativeUsage);
    }

    @Nullable
    private static Integer extractPojoCachedTokens(@Nullable Object target) {
        if (target == null) {
            return null;
        }
        Integer direct = asNonNegativeInt(invokeObjectAccessor(
                target, "getCachedTokens", "cachedTokens", "getCached_tokens"));
        if (direct != null) {
            return direct;
        }
        Object details = invokeObjectAccessor(
                target, "getPromptTokensDetails", "promptTokensDetails",
                "getInputTokensDetails", "inputTokensDetails");
        if (details instanceof Map<?, ?> detailsMap) {
            return asNonNegativeInt(firstNonNull(
                    detailsMap.get("cached_tokens"), detailsMap.get("cachedTokens")));
        }
        if (details != null) {
            return asNonNegativeInt(invokeObjectAccessor(
                    details, "getCachedTokens", "cachedTokens", "getCached_tokens"));
        }
        return null;
    }

    @Nullable
    private static Object invokeObjectAccessor(Object target, String... methodNames) {
        for (String name : methodNames) {
            try {
                Method m = target.getClass().getMethod(name);
                m.setAccessible(true);
                Object result = m.invoke(target);
                if (result != null) {
                    return result;
                }
            } catch (ReflectiveOperationException ignored) {
                // Ignore absent accessors
            }
        }
        return null;
    }

    @Nullable
    private static Object firstNonNull(Object... candidates) {
        for (Object c : candidates) {
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    @Nullable
    private static Integer asNonNegativeInt(@Nullable Object value) {
        if (value instanceof Number num) {
            int v = num.intValue();
            return v >= 0 ? v : null;
        }
        return null;
    }

    public record SpentSnapshot(LocalDate date, BigDecimal dailySpentYuan, BigDecimal monthlySpentYuan) {
    }

    private record EffectivePrice(BigDecimal inputPer1m, BigDecimal outputPer1m, BigDecimal cachedPer1m) {
    }

    private record BuiltinPricing(
            String pattern,
            String displayName,
            String tierLevel,
            BigDecimal inputPrice,
            BigDecimal outputPrice,
            BigDecimal cachedPrice,
            String remark) {
    }

    private record CachedConfig(long cachedAtMs, SysAiFinopsConfig config) {
    }

    private record CachedPricings(long cachedAtMs, List<SysAiModelPricing> rows) {
    }

    private record CachedSpent(LocalDate date, long cachedAtMs, SpentSnapshot snapshot) {
    }
}
