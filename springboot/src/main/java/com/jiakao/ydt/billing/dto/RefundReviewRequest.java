package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RefundReviewRequest {
    /** APPROVE | REJECT */
    @NotBlank(message = "请指定审核结论")
    private String decision;
    @Size(max = 255, message = "审核备注不能超过 255 字")
    private String reviewRemark;
}
