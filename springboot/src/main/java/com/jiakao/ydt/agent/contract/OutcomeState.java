package com.jiakao.ydt.agent.contract;

/**
 * 统一内部结果状态闭集（SPEC-06 §6.1, FR-06-01）。
 */
public enum OutcomeState {
    SUCCEEDED,
    DEGRADED,
    NO_DATA,
    FAILED
}
