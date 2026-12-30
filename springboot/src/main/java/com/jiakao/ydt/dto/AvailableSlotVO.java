package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 教练单日可约空闲时段视图（包 2 §5.2）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AvailableSlotVO {
    /** 规范时间字符串 yyyy-MM-dd HH:mm:ss */
    private String startTime;
    /** 规范时间字符串 yyyy-MM-dd HH:mm:ss */
    private String endTime;
    /** 展示区间，如 08:00 - 10:00 */
    private String label;
    private int durationMinutes;
    private boolean available;
    /** 不可约原因：已约满 / 教练请假 / 非排班时段 / 时段已过 / 学员时段冲突 */
    private String unavailableReason;
}
