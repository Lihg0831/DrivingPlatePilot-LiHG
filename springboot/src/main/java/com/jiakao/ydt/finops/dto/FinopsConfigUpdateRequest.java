package com.jiakao.ydt.finops.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class FinopsConfigUpdateRequest {
    private Boolean tieringEnabled;
    private Boolean geminiOnlyGuard;
    private String lightModelName;
    private String standardModelName;
    private String flagshipModelName;
    private BigDecimal dailyBudgetYuan;
    private BigDecimal monthlyBudgetYuan;
    private BigDecimal softWarnRatio;
    private Boolean hardCircuitEnabled;
}
