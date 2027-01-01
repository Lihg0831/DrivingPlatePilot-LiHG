package com.jiakao.ydt.studyplus.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class OfflineSyncRequest {
    private LocalDate checkinDate;

    @Min(0)
    @Max(2000)
    private Integer questionsAttempted = 0;

    @Min(0)
    @Max(720)
    private Integer studyMinutes = 0;

    private List<WrongItem> wrongItems;

    @Data
    public static class WrongItem {
        private Long questionId;
        private String userAnswer;
    }
}
