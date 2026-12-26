package com.jiakao.ydt.questionai.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.jiakao.ydt.entity.BizQuestion;

/**
 * 完整权威题目快照 VO（#10A）。
 *
 * <p>保留所有可空字段原值（绝不将 {@code null} 转为空串），供体检抽屉跳编辑与批量补全保存安全构造
 * {@code PUT /api/questions/{id}} 请求体。</p>
 */
public record QuestionSnapshotVO(
        Long id,
        Integer subject,
        @JsonProperty("qType") @JsonAlias("qtype") Integer qType,
        String title,
        String optionA,
        String optionB,
        String optionC,
        String optionD,
        String answer,
        String analysis,
        String chapter,
        String imageUrl,
        boolean hasFormatAnomaly,
        String formatAnomalyReason) {

    public static QuestionSnapshotVO from(BizQuestion q, String formatAnomalyReason) {
        boolean anomaly = formatAnomalyReason != null && !formatAnomalyReason.isBlank();
        return new QuestionSnapshotVO(
                q.getId(),
                q.getSubject(),
                q.getQType(),
                q.getTitle(),
                q.getOptionA(),
                q.getOptionB(),
                q.getOptionC(),
                q.getOptionD(),
                q.getAnswer(),
                q.getAnalysis(),
                q.getChapter(),
                q.getImageUrl(),
                anomaly,
                anomaly ? formatAnomalyReason : null);
    }
}
