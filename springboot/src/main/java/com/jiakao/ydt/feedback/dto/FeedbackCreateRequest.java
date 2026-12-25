package com.jiakao.ydt.feedback.dto;

public record FeedbackCreateRequest(
        String category,
        String urgency,
        String title,
        String content
) {}
