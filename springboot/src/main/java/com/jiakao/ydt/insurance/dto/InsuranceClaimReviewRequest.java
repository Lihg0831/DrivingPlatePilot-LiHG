package com.jiakao.ydt.insurance.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InsuranceClaimReviewRequest {
    /** APPROVED / PAID / REJECTED */
    @NotBlank(message = "请选择审核结果")
    private String decision;

    @Size(max = 255, message = "审核说明不能超过255个字符")
    private String reviewerNote;
}
