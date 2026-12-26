package com.jiakao.ydt.examai.dto;

import lombok.Data;

import java.util.List;

/**
 * Request body for post-exam loss attribution and AI summary.
 * Authenticated students supply {@code examId}; guests supply a valid {@code SUBMITTED} {@code sessionId}.
 */
@Data
public class ExamReviewRequest {
    private Long examId;
    private String sessionId;
    private Integer durationSec;
    private List<Long> wrongQuestionIds;
}
