package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_review")
public class BizReview {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long studentUserId;
    private Long schoolId;
    private Long coachId;
    private Integer schoolStars;
    private Integer coachStars;
    private String content;
    /** 0正常 1因违规被管理员屏蔽 */
    private Integer hidden;
    private String schoolReply;
    private Long schoolReplyBy;
    private LocalDateTime schoolReplyAt;
    private LocalDateTime createTime;
}

