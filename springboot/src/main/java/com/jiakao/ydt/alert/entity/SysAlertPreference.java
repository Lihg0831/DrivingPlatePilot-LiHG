package com.jiakao.ydt.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_alert_preference")
public class SysAlertPreference {
    @TableId(type = IdType.INPUT)
    private Long userId;
    /** SCHOOL / COACH */
    private String roleCode;
    /** 0=否 1=是（方案 A 高危自动直发开关） */
    private Integer autoForwardEnabled;
    /** 同规则同对象冷却小时数（1-168） */
    private Integer cooldownHours;
    private LocalDateTime updateTime;
}
