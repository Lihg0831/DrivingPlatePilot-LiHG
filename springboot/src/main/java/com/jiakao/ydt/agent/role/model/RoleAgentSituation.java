package com.jiakao.ydt.agent.role.model;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic, role-scoped feedback about the current state represented by
 * one role-Agent fact snapshot.
 */
public record RoleAgentSituation(
        String status,
        String headline,
        String detail,
        List<String> signals,
        List<String> nextActions
) {

    private static final Set<String> STATUSES = Set.of("HEALTHY", "ATTENTION", "RISK", "NO_DATA");
    private static final int MAX_HEADLINE = 180;
    private static final int MAX_DETAIL = 512;
    private static final int MAX_SIGNAL = 256;
    private static final int MAX_ACTION = 256;

    public RoleAgentSituation {
        status = normalizeStatus(status);
        headline = bounded(headline, MAX_HEADLINE);
        detail = bounded(detail, MAX_DETAIL);
        signals = normalizeList(signals, 6, MAX_SIGNAL);
        nextActions = normalizeList(nextActions, 4, MAX_ACTION);
    }

    private static String normalizeStatus(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return STATUSES.contains(normalized) ? normalized : "NO_DATA";
    }

    private static List<String> normalizeList(List<String> values, int maxItems, int maxLength) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> bounded(value, maxLength))
                .filter(value -> !value.isBlank())
                .limit(maxItems)
                .toList();
    }

    private static String bounded(String value, int maxCodePoints) {
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(value == null ? "" : value);
        String normalized = redacted.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        int count = normalized.codePointCount(0, normalized.length());
        return count <= maxCodePoints
                ? normalized
                : normalized.substring(0, normalized.offsetByCodePoints(0, maxCodePoints));
    }
}
