package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("sys_school")
public class SysSchool {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String city;
    private String shortName;
    private String licenseNo;
    private String address;
    private String contactPhone;
    private String contactEmail;
    private String contactName;
    private String workHours;
    private BigDecimal priceC1;
    private BigDecimal priceC2;
    private Long userId;
    private Integer status;
    private String auditStatus;
    private String auditRemark;
    private Long auditedBy;
    private LocalDateTime auditedAt;
    @JsonIgnore
    private Long licenseAttachmentFileId;
    @TableField(select = false)
    private Long ocrTaskId;
    @TableField(exist = false)
    private String licenseAttachmentUrl;
    private BigDecimal minHoursSubject2;
    private BigDecimal minHoursSubject3;
    /** 0提示WARN 1硬阻断BLOCK */
    private Integer strictHoursEnforcement;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
