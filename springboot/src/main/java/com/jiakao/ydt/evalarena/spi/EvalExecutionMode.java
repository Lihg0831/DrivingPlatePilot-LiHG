package com.jiakao.ydt.evalarena.spi;

import java.util.Locale;

/**
 * 黄金评测竞技场执行模式。
 */
public enum EvalExecutionMode {

    /** 内置确定性模拟模式（零外部 Key 离线可跑通） */
    DETERMINISTIC_SIM,

    /** 真实 Gemini 模型对比模式（需配置可用 Gemini 凭据，严格仅限 Gemini 模型族） */
    LIVE_GEMINI;

    public static EvalExecutionMode parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return DETERMINISTIC_SIM;
        }
        try {
            return EvalExecutionMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("不支持的评测执行模式: " + raw);
        }
    }
}
