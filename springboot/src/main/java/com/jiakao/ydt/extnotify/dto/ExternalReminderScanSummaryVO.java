package com.jiakao.ydt.extnotify.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 24h 考前 + 2h 约前站外提醒扫描执行汇总。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExternalReminderScanSummaryVO {

    private int examCandidates;
    private int examSent;
    private int apptCandidates;
    private int apptSent;
    private int skipped;
    private int failed;
    private LocalDateTime scannedAt;
}
