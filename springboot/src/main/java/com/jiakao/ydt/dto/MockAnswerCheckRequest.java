package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class MockAnswerCheckRequest {

    @NotBlank(message = "考试会话不能为空")
    private String sessionId;

    @NotNull
    private Integer subject;

    @NotNull
    private Long questionId;

    @NotBlank
    private String userAnswer;
}
