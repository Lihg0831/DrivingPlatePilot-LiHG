package com.jiakao.ydt.agent.failure;

/**
 * 统一失败分类闭集（SPEC-06 §8, FR-06-04, AC-06-03）。
 *
 * <p>收敛原分散于 {@code AgentGraphExecutionService}、{@code AgentGraphRegistry}、
 * {@code DegradedReasonCodeMapper} 与 {@code L2GraphExecutionPipeline} 的多套失败分类。</p>
 */
public enum FailureCategory {
    INPUT_INVALID,
    SCOPE_UNAVAILABLE,
    PROVIDER_AUTH,
    PROVIDER_TIMEOUT,
    PROVIDER_RATE_LIMIT,
    GUARDRAIL_TRIPPED,
    DEADLINE_EXCEEDED,
    TOOL_REJECTED,
    VERIFICATION_FAILED,
    PERSISTENCE_FAILED,
    INTERNAL
}
