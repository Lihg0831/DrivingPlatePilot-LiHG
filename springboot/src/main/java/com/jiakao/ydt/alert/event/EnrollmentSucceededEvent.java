package com.jiakao.ydt.alert.event;

/** 学员报名驾校成功后发布的领域事件（供站外多通道通知等模块监听）。 */
public record EnrollmentSucceededEvent(
        Long schoolId,
        Long studentId,
        Long userId,
        Long enrollmentId,
        String schoolName
) {
}
