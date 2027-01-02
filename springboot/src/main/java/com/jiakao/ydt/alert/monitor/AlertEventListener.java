package com.jiakao.ydt.alert.monitor;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.event.CoachReviewSubmittedEvent;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.alert.event.MockExamSubmittedEvent;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.observability.TraceMdcSupport;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 业务事件驱动的实时预警监听器（事务提交后有界异步执行，绝不阻塞或回滚业务主事务）。
 */
@Slf4j
@Component
public class AlertEventListener {

    private static final Set<String> MOCK_EVENT_RULES = Set.of(
            CoachStudentMonitorEngine.RULE_MOCK_LOW,
            CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK);

    private static final Set<String> REAL_EXAM_EVENT_RULES = Set.of(
            CoachStudentMonitorEngine.RULE_EXAM_REPEAT_FAIL,
            CoachStudentMonitorEngine.RULE_REAL_EXAM_FAIL_ONCE,
            CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK);

    private final AlertProperties alertProperties;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final CoachStudentDetailCollector coachDetailCollector;
    private final CoachStudentMonitorEngine coachMonitorEngine;
    private final AlertNotificationService alertNotificationService;
    private final SchoolAlertMonitorHook schoolAlertMonitorHook;
    private final Executor executor;
    private final ThreadPoolExecutor ownedPool;

    @Autowired
    public AlertEventListener(
            AlertProperties alertProperties,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            ObjectProvider<SchoolAlertMonitorHook> schoolHookProvider) {
        this.alertProperties = alertProperties;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine;
        this.alertNotificationService = alertNotificationService;
        this.schoolAlertMonitorHook = schoolHookProvider == null ? null : schoolHookProvider.getIfAvailable();
        AtomicInteger idx = new AtomicInteger(1);
        this.ownedPool = new ThreadPoolExecutor(
                1, 2, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(128),
                r -> {
                    Thread t = new Thread(r, "alert-monitor-" + idx.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
        this.executor = this.ownedPool;
    }

    /** 仅供单元测试注入同步执行器。 */
    public AlertEventListener(
            AlertProperties alertProperties,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            SchoolAlertMonitorHook schoolAlertMonitorHook,
            Executor executor) {
        this.alertProperties = alertProperties;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine;
        this.alertNotificationService = alertNotificationService;
        this.schoolAlertMonitorHook = schoolAlertMonitorHook;
        this.executor = executor == null ? Runnable::run : executor;
        this.ownedPool = null;
    }

    @PreDestroy
    public void shutdown() {
        if (ownedPool != null) {
            ownedPool.shutdownNow();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMockExamSubmitted(MockExamSubmittedEvent event) {
        if (event == null || event.userId() == null || !alertProperties.isEnabled()) {
            return;
        }
        submitSafe("mock_exam", () -> handleMockExamSubmitted(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onExamResultRecorded(ExamResultRecordedEvent event) {
        if (event == null || event.studentId() == null || !alertProperties.isEnabled()) {
            return;
        }
        submitSafe("exam_result", () -> handleExamResultRecorded(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCoachReviewSubmitted(CoachReviewSubmittedEvent event) {
        if (event == null || event.schoolId() == null || event.coachId() == null || !alertProperties.isEnabled()) {
            return;
        }
        submitSafe("coach_review", () -> {
            if (schoolAlertMonitorHook != null) {
                schoolAlertMonitorHook.onCoachEvent(event.schoolId(), event.coachId(), "COACH_REVIEW");
            }
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStudentCoachAssigned(StudentCoachAssignedEvent event) {
        if (event == null || event.schoolId() == null || event.coachId() == null || !alertProperties.isEnabled()) {
            return;
        }
        submitSafe("student_assigned", () -> {
            if (schoolAlertMonitorHook != null) {
                schoolAlertMonitorHook.onCoachEvent(event.schoolId(), event.coachId(), "STUDENT_ASSIGNED");
            }
        });
    }

    void handleMockExamSubmitted(MockExamSubmittedEvent event) {
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, event.userId())
                .last("LIMIT 1"));
        if (student == null || student.getSchoolId() == null || student.getCoachId() == null) {
            return;
        }
        SysCoach coach = coachMapper.selectById(student.getCoachId());
        if (coach == null || coach.getUserId() == null) {
            return;
        }
        evaluateAndEmitForCoach(student, coach, MOCK_EVENT_RULES,
                event.submittedAt() == null ? LocalDateTime.now() : event.submittedAt());
    }

    void handleExamResultRecorded(ExamResultRecordedEvent event) {
        SysStudent student = studentMapper.selectById(event.studentId());
        if (student == null || student.getSchoolId() == null || student.getCoachId() == null) {
            return;
        }
        SysCoach coach = coachMapper.selectById(student.getCoachId());
        if (coach != null && coach.getUserId() != null) {
            evaluateAndEmitForCoach(student, coach, REAL_EXAM_EVENT_RULES, LocalDateTime.now());
        }
        if (schoolAlertMonitorHook != null) {
            schoolAlertMonitorHook.onCoachEvent(student.getSchoolId(), student.getCoachId(), "EXAM_RESULT");
        }
    }

    private void evaluateAndEmitForCoach(
            SysStudent student,
            SysCoach coach,
            Set<String> allowedRules,
            LocalDateTime cutoff) {
        int windowDays = Math.max(7, alertProperties.getThresholds().getCoachMonitorMockWindowDays());
        CoachStudentDetailFacts.Snapshot snapshot = coachDetailCollector.collectSingleStudent(
                student.getSchoolId(), coach.getId(), coach.getUserId(), student.getId(), windowDays, cutoff);
        if (snapshot == null || snapshot.students().isEmpty()) {
            return;
        }
        CoachStudentDetailFacts.StudentPortrait portrait = snapshot.students().get(0);
        LocalDate today = cutoff.toLocalDate();
        CoachStudentMonitorEngine.StudentFinding finding = coachMonitorEngine.evaluateStudent(portrait, today);
        for (CoachStudentMonitorEngine.RuleHit hit : finding.hits()) {
            if (!allowedRules.contains(hit.ruleCode())) {
                continue;
            }
            String title = portrait.displayName() + " · " + hit.reminderTitle();
            String content = portrait.displayName() + "（" + portrait.stageLabel() + "）：" + hit.reason()
                    + "。建议：" + hit.suggestedAction();
            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    student.getSchoolId(),
                    coach.getUserId(),
                    Roles.COACH,
                    hit.ruleCode(),
                    hit.severity(),
                    "STUDENT",
                    student.getId(),
                    portrait.displayName(),
                    title,
                    content,
                    "/app/my-students",
                    hit.dedupKey(),
                    student.getUserId(),
                    Roles.STUDENT,
                    hit.reminderTitle(),
                    hit.reminderContent(),
                    "/app/my-driving"));
        }
    }

    private void submitSafe(String tag, Runnable task) {
        try {
            executor.execute(TraceMdcSupport.wrap(() -> {
                try {
                    task.run();
                } catch (Throwable ex) {
                    log.warn("alert_monitor_event_failed tag={} errorType={}", tag, ex.getClass().getSimpleName());
                }
            }));
        } catch (Throwable ex) {
            log.warn("alert_monitor_submit_failed tag={} errorType={}", tag, ex.getClass().getSimpleName());
        }
    }
}
