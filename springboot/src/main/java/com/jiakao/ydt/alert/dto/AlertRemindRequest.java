package com.jiakao.ydt.alert.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AlertRemindRequest {

    /** COACH (SCHOOL -> COACH) 或 STUDENT (COACH -> STUDENT) */
    @NotBlank(message = "提醒对象类型不能为空")
    private String targetType;

    /** sys_coach.id 或 sys_student.id */
    @NotNull(message = "提醒对象编号不能为空")
    private Long targetId;

    @Size(max = 64, message = "规则编码过长")
    private String ruleCode;

    @NotBlank(message = "提醒标题不能为空")
    @Size(max = 128, message = "提醒标题不能超过 128 字")
    private String title;

    @NotBlank(message = "提醒内容不能为空")
    @Size(max = 512, message = "提醒内容不能超过 512 字")
    private String content;

    /** 可选：关联来源预警 ID，发送成功后自动将其标记为 HANDLED */
    private Long sourceAlertId;
}
