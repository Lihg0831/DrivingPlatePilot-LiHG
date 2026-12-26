package com.jiakao.ydt.reviewinsight.dto;

/**
 * 5 维口碑语义评分项（无提及维度 {@code mentionCount = 0} 且 {@code score = null}，绝不造假）。
 */
public record InsightDimensionVO(
        String key,
        String label,
        Double score,
        int mentionCount) {
}
