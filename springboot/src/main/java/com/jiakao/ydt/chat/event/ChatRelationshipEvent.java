package com.jiakao.ydt.chat.event;

/**
 * 业务关系变更领域事件（供多角色实时通信同步固定业务群与会话只读状态）。
 */
public record ChatRelationshipEvent(
        Type type,
        Long schoolId,
        Long coachId,
        Long studentId,
        Long userId,
        Integer statusOrStage
) {
    public enum Type {
        SCHOOL_CREATED,
        SCHOOL_STATUS_CHANGED,
        COACH_CREATED,
        STUDENT_STAGE_CHANGED,
        USER_STATUS_CHANGED,
        APPOINTMENT_CHANGED
    }

    public static ChatRelationshipEvent schoolCreated(Long schoolId) {
        return new ChatRelationshipEvent(Type.SCHOOL_CREATED, schoolId, null, null, null, 1);
    }

    public static ChatRelationshipEvent schoolStatusChanged(Long schoolId, int status) {
        return new ChatRelationshipEvent(Type.SCHOOL_STATUS_CHANGED, schoolId, null, null, null, status);
    }

    public static ChatRelationshipEvent coachCreated(Long schoolId, Long coachId, Long coachUserId) {
        return new ChatRelationshipEvent(Type.COACH_CREATED, schoolId, coachId, null, coachUserId, 1);
    }

    public static ChatRelationshipEvent studentStageChanged(Long studentId, int newStage) {
        return new ChatRelationshipEvent(Type.STUDENT_STAGE_CHANGED, null, null, studentId, null, newStage);
    }

    public static ChatRelationshipEvent userStatusChanged(Long userId, int newStatus) {
        return new ChatRelationshipEvent(Type.USER_STATUS_CHANGED, null, null, null, userId, newStatus);
    }

    public static ChatRelationshipEvent appointmentChanged(Long studentId, Long coachId) {
        return new ChatRelationshipEvent(Type.APPOINTMENT_CHANGED, null, coachId, studentId, null, null);
    }
}
