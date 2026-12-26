package com.jiakao.ydt.feedback.dto;

import java.time.LocalDateTime;
import java.util.Map;

public record FeedbackSummaryVO(
        Long id,
        Long submitterUserId,
        String submitterName,
        String submitterRole,
        Long schoolId,
        String category,
        String categoryLabel,
        String urgency,
        String title,
        String contentPreview,
        Map<String, Object> contextSnapshot,
        String status,
        boolean unread,
        String latestReplyPreview,
        LocalDateTime latestReplyAt,
        LocalDateTime resolvedAt,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        FeedbackAiTriageVO aiTriage
) {
    /** 保留原 18 参重载构造器以确保既有调用零破坏兼容。 */
    public FeedbackSummaryVO(
            Long id,
            Long submitterUserId,
            String submitterName,
            String submitterRole,
            Long schoolId,
            String category,
            String categoryLabel,
            String urgency,
            String title,
            String contentPreview,
            Map<String, Object> contextSnapshot,
            String status,
            boolean unread,
            String latestReplyPreview,
            LocalDateTime latestReplyAt,
            LocalDateTime resolvedAt,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
        this(id, submitterUserId, submitterName, submitterRole, schoolId, category, categoryLabel,
                urgency, title, contentPreview, contextSnapshot, status, unread, latestReplyPreview,
                latestReplyAt, resolvedAt, createTime, updateTime, null);
    }
}
