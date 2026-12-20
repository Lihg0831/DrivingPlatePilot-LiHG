package com.jiakao.ydt.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_alert_notification")
public class BizAlertNotification {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private Long recipientUserId;
    /** SCHOOL / COACH / STUDENT */
    private String recipientRole;
    /** NULL 表示系统自动预警 */
    private Long senderUserId;
    /** SYSTEM / SCHOOL / COACH */
    private String senderRole;
    /** MONITOR_ALERT / ACTION_REMINDER */
    private String alertType;
    /** 规则编码或 MANUAL_REMINDER */
    private String ruleCode;
    /** HIGH / MEDIUM / INFO */
    private String severity;
    /** COACH / STUDENT */
    private String targetType;
    /** sys_coach.id 或 sys_student.id */
    private Long targetId;
    private String targetName;
    private String title;
    private String content;
    private String actionPath;
    private String dedupKey;
    /** UNREAD / READ / HANDLED */
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime readTime;
}
