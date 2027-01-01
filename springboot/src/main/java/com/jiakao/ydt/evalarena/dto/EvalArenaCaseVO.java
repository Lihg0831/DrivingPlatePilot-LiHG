package com.jiakao.ydt.evalarena.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 单条黄金用例评测明细视图（用于失败样本下钻排查）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalArenaCaseVO {

    private Long id;
    private Long evalRunId;
    private String armCode;
    private String caseId;
    private String roleCode;
    private String category;
    private String scenario;
    private String status;
    private boolean passed;
    private boolean degraded;
    private Long durationMs;
    private Long inputTokens;
    private Long outputTokens;
    private String usageSource;
    private BigDecimal estimatedCostYuan;
    private List<String> failureReasons;
    private LocalDateTime createTime;
}
