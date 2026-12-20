package com.jiakao.ydt.alert.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class AlertPreferenceRequest {

    @NotNull(message = "自动直发开关不能为空")
    private Boolean autoForwardEnabled;

    @NotNull(message = "冷却时长不能为空")
    @Min(value = 1, message = "冷却时长至少为 1 小时")
    @Max(value = 168, message = "冷却时长最多为 168 小时")
    private Integer cooldownHours;
}
