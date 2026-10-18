package com.jiakao.ydt.dto;

import lombok.Data;

@Data
public class MockExamDetailVO {
    private Long questionId;
    private String userAnswer;
    private String correctAnswer;
    private Boolean correct;
    private String title;
    private String analysis;
    private String chapter;
}
