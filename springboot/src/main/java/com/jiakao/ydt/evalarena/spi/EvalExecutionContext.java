package com.jiakao.ydt.evalarena.spi;

import com.jiakao.ydt.evalarena.dto.EvalArmConfig;

/**
 * 单条用例执行上下文。
 */
public record EvalExecutionContext(
        Long evalRunId,
        String armCode,
        EvalArmConfig armConfig,
        Long operatorUserId) {
}
