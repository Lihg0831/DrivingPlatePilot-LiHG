package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 通用敏感操作审计日志（§5.2）。
 */
@Data
@TableName("sys_audit_log")
public class SysAuditLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long operatorUserId;
    private String operatorUsername;
    private String operatorRole;
    private Long operatorSchoolId;
    private String module;
    private String action;
    private String resourceType;
    private String resourceId;
    private String summary;
    /** SUCCESS / FAILED */
    private String result;
    private String errorMessage;
    private String clientIp;
    private LocalDateTime createTime;
}
