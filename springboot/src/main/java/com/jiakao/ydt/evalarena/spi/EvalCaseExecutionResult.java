package com.jiakao.ydt.evalarena.spi;

import com.jiakao.ydt.agent.golden.GoldenRunOutcome;

import java.math.BigDecimal;

/**
 * SPI 执行单条黄金用例后的标准返回结构。
 */
public record EvalCaseExecutionResult(
        GoldenRunOutcome outcome,
        String effectiveModelName,
        String tierLevel,
        String usageSource,
        BigDecimal estimatedCostYuan,
        String realModelStatus) {
}
