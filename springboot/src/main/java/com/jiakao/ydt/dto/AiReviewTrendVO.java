package com.jiakao.ydt.dto;

import java.util.List;

/**
 * Structured time-series & star-distribution payload for student review trend visualization,
 * shared by Homepage AI Chat inline charts and Workspace Dashboard.
 */
public record AiReviewTrendVO(
        String type,
        String title,
        String scopeLabel,
        int windowDays,
        long totalReviews,
        double avgSchoolStars,
        double avgCoachStars,
        double positiveRatePct,
        long lowStarCount,
        List<StarBucket> starDistribution,
        List<TrendPoint> points) {

    public static final String TYPE_REVIEW_TREND = "review_trend";

    public AiReviewTrendVO {
        type = (type == null || type.isBlank()) ? TYPE_REVIEW_TREND : type.trim();
        title = title == null ? "" : title.trim();
        scopeLabel = scopeLabel == null ? "" : scopeLabel.trim();
        starDistribution = List.copyOf(starDistribution == null ? List.of() : starDistribution);
        points = List.copyOf(points == null ? List.of() : points);
    }

    public static AiReviewTrendVO empty(String scopeLabel, int windowDays) {
        int safeDays = Math.max(7, Math.min(365, windowDays));
        return new AiReviewTrendVO(
                TYPE_REVIEW_TREND,
                "近 " + safeDays + " 天学员评价趋势",
                scopeLabel == null || scopeLabel.isBlank() ? "公开学员评价" : scopeLabel,
                safeDays,
                0L,
                0.0,
                0.0,
                0.0,
                0L,
                defaultEmptyStars(),
                List.of());
    }

    public static List<StarBucket> defaultEmptyStars() {
        return List.of(
                new StarBucket(5, 0L, 0.0),
                new StarBucket(4, 0L, 0.0),
                new StarBucket(3, 0L, 0.0),
                new StarBucket(2, 0L, 0.0),
                new StarBucket(1, 0L, 0.0));
    }

    public record StarBucket(int stars, long count, double ratioPct) {
    }

    public record TrendPoint(
            String label,
            long reviewCount,
            double avgSchoolStars,
            double avgCoachStars,
            double positiveRatePct) {
        public TrendPoint {
            label = label == null ? "" : label.trim();
        }
    }
}
