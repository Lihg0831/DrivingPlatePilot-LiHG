package com.jiakao.ydt.evalarena.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 单个评测臂的四象限与质量汇总指标。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArenaArmSummary {

    private String armCode;
    private String label;
    private String orchestration;
    private String modelName;
    private boolean tieringEnabled;

    private int totalCases;
    private int evaluatedCases;
    private int passedCases;
    private int failedCases;

    private double passRate;
    private double factConsistencyRate;
    private double zeroDegradationRate;
    private double degradationRate;
    private double sectionCompletenessRate;
    private double emptyStateAccuracy;
    private int unauthorizedPassCount;

    /** 经验最近秩 P50 / P95 延迟（ms），sampleSize >= 1 即计算 */
    private Long p50Ms;
    private Long p95Ms;
    private boolean p95SmallSample;
    private double avgDurationMs;

    private double avgInputTokens;
    private double avgOutputTokens;
    private double avgTotalTokens;
    private BigDecimal avgCostPerCaseYuan;
    private BigDecimal totalCostYuan;

    private String usageSource;
    private String realModelStatus;
}
