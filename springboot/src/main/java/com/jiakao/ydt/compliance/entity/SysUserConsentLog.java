package com.jiakao.ydt.compliance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_user_consent_log")
public class SysUserConsentLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String docType;
    private String version;
    /** ACCEPT / WITHDRAW */
    private String action;
    private String ipHash;
    private String uaSummary;
    private LocalDateTime createdAt;
}
