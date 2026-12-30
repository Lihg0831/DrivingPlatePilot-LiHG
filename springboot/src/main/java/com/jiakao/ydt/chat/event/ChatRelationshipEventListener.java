package com.jiakao.ydt.chat.event;

import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.SysStudentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 监听核心教学/组织关系领域事件，事务提交后异步/非阻塞同步固定业务群与会话只读状态。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatRelationshipEventListener {

    private final ChatGroupSyncService groupSyncService;
    private final SysStudentMapper studentMapper;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStudentCoachAssigned(StudentCoachAssignedEvent event) {
        if (event == null || event.studentId() == null) {
            return;
        }
        try {
            SysStudent st = studentMapper.selectById(event.studentId());
            if (st != null) {
                groupSyncService.onStudentEnrolled(st.getUserId(), event.schoolId(), event.coachId());
            }
        } catch (RuntimeException ex) {
            log.warn("chat_sync_student_assigned_failed studentId={} error={}", event.studentId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRelationshipEvent(ChatRelationshipEvent event) {
        if (event == null || event.type() == null) {
            return;
        }
        try {
            switch (event.type()) {
                case SCHOOL_CREATED -> groupSyncService.syncSchoolCoachGroup(event.schoolId());
                case SCHOOL_STATUS_CHANGED -> groupSyncService.onSchoolStatusChanged(
                        event.schoolId(), event.statusOrStage() == null ? 1 : event.statusOrStage());
                case COACH_CREATED -> {
                    groupSyncService.syncSchoolCoachGroup(event.schoolId());
                    groupSyncService.syncCoachStudentGroup(event.coachId());
                }
                case STUDENT_STAGE_CHANGED -> groupSyncService.onStudentStageChanged(
                        event.studentId(), event.statusOrStage() == null ? 1 : event.statusOrStage());
                case USER_STATUS_CHANGED -> groupSyncService.onUserStatusChanged(
                        event.userId(), event.statusOrStage() == null ? 1 : event.statusOrStage());
                case APPOINTMENT_CHANGED -> groupSyncService.onAppointmentStatusChanged(
                        event.studentId(), event.coachId());
                case STUDENT_COACH_CHANGED -> groupSyncService.onStudentCoachChanged(
                        event.schoolId(), event.previousCoachId(), event.coachId(), event.studentId(), event.userId());
                case STUDENT_WITHDRAWN -> groupSyncService.onStudentWithdrawn(
                        event.schoolId(), event.coachId(), event.studentId(), event.userId());
            }
        } catch (RuntimeException ex) {
            log.warn("chat_relationship_event_failed type={} error={}", event.type(), ex.getMessage());
        }
    }
}
