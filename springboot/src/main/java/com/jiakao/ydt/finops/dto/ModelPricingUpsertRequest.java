package com.jiakao.ydt.finops.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class ModelPricingUpsertRequest {
    private Long id;
    private String modelPattern;
    private String displayName;
    private String tierLevel;
    private BigDecimal inputPricePer1m;
    private BigDecimal outputPricePer1m;
    private BigDecimal cachedInputPricePer1m;
    private String currency;
    private Boolean enabled;
    private String remark;
}
