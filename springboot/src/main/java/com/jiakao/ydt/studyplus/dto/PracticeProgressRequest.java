package com.jiakao.ydt.studyplus.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class PracticeProgressRequest {
    @NotNull(message = "科目不能为空")
    private Integer subject;
    private String licenseType = "C1";
    private String regionCode = "ALL";
    private String specialTopic = "ALL";
    private String practiceMode = "SEQUENTIAL";
    private Long lastQuestionId;
    @Min(0)
    private Integer lastIndex = 0;
    @Min(0)
    private Integer totalCount = 0;
    @Min(0)
    private Integer answeredCount = 0;
    @Min(0)
    private Integer correctCount = 0;
}
