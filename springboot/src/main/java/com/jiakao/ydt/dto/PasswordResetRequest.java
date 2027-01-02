package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PasswordResetRequest {
    @NotBlank(message = "账号不能为空")
    private String username;

    /** 验证通道：EMAIL（默认）或 SMS */
    private String channel = "EMAIL";

    @Email(message = "邮箱格式不正确")
    private String email;

    private String phone;

    @NotBlank(message = "验证码不能为空")
    private String code;

    @NotBlank(message = "新密码不能为空")
    @Size(min = 8, max = 64, message = "新密码需至少 8 位且不超过 64 位")
    private String newPassword;
}
