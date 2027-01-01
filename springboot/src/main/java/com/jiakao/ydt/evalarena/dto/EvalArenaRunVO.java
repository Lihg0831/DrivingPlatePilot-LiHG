package com.jiakao.ydt.evalarena.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 黄金评测运行记录视图（含实时进度与双臂四象限汇总）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalArenaRunVO {

    private Long id;
    private String title;
    private String datasetVersion;
    private String filterRole;
    private Integer sampleSize;
    private String executionMode;
    private EvalArmConfig baseline;
    private EvalArmConfig candidate;
    private String status;
    private Integer totalCases;
    private Integer completedCases;
    private Integer progressPercent;
    private ArenaArmSummary baselineSummary;
    private ArenaArmSummary candidateSummary;
    private String errorMessage;
    private Long createdBy;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private Long durationMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
