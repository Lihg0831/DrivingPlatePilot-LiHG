package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 驾校教练邀请码（§3.1）。
 */
@Data
@TableName("sys_school_invite_code")
public class SysSchoolInviteCode {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private String code;
    private Integer maxUses;
    private Integer usedCount;
    private LocalDateTime expiresAt;
    /** 1有效 0已作废 */
    private Integer status;
    private Long createdBy;
    private LocalDateTime createTime;
}
