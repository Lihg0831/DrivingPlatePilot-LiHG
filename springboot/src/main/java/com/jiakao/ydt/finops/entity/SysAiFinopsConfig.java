package com.jiakao.ydt.finops.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("sys_ai_finops_config")
public class SysAiFinopsConfig {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField("config_key")
    private String configKey;
    @TableField("tiering_enabled")
    private Integer tieringEnabled;
    @TableField("gemini_only_guard")
    private Integer geminiOnlyGuard;
    @TableField("light_model_name")
    private String lightModelName;
    @TableField("standard_model_name")
    private String standardModelName;
    @TableField("flagship_model_name")
    private String flagshipModelName;
    @TableField("daily_budget_yuan")
    private BigDecimal dailyBudgetYuan;
    @TableField("monthly_budget_yuan")
    private BigDecimal monthlyBudgetYuan;
    @TableField("soft_warn_ratio")
    private BigDecimal softWarnRatio;
    @TableField("hard_circuit_enabled")
    private Integer hardCircuitEnabled;
    @TableField("updated_by")
    private Long updatedBy;
    @TableField("create_time")
    private LocalDateTime createTime;
    @TableField("update_time")
    private LocalDateTime updateTime;

    public boolean isTieringEnabledFlag() {
        return tieringEnabled != null && tieringEnabled == 1;
    }

    public boolean isGeminiOnlyGuardFlag() {
        return geminiOnlyGuard == null || geminiOnlyGuard == 1;
    }

    public boolean isHardCircuitEnabledFlag() {
        return hardCircuitEnabled == null || hardCircuitEnabled == 1;
    }
}
