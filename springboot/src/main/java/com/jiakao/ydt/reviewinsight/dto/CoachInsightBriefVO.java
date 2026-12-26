package com.jiakao.ydt.reviewinsight.dto;

import java.util.List;

/**
 * 驾校工作台本校教练口碑亮点/待整改简要项。
 */
public record CoachInsightBriefVO(
        Long coachId,
        String coachName,
        int reviewCount,
        double avgStars,
        List<String> topTags) {

    public CoachInsightBriefVO {
        topTags = List.copyOf(topTags == null ? List.of() : topTags);
    }
}
