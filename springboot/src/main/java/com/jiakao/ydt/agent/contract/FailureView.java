package com.jiakao.ydt.agent.contract;

import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

/**
 * 统一结果中的安全错误视图（SPEC-06 §4 FR-06-01 / §6.1）。
 *
 * <p>错误文案一律经过脱敏与限长，绝不包含原始异常堆栈、SQL、JWT、手机号或 API Key。</p>
 */
public record FailureView(
        FailureCategory category,
        String code,
        String message,
        boolean retryable) {

    private static final int MAX_MESSAGE_CHARS = 512;

    public FailureView {
        category = category == null ? FailureCategory.INTERNAL : category;
        code = code == null ? "" : code.trim();
        message = sanitize(message);
    }

    public static FailureView from(ClassifiedFailure classified) {
        if (classified == null) {
            return new FailureView(FailureCategory.INTERNAL, "AgentFailure", "Agent 执行失败", true);
        }
        return new FailureView(
                classified.category(),
                classified.runErrorCode(),
                classified.userMessage(),
                classified.retryable());
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        return redacted.length() <= MAX_MESSAGE_CHARS
                ? redacted
                : redacted.substring(0, MAX_MESSAGE_CHARS);
    }
}
