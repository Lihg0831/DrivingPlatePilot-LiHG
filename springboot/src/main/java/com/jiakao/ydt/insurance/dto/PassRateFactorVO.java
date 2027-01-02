package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PassRateFactorVO {
    private String code;
    private String label;
    /** 贡献度权重/分值（-20 ~ +20，或 0-100 指标展示用） */
    private double contribution;
    private String scoreText;
    /** POSITIVE / NEUTRAL / NEGATIVE */
    private String impact;
}
