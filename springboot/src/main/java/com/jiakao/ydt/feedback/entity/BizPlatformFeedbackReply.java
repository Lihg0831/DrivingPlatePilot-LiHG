package com.jiakao.ydt.feedback.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_platform_feedback_reply")
public class BizPlatformFeedbackReply {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long feedbackId;
    private Long senderUserId;
    private String senderRole;
    private String senderNameSnapshot;
    private String content;
    private String statusAfter;
    private LocalDateTime createTime;
}
