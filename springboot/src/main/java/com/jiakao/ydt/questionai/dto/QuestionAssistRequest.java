package com.jiakao.ydt.questionai.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 新增/编辑单题即时 AI 质检与解析助手请求体（#10A）。
 */
public record QuestionAssistRequest(
        Long questionId,
        Integer subject,
        @JsonProperty("qType") @JsonAlias("qtype") Integer qType,
        String title,
        String optionA,
        String optionB,
        String optionC,
        String optionD,
        String answer,
        String chapter,
        String analysis) {
}
