package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalTime;

/**
 * 教练周排班时段请求（包 2 §5.2）。
 */
@Data
public class CoachScheduleSlotRequest {
    /** 1=周一 .. 7=周日 */
    @NotNull
    @Min(1)
    @Max(7)
    private Integer dayOfWeek;

    @NotNull
    private LocalTime startTime;

    @NotNull
    private LocalTime endTime;

    /** 单节默认时长（60/90/120/180，默认 120） */
    private Integer slotMinutes = 120;

    /** 1启用 0停用（默认 1） */
    private Integer enabled = 1;
}
