package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 教练周排班模板（包 2 §2.1 / §5.2）。
 */
@Data
@TableName("biz_coach_schedule")
public class BizCoachSchedule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private Long coachId;
    /** 1=周一 .. 7=周日 */
    private Integer dayOfWeek;
    private LocalTime startTime;
    private LocalTime endTime;
    private Integer slotMinutes;
    /** 1启用 0停用 */
    private Integer enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
