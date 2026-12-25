package com.jiakao.ydt.feedback.dto;

import java.time.LocalDateTime;

public record FeedbackReplyVO(
        Long id,
        Long feedbackId,
        Long senderUserId,
        String senderRole,
        String senderName,
        String content,
        String statusAfter,
        LocalDateTime createTime
) {}
