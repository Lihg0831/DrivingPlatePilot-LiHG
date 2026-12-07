package com.jiakao.ydt.agent.scope;

import com.jiakao.ydt.common.exception.BusinessException;

/**
 * SPEC-02A FR-2A-01 / §5.2:
 * Single source of truth for resolving and validating Agent statistics window days.
 */
public final class AgentWindowResolver {

    public static final int DEFAULT_WINDOW_DAYS = StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS;
    public static final int MIN_WINDOW_DAYS = StudentAgentScopeResolver.MIN_PERIOD_DAYS;
    public static final int MAX_WINDOW_DAYS = StudentAgentScopeResolver.MAX_PERIOD_DAYS;

    private AgentWindowResolver() {
    }

    public static int resolve(Integer requestedDays) {
        return resolve(requestedDays, DEFAULT_WINDOW_DAYS, MIN_WINDOW_DAYS, MAX_WINDOW_DAYS);
    }

    public static int resolve(Integer requestedDays, int defaultDays, int minDays, int maxDays) {
        int days = requestedDays == null ? defaultDays : requestedDays;
        if (days < minDays || days > maxDays) {
            throw new BusinessException("统计周期必须在 " + minDays + " 到 " + maxDays + " 天之间");
        }
        return days;
    }
}
