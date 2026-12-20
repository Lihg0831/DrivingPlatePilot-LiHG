package com.jiakao.ydt.alert.monitor;

import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.mapper.SysCoachMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 时间类指标定时巡检任务（默认每 6 小时扫描停滞学员、临考风险及驾校教练时间类指标；Java 默认关闭保护单测纯净）。
 */
@Slf4j
@Component
public class AlertScheduledMonitor {

    private static final Set<String> SCHEDULED_COACH_RULES = Set.of(
            CoachStudentMonitorEngine.RULE_STAGE_STALLED,
            CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK);

    private final AlertProperties alertProperties;
    private final SysCoachMapper coachMapper;
    private final CoachStudentDetailCollector coachDetailCollector;
    private final CoachStudentMonitorEngine coachMonitorEngine;
    private final AlertNotificationService alertNotificationService;
    private final SchoolAlertMonitorHook schoolAlertMonitorHook;

    @Autowired
    public AlertScheduledMonitor(
            AlertProperties alertProperties,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            ObjectProvider<SchoolAlertMonitorHook> schoolHookProvider) {
        this.alertProperties = alertProperties;
        this.coachMapper = coachMapper;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine;
        this.alertNotificationService = alertNotificationService;
        this.schoolAlertMonitorHook = schoolHookProvider == null ? null : schoolHookProvider.getIfAvailable();
    }

    @Scheduled(
            fixedDelayString = "${app.alerts.scheduled-scan-delay-ms:21600000}",
            initialDelayString = "${app.alerts.scheduled-scan-initial-delay-ms:60000}")
    public void runScheduledScan() {
        if (!alertProperties.isEnabled() || !alertProperties.isScheduledScanEnabled()) {
            return;
        }
        try {
            scanCoachStudents();
        } catch (Throwable ex) {
            log.warn("alert_scheduled_coach_scan_failed errorType={}", ex.getClass().getSimpleName());
        }
        if (schoolAlertMonitorHook != null) {
            try {
                schoolAlertMonitorHook.runScheduledScan();
            } catch (Throwable ex) {
                log.warn("alert_scheduled_school_scan_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
    }

    public void scanCoachStudents() {
        List<SysCoach> coaches = coachMapper.selectList(null);
        if (coaches == null || coaches.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        int windowDays = Math.max(7, alertProperties.getThresholds().getCoachMonitorMockWindowDays());
        for (SysCoach coach : coaches) {
            if (coach == null || coach.getId() == null || coach.getSchoolId() == null || coach.getUserId() == null) {
                continue;
            }
            try {
                CoachStudentDetailFacts.Snapshot snapshot = coachDetailCollector.collectForCoach(
                        coach.getSchoolId(), coach.getId(), coach.getUserId(), windowDays, now);
                if (snapshot == null || snapshot.isEmpty()) {
                    continue;
                }
                CoachStudentMonitorEngine.MonitorReport report = coachMonitorEngine.evaluate(snapshot, null, today);
                for (CoachStudentMonitorEngine.StudentFinding finding : report.findings()) {
                    CoachStudentDetailFacts.StudentPortrait p = finding.student();
                    for (CoachStudentMonitorEngine.RuleHit hit : finding.hits()) {
                        if (!SCHEDULED_COACH_RULES.contains(hit.ruleCode())) {
                            continue;
                        }
                        alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                                coach.getSchoolId(),
                                coach.getUserId(),
                                Roles.COACH,
                                hit.ruleCode(),
                                hit.severity(),
                                "STUDENT",
                                p.studentId(),
                                p.displayName(),
                                p.displayName() + " · " + hit.reminderTitle(),
                                p.displayName() + "（" + p.stageLabel() + "）：" + hit.reason() + "。建议：" + hit.suggestedAction(),
                                "/app/my-students",
                                hit.dedupKey(),
                                p.userId(),
                                Roles.STUDENT,
                                hit.reminderTitle(),
                                hit.reminderContent(),
                                "/app/my-driving"));
                    }
                }
            } catch (Throwable ex) {
                log.warn("alert_scheduled_coach_item_failed coachId={} errorType={}",
                        coach.getId(), ex.getClass().getSimpleName());
            }
        }
    }
}
