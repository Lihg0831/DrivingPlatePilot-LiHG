package com.jiakao.ydt.examai.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Request body for single-question AI tutoring and follow-up turns.
 */
@Data
public class QuestionTutorRequest {

    private Long questionId;

    /** PRACTICE_FEEDBACK | EXAM_RESULT | WRONG_BOOK */
    private String sourceContext;

    private String sessionId;
    private Long examId;
    private String userAnswer;
    private String followUpQuestion;
    private List<HistoryMessage> history;
    private boolean refresh = false;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HistoryMessage {
        private String role;
        private String content;
    }
}
