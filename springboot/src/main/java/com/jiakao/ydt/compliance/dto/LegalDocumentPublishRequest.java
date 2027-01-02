package com.jiakao.ydt.compliance.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class LegalDocumentPublishRequest {
    @NotBlank(message = "协议类型不能为空")
    @Size(max = 32, message = "协议类型长度不能超过32")
    private String docType;

    @NotBlank(message = "版本号不能为空")
    @Size(max = 32, message = "版本号长度不能超过32")
    private String version;

    @NotBlank(message = "协议标题不能为空")
    @Size(max = 128, message = "协议标题长度不能超过128")
    private String title;

    @NotBlank(message = "协议正文不能为空")
    private String contentMd;

    private Boolean isMajor = Boolean.TRUE;

    private Boolean isCurrent = Boolean.TRUE;

    private LocalDateTime effectiveAt;
}
