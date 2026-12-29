package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 驾校评价申诉与管理员裁决记录（包 2 §2.1 / §6.2）。
 */
@Data
@TableName("biz_review_appeal")
public class BizReviewAppeal {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** FINAL_REVIEW / STAGE_REVIEW */
    private String reviewType;
    private Long reviewId;
    private Long schoolId;
    private Long appellantUserId;
    private String reason;
    private Long evidenceFileId;
    /** PENDING / UPHELD_HIDDEN / REJECTED */
    private String status;
    private Long handlerUserId;
    private String handleRemark;
    private LocalDateTime handledAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
