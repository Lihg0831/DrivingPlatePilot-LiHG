package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PasswordResetCodeRequest {
    @NotBlank(message = "账号不能为空")
    private String username;

    /** 验证通道：EMAIL（默认）或 SMS */
    private String channel = "EMAIL";

    @Email(message = "邮箱格式不正确")
    private String email;

    private String phone;

    @NotBlank(message = "请先获取图形验证码")
    private String captchaId;

    @NotBlank(message = "请输入图形验证码")
    private String captchaCode;
}
