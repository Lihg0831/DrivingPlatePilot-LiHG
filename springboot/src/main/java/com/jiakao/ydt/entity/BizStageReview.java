package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学员分阶段评价（包 2 §2.1 / §6.2，独立建表以保护 biz_review.uk_student_user）。
 */
@Data
@TableName("biz_stage_review")
public class BizStageReview {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long studentUserId;
    private Long schoolId;
    private Long coachId;
    /** SUBJECT2 / SUBJECT3 / GRADUATION */
    private String stageCode;
    private Integer schoolStars;
    private Integer coachStars;
    private String content;
    /** 0正常 1已屏蔽 */
    private Integer hidden;
    private String schoolReply;
    private Long schoolReplyBy;
    private LocalDateTime schoolReplyAt;
    private LocalDateTime createTime;
}
