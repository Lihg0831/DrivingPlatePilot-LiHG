package com.jiakao.ydt.reviewinsight.dto;

import java.util.List;

/**
 * 工作台（驾校 / 教练 / 管理员）口碑洞察响应模型。
 */
public record WorkspaceReviewInsightVO(
        ReviewInsightVO primary,
        List<CoachInsightBriefVO> highlightCoaches,
        List<CoachInsightBriefVO> attentionCoaches,
        int cooldownRemainingSeconds) {

    public WorkspaceReviewInsightVO {
        highlightCoaches = List.copyOf(highlightCoaches == null ? List.of() : highlightCoaches);
        attentionCoaches = List.copyOf(attentionCoaches == null ? List.of() : attentionCoaches);
    }
}
