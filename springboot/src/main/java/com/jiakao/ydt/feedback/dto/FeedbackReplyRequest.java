package com.jiakao.ydt.feedback.dto;

public record FeedbackReplyRequest(
        String content,
        String targetStatus
) {}
