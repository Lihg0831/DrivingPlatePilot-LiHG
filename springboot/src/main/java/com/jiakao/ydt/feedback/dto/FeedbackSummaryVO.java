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
        LocalDateTime updateTime
) {}
