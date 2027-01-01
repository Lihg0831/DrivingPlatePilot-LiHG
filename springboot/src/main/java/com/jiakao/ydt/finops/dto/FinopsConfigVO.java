package com.jiakao.ydt.finops.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record FinopsConfigVO(
        boolean enabled,
        boolean tieringEnabled,
        boolean geminiOnlyGuard,
        String lightModelName,
        String standardModelName,
        String flagshipModelName,
        BigDecimal dailyBudgetYuan,
        BigDecimal monthlyBudgetYuan,
        BigDecimal softWarnRatio,
        boolean hardCircuitEnabled,
        LocalDateTime updateTime) {
}
