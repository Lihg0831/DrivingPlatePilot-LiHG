package com.jiakao.ydt.insurance.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InsuranceClaimCreateRequest {
    @NotNull(message = "请选择保单")
    private Long policyId;

    @NotNull(message = "请选择未通过的报考记录")
    private Long failExamRegId;

    private Long evidenceMediaId;

    @Size(max = 255, message = "理赔说明不能超过255个字符")
    private String note;
}
