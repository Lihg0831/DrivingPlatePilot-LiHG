package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.jiakao.ydt.examai.dto.SmartDrillPlanVO;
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

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private SmartDrillPlanVO drillPlan;

    public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions) {
        this(sessionId, expiresAt, questions, Map.of(), null);
    }

    public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions,
                             Map<Long, MockQuestionActionVO> actions) {
        this(sessionId, expiresAt, questions, actions, null);
    }

    public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions,
                             Map<Long, MockQuestionActionVO> actions, SmartDrillPlanVO drillPlan) {
        this.sessionId = sessionId;
        this.expiresAt = expiresAt;
        this.questions = questions;
        this.actions = actions == null ? Map.of() : actions;
        this.drillPlan = drillPlan;
    }
}
