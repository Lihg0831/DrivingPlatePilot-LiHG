package com.jiakao.ydt.studyplus.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class StudyMnemonicRequest {
    @NotNull(message = "题目编号不能为空")
    private Long questionId;
    private boolean refresh = false;
}
