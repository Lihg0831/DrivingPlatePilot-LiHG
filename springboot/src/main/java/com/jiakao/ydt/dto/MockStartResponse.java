package com.jiakao.ydt.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Server-issued mock exam session and its immutable question snapshot. */
@Data
@NoArgsConstructor
public class MockStartResponse {
    private String sessionId;
    private LocalDateTime expiresAt;
    private List<QuestionExamVO> questions;
    private Map<Long, MockQuestionActionVO> actions;

    public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions) {
        this(sessionId, expiresAt, questions, Map.of());
    }

    public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions,
                             Map<Long, MockQuestionActionVO> actions) {
        this.sessionId = sessionId;
        this.expiresAt = expiresAt;
        this.questions = questions;
        this.actions = actions == null ? Map.of() : actions;
    }
}
