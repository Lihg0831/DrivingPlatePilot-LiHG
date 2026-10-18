package com.jiakao.ydt.dto;

/**
 * A knowledge-base source attached to an AI response.
 */
public record AiSource(
        String id,
        Long questionId,
        Integer subject,
        String chapter,
        float score
) {
}
