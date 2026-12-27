package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/**
 * 学员考前资格自检结果（12123 站内约考协同工作台）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExamReadinessDto {
    private String examSubject;
    private String subjectLabel;
    private boolean enrolled;
    private Integer currentLearningStage;
    private boolean readyToSubmit;
    /** READY | ADVISORY | BLOCKED */
    private String overallLevel;
    private String summary;
    private LocalDate earliestRecommendedDate;
    private int cooldownDaysRemaining;
    private boolean hasActiveRegistration;
    private List<CheckItem> checks;
    private List<String> preparationChecklist;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CheckItem {
        private String key;
        private String title;
        /** PASS | WARN | BLOCK */
        private String status;
        private String detail;
    }
}
