package com.jiakao.ydt.ocr.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class OcrRecognizeRequest {

    @NotBlank(message = "证件类型不能为空")
    private String docType;

    @NotNull(message = "媒体文件 ID 不能为空")
    private Long mediaFileId;

    /** 未登录入驻会话携带的绑定凭证（与 upload/onboarding 返回一致） */
    @Size(max = 256, message = "绑定凭证长度异常")
    private String onboardingBindToken;
}
