package com.jiakao.ydt.feedback.event;

import java.time.LocalDateTime;

/**
 * 平台反馈提交成功后发布的事务事件，由 {@code feedbackai} 在事务提交后异步消费分诊。
 */
public record PlatformFeedbackSubmittedEvent(
        Long feedbackId,
        String submitterRole,
        String category,
        String urgency,
        LocalDateTime submittedAt) {
}
