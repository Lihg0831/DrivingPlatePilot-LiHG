package com.jiakao.ydt.alert.event;

/** 学员分配/绑定教练后发布的领域事件（供驾校端实时监测教练负荷与生源变化）。 */
public record StudentCoachAssignedEvent(
        Long schoolId,
        Long coachId,
        Long studentId) {
}
