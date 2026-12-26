package com.jiakao.ydt.reviewinsight.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 单目标 AI 口碑多维洞察统一 VO（跨公开查询、驾校详情、选校对比与工作台复用）。
 */
public record ReviewInsightVO(
        String targetType,
        Long targetId,
        String status,
        int reviewCount,
        int textReviewCount,
        double avgStars,
        String summaryText,
        List<InsightDimensionVO> dimensions,
        List<InsightTagVO> pros,
        List<InsightTagVO> cons,
        boolean aiGenerated,
        LocalDateTime generatedAt) {

    public static final String STATUS_READY = "READY";
    public static final String STATUS_EMPTY = "EMPTY";

    public ReviewInsightVO {
        dimensions = List.copyOf(dimensions == null ? List.of() : dimensions);
        pros = List.copyOf(pros == null ? List.of() : pros);
        cons = List.copyOf(cons == null ? List.of() : cons);
    }
}
