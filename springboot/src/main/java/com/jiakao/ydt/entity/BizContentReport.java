package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户内容举报与违规处置记录（§5.3）。
 */
@Data
@TableName("biz_content_report")
public class BizContentReport {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long reporterUserId;
    /** REVIEW / CHAT_MESSAGE */
    private String targetType;
    private Long targetId;
    private Long targetSchoolId;
    /** FRAUD_SOLICITATION / ABUSE / SPAM / FALSE_INFO / OTHER */
    private String reasonCode;
    private String detail;
    private String contentSnapshot;
    /** PENDING / RESOLVED_HIDDEN / REJECTED */
    private String status;
    private Long handlerUserId;
    private String handleRemark;
    private LocalDateTime handledAt;
    private LocalDateTime createTime;
}
