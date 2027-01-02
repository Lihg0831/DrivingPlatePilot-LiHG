package com.jiakao.ydt.compliance.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AccountDeletionRequest {
    /** SMS_OTP / EMAIL_OTP */
    @NotBlank(message = "请选择二次验证渠道")
    private String channel;

    @NotBlank(message = "请输入验证码")
    @Size(max = 16, message = "验证码格式不正确")
    private String code;

    @Size(max = 255, message = "注销原因最多 255 字")
    private String reason;
}
