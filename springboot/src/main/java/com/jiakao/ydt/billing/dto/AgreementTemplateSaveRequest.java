package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建 / 更新电子培训协议模板请求。
 */
@Data
public class AgreementTemplateSaveRequest {
    /** 管理员可指定 0（平台默认模板）或具体 schoolId；驾校端自动使用所属 schoolId */
    private Long schoolId;

    @NotBlank(message = "协议标题不能为空")
    @Size(max = 128, message = "协议标题长度不能超过128个字符")
    private String title;

    @NotBlank(message = "协议版本号不能为空")
    @Size(max = 32, message = "协议版本号长度不能超过32个字符")
    private String version;

    @NotBlank(message = "协议模板正文不能为空")
    private String contentHtml;

    private String clausesJson;

    /** 是否设为默认模板：0否 1是 */
    private Integer isDefault;

    /** ACTIVE / INACTIVE */
    private String status;
}
