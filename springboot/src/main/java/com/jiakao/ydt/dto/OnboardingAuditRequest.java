package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 驾校/教练入驻审核请求。
 */
@Data
public class OnboardingAuditRequest {
    /** APPROVE / REJECT */
    @NotBlank(message = "审核结论不能为空")
    private String decision;

    @Size(max = 255, message = "审核备注不能超过 255 字")
    private String remark;
}
