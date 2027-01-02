package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_training_package")
public class BizTrainingPackage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private String packageCode;
    private String name;
    private String licenseType;
    private String trainingMode;
    private BigDecimal price;
    private BigDecimal originalPrice;
    private Integer allowInstallment;
    private String installmentPlanJson;
    private BigDecimal includedHours;
    private String featuresJson;
    private String description;
    private Long agreementTemplateId;
    private Integer insuranceOptional;
    private Integer insurancePremiumCents;
    private Integer insuranceCoverageCents;
    private Integer sortOrder;
    private String status;
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
