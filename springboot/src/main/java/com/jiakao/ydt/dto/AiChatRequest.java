package com.jiakao.ydt.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AiChatRequest {
    @NotBlank(message = "逻辑轮次不能为空")
    @Size(max = 64, message = "逻辑轮次长度不能超过64个字符")
    private String turnId;

    @NotBlank(message = "消息不能为空")
    private String message;
    private Integer subject;
    private Long conversationId;
    @Valid
    private List<AiMessage> history;
}

