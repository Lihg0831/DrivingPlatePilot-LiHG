package com.jiakao.ydt.extnotify.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 站外提醒幂等防重与投递日志（V20261233 biz_external_reminder_log）。
 */
@Data
@TableName("biz_external_reminder_log")
public class BizExternalReminderLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 提醒类型：EXAM_24H / APPT_2H / TEST */
    private String reminderType;

    /** 关联业务 ID（0 表示手动测试） */
    private Long targetId;

    /** 通道类型：EMAIL / WEBHOOK / DEV_LOG */
    private String channelType;

    /** 脱敏目标（邮箱掩码或去 query/fragment 的 URL） */
    private String targetMasked;

    /** 幂等防重去重键 */
    private String dedupKey;

    /** 状态：SENT / DEGRADED_DEV_LOG / FAILED */
    private String status;

    /** 失败脱敏摘要 */
    private String errorMessage;

    private LocalDateTime sentAt;
}
