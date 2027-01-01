package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 分期付款期次配置项（对应 {@code biz_training_package.installment_plan_json}）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class InstallmentPhaseConfig {
    /** 期次序号（从 1 连续递增） */
    private Integer phaseNo;
    /** 期次名称，如「第1期定金」「第2期尾款」 */
    private String title;
    /** 本期占比（0 < ratio < 1，所有期次之和精确等于 1.0000） */
    private BigDecimal ratio;
    /** 建议缴费天数偏移（>= 0 且单调非降） */
    private Integer dueDays;
}
