package com.jiakao.ydt.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 分阶段评价与驾校评价管理视图对象（包 2 §6.2）。
 */
@Data
public class StageReviewVO {
    private Long id;
    /** FINAL_REVIEW / STAGE_REVIEW */
    private String reviewType;
    private Long studentUserId;
    private String reviewerLabel;
    private Long schoolId;
    private String schoolName;
    private Long coachId;
    private String coachName;
    /** SUBJECT2 / SUBJECT3 / GRADUATION（总评时为 null） */
    private String stageCode;
    private Integer schoolStars;
    private Integer coachStars;
    private String content;
    private Integer hidden;
    private String schoolReply;
    private LocalDateTime schoolReplyAt;
    private Boolean hasPendingAppeal;
    private String latestAppealStatus;
    private LocalDateTime createTime;
}
