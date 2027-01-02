package com.jiakao.ydt.sms.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SmsLoginRequest {

    @NotBlank(message = "手机号不能为空")
    private String phone;

    @NotBlank(message = "短信验证码不能为空")
    private String code;

    private Boolean autoRegisterStudent = false;
}
