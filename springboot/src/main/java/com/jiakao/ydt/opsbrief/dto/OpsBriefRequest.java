package com.jiakao.ydt.opsbrief.dto;

import java.util.Locale;

/**
 * 经营简报生成请求体（#10B）。
 */
public record OpsBriefRequest(
        String periodType,
        String focus,
        Boolean forceRefresh) {

    public static final String PERIOD_WEEKLY = "WEEKLY";
    public static final String PERIOD_MONTHLY = "MONTHLY";

    public String normalizedPeriodType() {
        if (periodType == null || periodType.isBlank()) {
            return PERIOD_WEEKLY;
        }
        String upper = periodType.trim().toUpperCase(Locale.ROOT);
        return PERIOD_MONTHLY.equals(upper) ? PERIOD_MONTHLY : PERIOD_WEEKLY;
    }

    public boolean isForceRefresh() {
        return Boolean.TRUE.equals(forceRefresh);
    }
}
