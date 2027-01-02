package com.jiakao.ydt.sms.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PhoneBindRequest {

    @NotBlank(message = "新手机号不能为空")
    private String newPhone;

    @NotBlank(message = "新手机短信验证码不能为空")
    private String newPhoneCode;

    /** 当前登录密码（首次绑定必填；换绑时可与 oldPhoneCode 二选一） */
    private String currentPassword;

    /** 原绑定手机号短信验证码（换绑时可与 currentPassword 二选一） */
    private String oldPhoneCode;
}
