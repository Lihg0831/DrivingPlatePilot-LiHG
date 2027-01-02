package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_coach")
public class SysCoach {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long schoolId;
    private String licenseNo;
    private String specialty;
    private String intro;
    private String auditStatus;
    private String auditRemark;
    private Long auditedBy;
    private LocalDateTime auditedAt;
    private String invitedByCode;
    @JsonIgnore
    private Long licenseAttachmentFileId;
    @TableField(select = false)
    private Long ocrTaskId;
    @TableField(exist = false)
    private String licenseAttachmentUrl;
    private LocalDateTime createTime;
}
