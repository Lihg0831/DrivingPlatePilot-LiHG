package com.jiakao.ydt.finops.dto;

import java.math.BigDecimal;

public record BudgetCheckResult(
        Status status,
        boolean blocked,
        BigDecimal dailySpentYuan,
        BigDecimal monthlySpentYuan,
        BigDecimal dailyBudgetYuan,
        BigDecimal monthlyBudgetYuan,
        String reasonCode,
        String fallbackMessage) {

    public enum Status {
        NORMAL,
        SOFT_WARN,
        HARD_BLOCKED
    }

    public static BudgetCheckResult normal(
            BigDecimal dailySpentYuan,
            BigDecimal monthlySpentYuan,
            BigDecimal dailyBudgetYuan,
            BigDecimal monthlyBudgetYuan) {
        return new BudgetCheckResult(
                Status.NORMAL, false,
                dailySpentYuan, monthlySpentYuan, dailyBudgetYuan, monthlyBudgetYuan,
                null, null);
    }

    public static BudgetCheckResult softWarn(
            BigDecimal dailySpentYuan,
            BigDecimal monthlySpentYuan,
            BigDecimal dailyBudgetYuan,
            BigDecimal monthlyBudgetYuan) {
        return new BudgetCheckResult(
                Status.SOFT_WARN, false,
                dailySpentYuan, monthlySpentYuan, dailyBudgetYuan, monthlyBudgetYuan,
                null, null);
    }

    public static BudgetCheckResult hardBlocked(
            BigDecimal dailySpentYuan,
            BigDecimal monthlySpentYuan,
            BigDecimal dailyBudgetYuan,
            BigDecimal monthlyBudgetYuan,
            String fallbackMessage) {
        return new BudgetCheckResult(
                Status.HARD_BLOCKED, true,
                dailySpentYuan, monthlySpentYuan, dailyBudgetYuan, monthlyBudgetYuan,
                "FINOPS_BUDGET_EXCEEDED", fallbackMessage);
    }
}
