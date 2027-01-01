package com.jiakao.ydt.evalarena.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理员黄金评测竞技场运行记录（对应 {@code biz_ai_eval_run}）。
 */
@Data
@TableName("biz_ai_eval_run")
public class BizAiEvalRun {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String datasetVersion;
    private String filterRole;
    private Integer sampleSize;
    private String executionMode;
    private String baselineLabel;
    private String baselineOrchestration;
    private String baselineModelName;
    private Boolean baselineTieringEnabled;
    private String candidateLabel;
    private String candidateOrchestration;
    private String candidateModelName;
    private Boolean candidateTieringEnabled;
    private String status;
    private Integer totalCases;
    private Integer completedCases;
    private String baselineSummaryJson;
    private String candidateSummaryJson;
    private String errorMessage;
    private Long createdBy;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private Long durationMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
