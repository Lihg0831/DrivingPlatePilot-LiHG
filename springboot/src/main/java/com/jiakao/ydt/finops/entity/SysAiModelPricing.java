package com.jiakao.ydt.finops.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("sys_ai_model_pricing")
public class SysAiModelPricing {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField("model_pattern")
    private String modelPattern;
    @TableField("display_name")
    private String displayName;
    @TableField("tier_level")
    private String tierLevel;
    @TableField("input_price_per_1m")
    private BigDecimal inputPricePer1m;
    @TableField("output_price_per_1m")
    private BigDecimal outputPricePer1m;
    @TableField("cached_input_price_per_1m")
    private BigDecimal cachedInputPricePer1m;
    @TableField("currency")
    private String currency;
    @TableField("enabled")
    private Integer enabled;
    @TableField("remark")
    private String remark;
    @TableField("updated_by")
    private Long updatedBy;
    @TableField("create_time")
    private LocalDateTime createTime;
    @TableField("update_time")
    private LocalDateTime updateTime;

    public boolean isEnabledFlag() {
        return enabled == null || enabled == 1;
    }
}
