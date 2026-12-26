package com.jiakao.ydt.coachai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 培训快捷标签扩写结构化评语响应（#7A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TrainingCommentExpandVO(
        String content,
        List<String> nextFocus,
        String imMessageDraft,
        String source) {

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_FALLBACK = "FALLBACK";

    public TrainingCommentExpandVO {
        nextFocus = List.copyOf(nextFocus == null ? List.of() : nextFocus);
    }
}
