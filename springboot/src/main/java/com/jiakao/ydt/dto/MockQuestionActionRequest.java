package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MockQuestionActionRequest {
    @NotBlank private String sessionId;
    @NotNull private Integer subject;
    @NotNull private Long questionId;
    private boolean favorite;
    private boolean marked;
}
