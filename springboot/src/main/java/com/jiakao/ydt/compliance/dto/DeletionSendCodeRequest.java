package com.jiakao.ydt.compliance.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DeletionSendCodeRequest {
    /** SMS_OTP / EMAIL_OTP */
    @NotBlank(message = "请选择验证渠道（SMS_OTP 或 EMAIL_OTP）")
    private String channel;
}
