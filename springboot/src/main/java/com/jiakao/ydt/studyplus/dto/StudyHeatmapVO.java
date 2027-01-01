package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StudyHeatmapVO {
    private int currentStreak;
    private int longestStreak;
    private int totalQuestions;
    private int totalStudyMinutes;
    private int activeDays;
    private boolean todayCheckedIn;
    private List<HeatmapCellVO> cells;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HeatmapCellVO {
        private String date;
        private int count;
        private int correctCount;
        private int studyMinutes;
        private int level;
    }
}
