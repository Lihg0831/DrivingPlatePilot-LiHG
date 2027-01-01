package com.jiakao.ydt.evalarena.spi;

import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenExpectation;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;

/**
 * 黄金评测竞技场执行引擎 SPI：支持确定性离线模拟与真实 Gemini 模型对比双模式。
 */
public interface EvalExecutionProvider {

    /** 模式标识：{@code DETERMINISTIC_SIM} 或 {@code LIVE_GEMINI} */
    String mode();

    /**
     * 触发评测前的同步前置校验（如真实模型模式检查可用 Gemini 凭据与模型合规性）。
     */
    default void validatePreconditions(EvalArmConfig baseline, EvalArmConfig candidate) {
        // 默认无前置依赖
    }

    /**
     * 执行单条黄金用例。
     */
    EvalCaseExecutionResult executeCase(
            GoldenCase goldenCase,
            GoldenExpectation expectation,
            EvalArmConfig armConfig,
            EvalExecutionContext context);
}
