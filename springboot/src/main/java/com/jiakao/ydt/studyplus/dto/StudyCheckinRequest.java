package com.jiakao.ydt.studyplus.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

@Data
public class StudyCheckinRequest {
    @Min(0)
    @Max(1000)
    private Integer questionsCount = 0;

    @Min(0)
    @Max(1000)
    private Integer correctCount = 0;

    @Min(0)
    @Max(720)
    private Integer studyMinutes = 0;

    @Min(0)
    @Max(720)
    private Integer audioMinutes = 0;

    @Min(0)
    @Max(200)
    private Integer simCount = 0;
}
