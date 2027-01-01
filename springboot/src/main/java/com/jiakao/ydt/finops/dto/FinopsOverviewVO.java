package com.jiakao.ydt.finops.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record FinopsOverviewVO(
        int days,
        FinopsConfigVO config,
        String budgetStatus,
        BigDecimal dailySpentYuan,
        BigDecimal monthlySpentYuan,
        long totalCalls,
        long allowedCalls,
        long blockedCalls,
        long routedCalls,
        long providerCalls,
        double providerRatio,
        long totalInputTokens,
        long totalOutputTokens,
        long totalCachedTokens,
        BigDecimal totalCostYuan,
        List<DailyTrendItem> dailySeries,
        List<DimensionBreakdownItem> roleBreakdown,
        List<DimensionBreakdownItem> featureBreakdown,
        List<ModelBreakdownItem> modelBreakdown,
        List<ModelPricingVO> pricingList,
        List<LedgerItem> recentRecords) {

    public record DailyTrendItem(
            String date,
            long calls,
            long blockedCalls,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            BigDecimal costYuan) {
    }

    public record DimensionBreakdownItem(
            String code,
            String label,
            long calls,
            long blockedCalls,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            BigDecimal costYuan) {
    }

    public record ModelBreakdownItem(
            String modelName,
            String tierLevel,
            long calls,
            long routedCalls,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            BigDecimal costYuan) {
    }

    public record LedgerItem(
            Long id,
            String ledgerDate,
            String roleCode,
            String featureCode,
            String featureLabel,
            Long runId,
            String providerType,
            String modelName,
            String tierLevel,
            boolean routedByTiering,
            long inputTokens,
            long outputTokens,
            Long cachedTokens,
            String usageSource,
            BigDecimal estimatedCostYuan,
            boolean budgetBlocked,
            Long durationMs,
            LocalDateTime createTime) {
    }
}
