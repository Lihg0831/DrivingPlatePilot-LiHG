package com.jiakao.ydt.evalarena.spi;

import com.jiakao.ydt.finops.service.FinopsUsageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Eval Arena 费用估算与 FinOps 账本计量适配器。
 *
 * <p>当 {@link FinopsUsageService} 存在时优先委托其定价表与账本记账；
 * 在纯单测或精简容器下自动回退至内置 Gemini 分级单价表。</p>
 */
@Slf4j
@Component
public class GeminiCostEstimator {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    private final ObjectProvider<FinopsUsageService> finopsUsageServiceProvider;

    @Autowired
    public GeminiCostEstimator(ObjectProvider<FinopsUsageService> finopsUsageServiceProvider) {
        this.finopsUsageServiceProvider = finopsUsageServiceProvider;
    }

    public BigDecimal estimateCostYuan(
            String modelName,
            long inputTokens,
            long outputTokens,
            Long cachedTokens) {
        FinopsUsageService finops = finopsUsageServiceProvider == null
                ? null
                : finopsUsageServiceProvider.getIfAvailable();
        if (finops != null) {
            try {
                BigDecimal cost = finops.estimateCostYuan(modelName, inputTokens, outputTokens, cachedTokens);
                if (cost != null) {
                    return cost.setScale(6, RoundingMode.HALF_UP);
                }
            } catch (Exception ex) {
                log.debug("FinopsUsageService.estimateCostYuan fallback to built-in Gemini rates: {}", ex.getMessage());
            }
        }
        return builtinEstimateCostYuan(modelName, inputTokens, outputTokens, cachedTokens);
    }

    public void recordLiveUsage(
            Long operatorUserId,
            String providerType,
            String modelName,
            String tierLevel,
            boolean tieringEnabled,
            long inputTokens,
            long outputTokens,
            Long cachedTokens,
            String usageSource,
            long durationMs) {
        FinopsUsageService finops = finopsUsageServiceProvider == null
                ? null
                : finopsUsageServiceProvider.getIfAvailable();
        if (finops == null) {
            return;
        }
        try {
            finops.recordCall(
                    "ADMIN",
                    operatorUserId,
                    null,
                    "EVAL_ARENA",
                    null,
                    providerType,
                    modelName,
                    tierLevel,
                    tieringEnabled,
                    inputTokens,
                    outputTokens,
                    cachedTokens,
                    usageSource,
                    durationMs);
        } catch (Exception ex) {
            log.warn("Eval Arena FinOps 记账失败（忽略以免中断评测）: {}", ex.getMessage());
        }
    }

    /**
     * 内置只读 Gemini 单价表（元 / 百万 Token，与 SPEC §3.1.4 对齐）。
     */
    static BigDecimal builtinEstimateCostYuan(
            String modelName,
            long inputTokens,
            long outputTokens,
            Long cachedTokens) {
        String normalized = modelName == null ? "" : modelName.trim().toLowerCase(Locale.ROOT);
        BigDecimal inRate;
        BigDecimal outRate;
        BigDecimal cachedRate;
        if (normalized.contains("flash-lite") || normalized.contains("2.0-flash")) {
            inRate = new BigDecimal("0.70");
            outRate = new BigDecimal("2.80");
            cachedRate = new BigDecimal("0.175");
        } else if (normalized.contains("pro")) {
            inRate = new BigDecimal("8.75");
            outRate = new BigDecimal("70.00");
            cachedRate = new BigDecimal("2.1875");
        } else if (normalized.contains("flash")) {
            inRate = new BigDecimal("2.10");
            outRate = new BigDecimal("17.50");
            cachedRate = new BigDecimal("0.525");
        } else {
            inRate = new BigDecimal("1.50");
            outRate = new BigDecimal("6.00");
            cachedRate = new BigDecimal("0.375");
        }

        long safeCached = cachedTokens == null ? 0L : Math.max(0L, Math.min(inputTokens, cachedTokens));
        long nonCachedInput = Math.max(0L, inputTokens - safeCached);
        long safeOutput = Math.max(0L, outputTokens);

        BigDecimal inputCost = BigDecimal.valueOf(nonCachedInput)
                .multiply(inRate)
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal cachedCost = BigDecimal.valueOf(safeCached)
                .multiply(cachedRate)
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal outputCost = BigDecimal.valueOf(safeOutput)
                .multiply(outRate)
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        return inputCost.add(cachedCost).add(outputCost).setScale(6, RoundingMode.HALF_UP);
    }
}
