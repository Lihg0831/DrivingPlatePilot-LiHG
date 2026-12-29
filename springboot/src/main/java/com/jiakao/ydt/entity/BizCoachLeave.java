package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 教练请假与调休屏蔽（包 2 §2.1 / §5.2）。
 */
@Data
@TableName("biz_coach_leave")
public class BizCoachLeave {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private Long coachId;
    private LocalDateTime leaveStart;
    private LocalDateTime leaveEnd;
    private String reason;
    /** PENDING / APPROVED / REJECTED / CANCELLED */
    private String status;
    private Long reviewerUserId;
    private String reviewRemark;
    private LocalDateTime reviewedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
