package com.jiakao.ydt.extnotify.listener;

import com.jiakao.ydt.alert.event.AppointmentConfirmedEvent;
import com.jiakao.ydt.alert.event.EnrollmentSucceededEvent;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * 报名成功与练车预约确认事件监听器（FEAT-01）：
 * 事务提交后按用户站外提醒偏好与幂等去重键自动触发 SMS / Email / Webhook 通知，异常绝不反拖主事务。
 */
@Slf4j
@Component
public class ExternalNotifyEventListener {

    private static final DateTimeFormatter DISPLAY_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ExternalReminderService externalReminderService;
    private final SysStudentMapper studentMapper;
    @Nullable
    private final SysSchoolMapper schoolMapper;

    @Autowired
    public ExternalNotifyEventListener(
            ExternalReminderService externalReminderService,
            SysStudentMapper studentMapper,
            @Nullable SysSchoolMapper schoolMapper) {
        this.externalReminderService = Objects.requireNonNull(externalReminderService, "externalReminderService");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.schoolMapper = schoolMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onEnrollmentSucceeded(EnrollmentSucceededEvent event) {
        if (event == null || event.studentId() == null) {
            return;
        }
        try {
            Long userId = event.userId();
            if (userId == null) {
                SysStudent student = studentMapper.selectById(event.studentId());
                userId = student != null ? student.getUserId() : null;
            }
            if (userId == null) {
                return;
            }
            String schoolName = resolveSchoolName(event.schoolId(), event.schoolName());
            String title = "驾校报名成功通知";
            String content = "您已成功报名" + (schoolName == null ? "驾校" : "「" + schoolName + "」")
                    + "，请按指引完成后续学车与约考安排。";
            externalReminderService.dispatchEventNotification(
                    userId,
                    "ENROLLMENT_SUCCESS",
                    event.studentId(),
                    LocalDate.now(ExternalReminderService.SHANGHAI_ZONE).toString(),
                    title,
                    content,
                    null,
                    "/app/my-driving");
        } catch (Throwable ex) {
            log.warn("external_notify_enrollment_event_failed studentId={} errorType={}",
                    event.studentId(), ex.getClass().getSimpleName());
        }
    }

    /**
     * 兜底覆盖付费选班自动建档等发布 {@link StudentCoachAssignedEvent} 的路径，
     * 仅在学员报名日为当日时触发，并通过相同 {@code ENROLLMENT_SUCCESS} 去重键防重。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStudentCoachAssigned(StudentCoachAssignedEvent event) {
        if (event == null || event.studentId() == null) {
            return;
        }
        try {
            SysStudent student = studentMapper.selectById(event.studentId());
            if (student == null || student.getUserId() == null || student.getEnrollDate() == null) {
                return;
            }
            LocalDate today = LocalDate.now(ExternalReminderService.SHANGHAI_ZONE);
            if (!today.equals(student.getEnrollDate())) {
                return;
            }
            String schoolName = resolveSchoolName(event.schoolId(), null);
            String title = "驾校报名成功通知";
            String content = "您已成功报名" + (schoolName == null ? "驾校" : "「" + schoolName + "」")
                    + "，系统已同步为您分配指导教练，请按指引开展学车。";
            externalReminderService.dispatchEventNotification(
                    student.getUserId(),
                    "ENROLLMENT_SUCCESS",
                    student.getId(),
                    today.toString(),
                    title,
                    content,
                    null,
                    "/app/my-driving");
        } catch (Throwable ex) {
            log.warn("external_notify_coach_assigned_failed studentId={} errorType={}",
                    event.studentId(), ex.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAppointmentConfirmed(AppointmentConfirmedEvent event) {
        if (event == null || event.studentId() == null) {
            return;
        }
        try {
            SysStudent student = studentMapper.selectById(event.studentId());
            if (student == null || student.getUserId() == null) {
                return;
            }
            String subjectLabel = switch (event.subjectType() == null ? "" : event.subjectType().trim().toUpperCase(Locale.ROOT)) {
                case "SUBJECT2" -> "科目二练车预约";
                case "SUBJECT3" -> "科目三练车预约";
                default -> "练车预约";
            };
            String timeText = event.appointmentTime() != null
                    ? event.appointmentTime().format(DISPLAY_TIME_FMT)
                    : "近期时段";
            String title = "练车预约确认通知";
            String content = "您的" + subjectLabel + "（" + timeText + "）已确认，请提前安排出行。";
            externalReminderService.dispatchEventNotification(
                    student.getUserId(),
                    "APPOINTMENT_CONFIRMED",
                    event.appointmentId() != null ? event.appointmentId() : event.studentId(),
                    "BOOKED",
                    title,
                    content,
                    event.appointmentTime(),
                    "/app/appointments");
        } catch (Throwable ex) {
            log.warn("external_notify_appointment_event_failed appointmentId={} errorType={}",
                    event.appointmentId(), ex.getClass().getSimpleName());
        }
    }

    @Nullable
    private String resolveSchoolName(@Nullable Long schoolId, @Nullable String providedName) {
        if (providedName != null && !providedName.isBlank()) {
            return providedName.trim();
        }
        if (schoolId == null || schoolMapper == null) {
            return null;
        }
        SysSchool school = schoolMapper.selectById(schoolId);
        return school != null && school.getName() != null && !school.getName().isBlank()
                ? school.getName().trim()
                : null;
    }
}
