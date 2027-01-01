package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
public class SchoolLedgerSummaryVO {
    private BigDecimal totalGrossIncome;
    private BigDecimal totalRefundDeduct;
    private BigDecimal totalPlatformFee;
    private BigDecimal totalSchoolNet;
    private BigDecimal pendingSettlementAmount;
    private BigDecimal settledAmount;
    private long pendingCount;
    private long settledCount;
    private List<SchoolItem> schoolSummaries;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SchoolItem {
        private Long schoolId;
        private String schoolName;
        private BigDecimal totalIncome;
        private BigDecimal totalRefund;
        private BigDecimal totalFee;
        private BigDecimal pendingAmount;
        private BigDecimal settledAmount;
        private long pendingCount;
    }
}
