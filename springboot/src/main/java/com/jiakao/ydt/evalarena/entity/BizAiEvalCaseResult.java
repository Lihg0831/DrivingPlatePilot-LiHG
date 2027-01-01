package com.jiakao.ydt.evalarena.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 黄金评测竞技场单条明细结果（对应 {@code biz_ai_eval_case_result}）。
 */
@Data
@TableName("biz_ai_eval_case_result")
public class BizAiEvalCaseResult {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long evalRunId;
    private String armCode;
    private String caseId;
    private String roleCode;
    private String category;
    private String status;
    private Boolean passed;
    private Boolean degraded;
    private Long durationMs;
    private Long inputTokens;
    private Long outputTokens;
    private String usageSource;
    private BigDecimal estimatedCostYuan;
    private String failureReasonsJson;
    private LocalDateTime createTime;
}
