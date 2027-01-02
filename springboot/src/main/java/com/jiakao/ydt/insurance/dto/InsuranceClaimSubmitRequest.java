package com.jiakao.ydt.insurance.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InsuranceClaimSubmitRequest {
    private Long evidenceMediaId;

    @Size(max = 255, message = "理赔说明不能超过255个字符")
    private String note;
}
