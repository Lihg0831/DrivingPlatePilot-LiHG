package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 学员考前资格自检结果（12123 站内约考协同工作台 + 公安部 162 号令合规扩展）。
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

    // 公安部 162 号令加性扩展字段（包 2 §4.2）
    private LocalDate learningPermitIssueDate;
    private LocalDate learningPermitExpireDate;
    private Integer permitDaysRemaining;
    private Integer subjectAttemptsUsed;
    private Integer subjectAttemptsLimit;
    private Integer subjectAttemptsRemaining;
    private BigDecimal requiredHours;
    private BigDecimal completedHours;
    private Boolean strictHoursEnforced;

    /** 兼容既有 12 参构造器契约。 */
    public ExamReadinessDto(
            String examSubject,
            String subjectLabel,
            boolean enrolled,
            Integer currentLearningStage,
            boolean readyToSubmit,
            String overallLevel,
            String summary,
            LocalDate earliestRecommendedDate,
            int cooldownDaysRemaining,
            boolean hasActiveRegistration,
            List<CheckItem> checks,
            List<String> preparationChecklist) {
        this.examSubject = examSubject;
        this.subjectLabel = subjectLabel;
        this.enrolled = enrolled;
        this.currentLearningStage = currentLearningStage;
        this.readyToSubmit = readyToSubmit;
        this.overallLevel = overallLevel;
        this.summary = summary;
        this.earliestRecommendedDate = earliestRecommendedDate;
        this.cooldownDaysRemaining = cooldownDaysRemaining;
        this.hasActiveRegistration = hasActiveRegistration;
        this.checks = checks;
        this.preparationChecklist = preparationChecklist;
    }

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
