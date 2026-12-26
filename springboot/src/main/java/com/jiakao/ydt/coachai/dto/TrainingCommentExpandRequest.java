package com.jiakao.ydt.coachai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.List;

/**
 * 培训快捷标签一键扩写结构化评语请求（#7A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TrainingCommentExpandRequest(
        Long studentId,
        String subjectType,
        Integer score,
        BigDecimal durationHours,
        String tone,
        List<String> tags,
        String rawNotes) {
}
