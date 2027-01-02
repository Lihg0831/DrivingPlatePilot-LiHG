package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterCoachRequest {
    @NotBlank(message = "登录账号不能为空")
    private String username;
    @NotBlank(message = "登录密码不能为空")
    private String password;
    @NotNull(message = "请选择所属驾校")
    private Long schoolId;
    @Size(max = 32, message = "邀请码长度不能超过 32 位")
    private String inviteCode;
    @Size(max = 64, message = "教练证号长度不能超过 64 位")
    private String licenseNo;
    @Email(message = "邮箱格式不正确")
    @Size(max = 128, message = "邮箱长度不能超过 128 位")
    private String email;
    /** 可选：教练证附件 fileId（须与 bindToken 成对提交） */
    private Long licenseAttachmentFileId;
    @Size(max = 256, message = "资质附件绑定凭证长度异常")
    private String licenseAttachmentBindToken;
    /** 可选：教练证 OCR 识别任务 ID */
    private Long ocrTaskId;
}
