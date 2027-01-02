package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PassRatePredictionVO {
    private Long studentId;
    private String studentName;
    private String subject;
    private String subjectLabel;
    private boolean coldStart;
    private int sampleCount;
    private int requiredSampleCount;
    private BigDecimal predictedPassRate;
    private BigDecimal ciLow;
    private BigDecimal ciHigh;
    private String confidenceLevel;
    private BigDecimal dataCompleteness;
    private String riskLevel;
    private String notice;
    private String disclaimer;
    private List<PassRateFactorVO> factors;
    private List<String> tips;
    private Long snapshotId;
    private LocalDateTime snapshotTime;
}
