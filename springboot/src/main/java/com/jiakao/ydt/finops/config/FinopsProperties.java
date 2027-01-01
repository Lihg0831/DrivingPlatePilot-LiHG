package com.jiakao.ydt.finops.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

/**
 * AI FinOps 成本治理与智能分级路由配置属性（{@code ai.finops.*}）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.finops")
public class FinopsProperties {

    public static final String DEFAULT_LIGHT_MODEL = "gemini-2.5-flash-lite";
    public static final String DEFAULT_STANDARD_MODEL = "gemini-2.5-flash";
    public static final String DEFAULT_FLAGSHIP_MODEL = "gemini-2.5-pro";

    private boolean enabled = true;
    private Tiering tiering = new Tiering();
    private BigDecimal defaultDailyBudgetYuan = new BigDecimal("50.0000");
    private BigDecimal defaultMonthlyBudgetYuan = new BigDecimal("1000.0000");
    private BigDecimal defaultSoftWarnRatio = new BigDecimal("0.8000");
    private boolean defaultHardCircuitEnabled = true;

    @Getter
    @Setter
    public static class Tiering {
        private boolean enabled = true;
        private boolean geminiOnlyGuard = true;
        private String lightModel = DEFAULT_LIGHT_MODEL;
        private String standardModel = DEFAULT_STANDARD_MODEL;
        private String flagshipModel = DEFAULT_FLAGSHIP_MODEL;
    }
}
