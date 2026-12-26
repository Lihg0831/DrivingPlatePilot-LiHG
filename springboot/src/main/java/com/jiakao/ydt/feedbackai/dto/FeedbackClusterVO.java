package com.jiakao.ydt.feedbackai.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 共性反馈工单聚类摘要项（#9）。
 */
public record FeedbackClusterVO(
        String clusterKey,
        String clusterLabel,
        int openCount,
        int totalCount,
        int highUrgencyCount,
        LocalDateTime latestAt,
        List<Long> sampleIds) {

    public FeedbackClusterVO {
        sampleIds = List.copyOf(sampleIds == null ? List.of() : sampleIds);
    }
}
