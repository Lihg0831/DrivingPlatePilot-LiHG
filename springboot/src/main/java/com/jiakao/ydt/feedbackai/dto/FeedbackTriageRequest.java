package com.jiakao.ydt.feedbackai.dto;

/**
 * 手动触发单条反馈 AI 分诊请求体。
 */
public record FeedbackTriageRequest(Boolean forceRefresh) {

    public boolean isForceRefresh() {
        return Boolean.TRUE.equals(forceRefresh);
    }
}
