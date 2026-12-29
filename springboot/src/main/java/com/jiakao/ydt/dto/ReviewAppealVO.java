package com.jiakao.ydt.dto;

import com.jiakao.ydt.entity.BizReviewAppeal;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 驾校评价申诉与管理员裁决视图对象（包 2 §6.2）。
 */
@Data
public class ReviewAppealVO {
    private Long id;
    private String reviewType;
    private Long reviewId;
    private Long schoolId;
    private String schoolName;
    private Long appellantUserId;
    private String appellantName;
    private String reviewContentSnapshot;
    private Integer reviewSchoolStars;
    private Integer reviewCoachStars;
    private String reason;
    private Long evidenceFileId;
    private String evidenceUrl;
    private String status;
    private Long handlerUserId;
    private String handlerName;
    private String handleRemark;
    private LocalDateTime handledAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static ReviewAppealVO from(
            BizReviewAppeal a,
            String schoolName,
            String appellantName,
            String handlerName,
            String reviewContentSnapshot,
            Integer reviewSchoolStars,
            Integer reviewCoachStars,
            String evidenceUrl) {
        ReviewAppealVO vo = new ReviewAppealVO();
        vo.setId(a.getId());
        vo.setReviewType(a.getReviewType());
        vo.setReviewId(a.getReviewId());
        vo.setSchoolId(a.getSchoolId());
        vo.setSchoolName(schoolName);
        vo.setAppellantUserId(a.getAppellantUserId());
        vo.setAppellantName(appellantName);
        vo.setReviewContentSnapshot(reviewContentSnapshot);
        vo.setReviewSchoolStars(reviewSchoolStars);
        vo.setReviewCoachStars(reviewCoachStars);
        vo.setReason(a.getReason());
        vo.setEvidenceFileId(a.getEvidenceFileId());
        vo.setEvidenceUrl(evidenceUrl);
        vo.setStatus(a.getStatus());
        vo.setHandlerUserId(a.getHandlerUserId());
        vo.setHandlerName(handlerName);
        vo.setHandleRemark(a.getHandleRemark());
        vo.setHandledAt(a.getHandledAt());
        vo.setCreateTime(a.getCreateTime());
        vo.setUpdateTime(a.getUpdateTime());
        return vo;
    }
}
