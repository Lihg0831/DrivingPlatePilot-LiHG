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
        List<FeedbackReplyVO> replies
) {}
