package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InsuranceQuoteVO {
    private String providerCode;
    private String subject;
    private String subjectLabel;
    private int premiumCents;
    private BigDecimal premiumYuan;
    private int coverageCents;
    private BigDecimal coverageYuan;
    private int validDays;
    private int waitingDays;
    private String termsSummary;
    private String disclaimer;
}
