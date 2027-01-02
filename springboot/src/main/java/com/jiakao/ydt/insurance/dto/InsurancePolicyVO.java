package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InsurancePolicyVO {
    private Long id;
    private String policyNo;
    private Long studentId;
    private Long studentUserId;
    private Long orderId;
    private Long examRegId;
    private String provider;
    private String subject;
    private String subjectLabel;
    private Integer premiumCents;
    private BigDecimal premiumYuan;
    private Integer coverageCents;
    private BigDecimal coverageYuan;
    private String status;
    private LocalDateTime issuedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime createTime;
}
