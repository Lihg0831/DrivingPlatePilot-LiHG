package com.jiakao.ydt.alert.event;

import java.time.LocalDateTime;

/** 学员练车预约确认后发布的领域事件（供站外多通道通知等模块监听）。 */
public record AppointmentConfirmedEvent(
        Long appointmentId,
        Long schoolId,
        Long studentId,
        Long coachId,
        String subjectType,
        LocalDateTime appointmentTime
) {
}
