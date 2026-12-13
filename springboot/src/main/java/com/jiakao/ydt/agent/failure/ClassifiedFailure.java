package com.jiakao.ydt.agent.failure;

import com.jiakao.ydt.agent.contract.FailureView;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.Objects;

/**
 * {@link FailureClassifier} 的结构化分类结果（SPEC-06 §8, T6-2）。
 *
 * <p>同时承载统一 {@link FailureCategory}、图运行降级契约字段（{@code graphKind}/{@code degradedReason}）、
 * Span 观测类别（{@code spanErrorCategory}）与运行记录域代码（{@code runErrorCode}），
 * 所有对用户或观测端可见的文案均已脱敏。</p>
 */
public record ClassifiedFailure(
        FailureCategory category,
        String graphKind,
        String degradedReason,
        String spanErrorCategory,
        String runErrorCode,
        String userMessage,
        boolean retryable,
        boolean boundaryError) {

    private static final int MAX_MESSAGE_CHARS = 512;

    public ClassifiedFailure {
        category = category == null ? FailureCategory.INTERNAL : category;
        graphKind = (graphKind == null || graphKind.isBlank()) ? "unknown" : graphKind;
        degradedReason = sanitizeBounded(degradedReason);
        spanErrorCategory = (spanErrorCategory == null || spanErrorCategory.isBlank())
                ? "UNKNOWN" : spanErrorCategory;
        runErrorCode = (runErrorCode == null || runErrorCode.isBlank())
                ? "AgentFailure" : runErrorCode;
        userMessage = sanitizeBounded(userMessage);
    }

    public FailureView toFailureView() {
        return new FailureView(category, runErrorCode, userMessage, retryable);
    }

    private static String sanitizeBounded(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text)
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        return redacted.length() <= MAX_MESSAGE_CHARS
                ? redacted
                : redacted.substring(0, MAX_MESSAGE_CHARS);
    }
}
