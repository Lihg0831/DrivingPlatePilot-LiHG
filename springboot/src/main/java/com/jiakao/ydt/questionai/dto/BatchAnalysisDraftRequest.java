package com.jiakao.ydt.questionai.dto;

import java.util.List;

/**
 * 缺失解析批量生成待审草稿请求体（强限 1..10 题）。
 */
public record BatchAnalysisDraftRequest(List<Long> questionIds) {
}
