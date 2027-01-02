package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterSchoolRequest {
    @NotBlank(message = "所在城市不能为空")
    private String city;
    /** 与营业执照相同的驾校全称 */
    @NotBlank(message = "驾校全称不能为空")
    private String name;
    @NotBlank(message = "驾校简称不能为空")
    private String shortName;
    /** 经营许可证号 / 统一社会信用代码 */
    @NotBlank(message = "经营许可证号或统一社会信用代码不能为空")
    @Size(min = 6, max = 64, message = "经营许可证号长度需在 6 到 64 位之间")
    private String licenseNo;
    @Size(max = 64, message = "联系人姓名不能超过 64 字")
    private String contactName;
    @Pattern(regexp = "^$|^[0-9+\\-()\\s]{6,24}$", message = "联系电话格式不正确")
    private String contactPhone;
    @Email(message = "联系邮箱格式不正确")
    @Size(max = 128, message = "邮箱长度不能超过 128 位")
    private String email;
    @NotBlank(message = "登录账号不能为空")
    private String username;
    @NotBlank(message = "登录密码不能为空")
    private String password;
    /** 可选：营业执照/办学许可证附件 fileId（须与 bindToken 成对提交） */
    private Long licenseAttachmentFileId;
    @Size(max = 256, message = "资质附件绑定凭证长度异常")
    private String licenseAttachmentBindToken;
    /** 可选：营业执照 OCR 识别任务 ID */
    private Long ocrTaskId;
}
