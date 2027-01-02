package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 创建 / 更新驾校班型套餐请求。
 */
@Data
public class TrainingPackageSaveRequest {
    /** 管理员代建时必填；驾校端自动绑定当前登录驾校 */
    private Long schoolId;

    @NotBlank(message = "班型编码不能为空")
    @Size(max = 32, message = "班型编码长度不能超过32个字符")
    private String packageCode;

    @NotBlank(message = "班型名称不能为空")
    @Size(max = 128, message = "班型名称长度不能超过128个字符")
    private String name;

    @Size(max = 16, message = "驾照类型长度不能超过16个字符")
    private String licenseType;

    @Size(max = 32, message = "班型模式长度不能超过32个字符")
    private String trainingMode;

    @NotNull(message = "班型现价不能为空")
    private BigDecimal price;

    private BigDecimal originalPrice;

    /** 0否 1是 */
    private Integer allowInstallment;

    private List<InstallmentPhaseConfig> installmentPlan;

    /** 兼容字符串形式分期配置输入 */
    private String installmentPlanJson;

    private BigDecimal includedHours;

    private List<String> features;

    /** 兼容字符串形式权益标签输入 */
    private String featuresJson;

    @Size(max = 512, message = "班型简介长度不能超过512个字符")
    private String description;

    private Long agreementTemplateId;

    /** 是否支持加购不过包赔考试险：0否 1是（默认1） */
    private Integer insuranceOptional;

    /** 考试险保费（分，默认9900） */
    private Integer insurancePremiumCents;

    /** 考试险保额（分，默认50000） */
    private Integer insuranceCoverageCents;

    private Integer sortOrder;

    /** ACTIVE / INACTIVE */
    private String status;
}
