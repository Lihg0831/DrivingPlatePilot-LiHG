package com.jiakao.ydt.compliance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_account_deletion_request")
public class BizAccountDeletionRequest {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** PENDING_COOLDOWN / CANCELLED / COMPLETED */
    private String status;
    private LocalDateTime cooldownUntil;
    private String reason;
    /** SMS_OTP / EMAIL_OTP */
    private String verifiedByChannel;
    private LocalDateTime executedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
