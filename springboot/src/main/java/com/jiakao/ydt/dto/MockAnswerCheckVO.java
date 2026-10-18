package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MockAnswerCheckVO {
    private Long questionId;
    private String userAnswer;
    private boolean correct;
    private String correctAnswer;
    private String analysis;
    private String chapter;
}
