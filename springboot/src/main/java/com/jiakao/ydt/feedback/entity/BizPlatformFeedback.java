package com.jiakao.ydt.feedback.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_platform_feedback")
public class BizPlatformFeedback {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long submitterUserId;
    private String submitterRole;
    private Long schoolId;
    private String category;
    private String urgency;
    private String title;
    private String content;
    private String contextSnapshotJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String aiSentiment;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String aiUrgency;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String aiClusterKey;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String aiSummary;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String aiTriageSource;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime aiTriagedAt;
    private String status;
    private Integer unreadByAdmin;
    private Integer unreadBySubmitter;
    private String latestReplyPreview;
    private LocalDateTime latestReplyAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
