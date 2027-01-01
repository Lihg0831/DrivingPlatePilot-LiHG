package com.jiakao.ydt.finops.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ModelPricingVO(
        Long id,
        String modelPattern,
        String displayName,
        String tierLevel,
        BigDecimal inputPricePer1m,
        BigDecimal outputPricePer1m,
        BigDecimal cachedInputPricePer1m,
        String currency,
        boolean enabled,
        boolean builtinDefault,
        String remark,
        LocalDateTime updateTime) {
}
