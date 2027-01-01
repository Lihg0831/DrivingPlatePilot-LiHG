package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LedgerSettleResultVO {
    private String settlementBatchNo;
    private Long schoolId;
    private String schoolName;
    private int settledCount;
    private BigDecimal settledGrossAmount;
    private BigDecimal settledPlatformFee;
    private BigDecimal settledNetAmount;
    private LocalDateTime settledAt;
}
