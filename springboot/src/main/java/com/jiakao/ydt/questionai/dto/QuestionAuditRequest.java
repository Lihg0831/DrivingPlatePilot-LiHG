package com.jiakao.ydt.questionai.dto;

/**
 * 题库一键体检请求体（subject 为 null 表示全科目）。
 */
public record QuestionAuditRequest(Integer subject) {
}
