package com.jiakao.ydt.finops.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("biz_ai_usage_ledger")
public class BizAiUsageLedger {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField("ledger_date")
    private LocalDate ledgerDate;
    @TableField("user_id")
    private Long userId;
    @TableField("role_code")
    private String roleCode;
    @TableField("school_id")
    private Long schoolId;
    @TableField("feature_code")
    private String featureCode;
    @TableField("run_id")
    private Long runId;
    @TableField("provider_type")
    private String providerType;
    @TableField("model_name")
    private String modelName;
    @TableField("tier_level")
    private String tierLevel;
    @TableField("routed_by_tiering")
    private Integer routedByTiering;
    @TableField("input_tokens")
    private Long inputTokens;
    @TableField("output_tokens")
    private Long outputTokens;
    @TableField("cached_tokens")
    private Long cachedTokens;
    @TableField("usage_source")
    private String usageSource;
    @TableField("estimated_cost_yuan")
    private BigDecimal estimatedCostYuan;
    @TableField("budget_blocked")
    private Integer budgetBlocked;
    @TableField("duration_ms")
    private Long durationMs;
    @TableField("create_time")
    private LocalDateTime createTime;
}
