package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PassRateCalibrationVO {
    private long totalEvaluatedSamples;
    private BigDecimal overallBrierScore;
    private BigDecimal overallAvgPredictedRate;
    private BigDecimal overallActualPassRate;
    private BigDecimal overallCalibrationBias;
    private BigDecimal overallIntervalHitRate;
    private List<SubjectCalibrationItem> subjects;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SubjectCalibrationItem {
        private String subject;
        private String subjectLabel;
        private long sampleCount;
        private BigDecimal brierScore;
        private BigDecimal avgPredictedRate;
        private BigDecimal actualPassRate;
        private BigDecimal calibrationBias;
        private BigDecimal intervalHitRate;
    }
}
