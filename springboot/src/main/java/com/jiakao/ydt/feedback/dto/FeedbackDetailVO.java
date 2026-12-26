package com.jiakao.ydt.feedback.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record FeedbackDetailVO(
        Long id,
        Long submitterUserId,
        String submitterName,
        String submitterRole,
        Long schoolId,
        String category,
        String categoryLabel,
        String urgency,
        String title,
        String content,
        Map<String, Object> contextSnapshot,
        String status,
        String latestReplyPreview,
        LocalDateTime latestReplyAt,
        LocalDateTime resolvedAt,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        List<FeedbackReplyVO> replies,
        FeedbackAiTriageVO aiTriage
) {
    /** 保留原 18 参重载构造器以确保既有调用零破坏兼容。 */
    public FeedbackDetailVO(
            Long id,
            Long submitterUserId,
            String submitterName,
            String submitterRole,
            Long schoolId,
            String category,
            String categoryLabel,
            String urgency,
            String title,
            String content,
            Map<String, Object> contextSnapshot,
            String status,
            String latestReplyPreview,
            LocalDateTime latestReplyAt,
            LocalDateTime resolvedAt,
            LocalDateTime createTime,
            LocalDateTime updateTime,
            List<FeedbackReplyVO> replies) {
        this(id, submitterUserId, submitterName, submitterRole, schoolId, category, categoryLabel,
                urgency, title, content, contextSnapshot, status, latestReplyPreview, latestReplyAt,
                resolvedAt, createTime, updateTime, replies, null);
    }
}
