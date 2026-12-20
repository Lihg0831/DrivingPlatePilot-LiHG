package com.jiakao.ydt.alert.event;

/** 学员提交教练/驾校评价后发布的领域事件（供驾校端实时监测教练评价质量）。 */
public record CoachReviewSubmittedEvent(
        Long reviewId,
        Long schoolId,
        Long coachId,
        Integer coachStars,
        Integer schoolStars,
        String content) {
}
