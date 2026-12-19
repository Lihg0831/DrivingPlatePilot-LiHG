package com.jiakao.ydt.agent.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Student-owned scope for a driving practice advice request.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DrivingAgentRequest(
        Integer subject,
        Integer windowDays,
        String goal,
        Integer topK,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        StudentPreferences preferences
) {

    /**
     * 兼容旧四参构造器（未提供个性化偏好时 preferences 为 null）。
     */
    public DrivingAgentRequest(Integer subject, Integer windowDays, String goal, Integer topK) {
        this(subject, windowDays, goal, topK, null);
    }
}
