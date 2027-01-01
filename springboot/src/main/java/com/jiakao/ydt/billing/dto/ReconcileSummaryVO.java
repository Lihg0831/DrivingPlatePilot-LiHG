package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReconcileSummaryVO {
    private int checkedTxCount;
    private int compensatedCount;
    private int closedTxCount;
    private int mismatchCount;
    private int expiredOrdersClosedCount;
    private LocalDateTime executedAt;
}
