package com.jiakao.ydt.billing.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 驾校班型套餐视图对象（公开列表与管理端通用）。
 */
@Data
public class TrainingPackageVO {
    private Long id;
    private Long schoolId;
    private String schoolName;
    private String schoolShortName;
    private String schoolCity;
    private String packageCode;
    private String name;
    private String licenseType;
    private String trainingMode;
    private BigDecimal price;
    private BigDecimal originalPrice;
    private Integer allowInstallment;
    private List<InstallmentPhaseConfig> installmentPlan;
    private BigDecimal includedHours;
    private List<String> features;
    private String description;
    private Long agreementTemplateId;
    private Integer insuranceOptional;
    private Integer insurancePremiumCents;
    private Integer insuranceCoverageCents;
    private Integer sortOrder;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
