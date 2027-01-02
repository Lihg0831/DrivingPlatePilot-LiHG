package com.jiakao.ydt.sms.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SmsSendRequest {

    @NotBlank(message = "手机号不能为空")
    private String phone;

    /** LOGIN / BIND_PHONE / PASSWORD_RESET / ACCOUNT_DELETE */
    private String bizType = "LOGIN";

    @NotBlank(message = "请先获取图形验证码")
    private String captchaId;

    @NotBlank(message = "请输入图形验证码")
    private String captchaCode;
}
