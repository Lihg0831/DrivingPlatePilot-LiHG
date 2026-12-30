package com.jiakao.ydt.alert.monitor;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.config.ExamPolicyProperties;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 时间类指标定时巡检任务（默认每 6 小时扫描停滞学员、临考风险、162 号令证明到期/约考上限与教练车年检保险到期；Java 默认关闭保护单测纯净）。
 */
@Slf4j
@Component
public class AlertScheduledMonitor {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int VEHICLE_EXPIRY_WINDOW_DAYS = 30;
    private static final int VEHICLE_URGENT_DAYS = 7;

    private static final Set<String> SCHEDULED_COACH_RULES = Set.of(
            CoachStudentMonitorEngine.RULE_STAGE_STALLED,
            CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK);

    private final AlertProperties alertProperties;
    private final SysCoachMapper coachMapper;
    private final CoachStudentDetailCollector coachDetailCollector;
    private final CoachStudentMonitorEngine coachMonitorEngine;
    private final AlertNotificationService alertNotificationService;
    @Nullable
    private final SchoolAlertMonitorHook schoolAlertMonitorHook;
    @Nullable
    private final SysStudentMapper studentMapper;
    @Nullable
    private final SysUserMapper userMapper;
    @Nullable
    private final SysSchoolMapper schoolMapper;
    @Nullable
    private final BizVehicleMapper vehicleMapper;
    @Nullable
    private final BizExamRegistrationMapper registrationMapper;
    private final ExamPolicyProperties examPolicyProperties;
    private final Clock clock;

    @Autowired
    public AlertScheduledMonitor(
            AlertProperties alertProperties,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            ObjectProvider<SchoolAlertMonitorHook> schoolHookProvider,
            ObjectProvider<SysStudentMapper> studentMapperProvider,
            ObjectProvider<SysUserMapper> userMapperProvider,
            ObjectProvider<SysSchoolMapper> schoolMapperProvider,
            ObjectProvider<BizVehicleMapper> vehicleMapperProvider,
            ObjectProvider<BizExamRegistrationMapper> registrationMapperProvider,
            ObjectProvider<ExamPolicyProperties> examPolicyPropertiesProvider) {
        this(
                alertProperties,
                coachMapper,
                coachDetailCollector,
                coachMonitorEngine,
                alertNotificationService,
                schoolHookProvider == null ? null : schoolHookProvider.getIfAvailable(),
                studentMapperProvider == null ? null : studentMapperProvider.getIfAvailable(),
                userMapperProvider == null ? null : userMapperProvider.getIfAvailable(),
                schoolMapperProvider == null ? null : schoolMapperProvider.getIfAvailable(),
                vehicleMapperProvider == null ? null : vehicleMapperProvider.getIfAvailable(),
                registrationMapperProvider == null ? null : registrationMapperProvider.getIfAvailable(),
                examPolicyPropertiesProvider == null ? null : examPolicyPropertiesProvider.getIfAvailable(),
                Clock.system(SHANGHAI));
    }

    /** Backwards-compatible 6-arg constructor. */
    public AlertScheduledMonitor(
            AlertProperties alertProperties,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            @Nullable ObjectProvider<SchoolAlertMonitorHook> schoolHookProvider) {
        this(
                alertProperties,
                coachMapper,
                coachDetailCollector,
                coachMonitorEngine,
                alertNotificationService,
                schoolHookProvider == null ? null : schoolHookProvider.getIfAvailable(),
                null, null, null, null, null, null,
                Clock.system(SHANGHAI));
    }

    public AlertScheduledMonitor(
            AlertProperties alertProperties,
            SysCoachMapper coachMapper,
            CoachStudentDetailCollector coachDetailCollector,
            CoachStudentMonitorEngine coachMonitorEngine,
            AlertNotificationService alertNotificationService,
            @Nullable SchoolAlertMonitorHook schoolAlertMonitorHook,
            @Nullable SysStudentMapper studentMapper,
            @Nullable SysUserMapper userMapper,
            @Nullable SysSchoolMapper schoolMapper,
            @Nullable BizVehicleMapper vehicleMapper,
            @Nullable BizExamRegistrationMapper registrationMapper,
            @Nullable ExamPolicyProperties examPolicyProperties,
            @Nullable Clock clock) {
        this.alertProperties = alertProperties;
        this.coachMapper = coachMapper;
        this.coachDetailCollector = coachDetailCollector;
        this.coachMonitorEngine = coachMonitorEngine;
        this.alertNotificationService = alertNotificationService;
        this.schoolAlertMonitorHook = schoolAlertMonitorHook;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.vehicleMapper = vehicleMapper;
        this.registrationMapper = registrationMapper;
        this.examPolicyProperties = examPolicyProperties == null ? new ExamPolicyProperties() : examPolicyProperties;
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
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
        try {
            scanLearningPermitExpirations();
        } catch (Throwable ex) {
            log.warn("alert_scheduled_permit_scan_failed errorType={}", ex.getClass().getSimpleName());
        }
        try {
            scanPracticalAttemptRisks();
        } catch (Throwable ex) {
            log.warn("alert_scheduled_attempt_scan_failed errorType={}", ex.getClass().getSimpleName());
        }
        try {
            scanVehicleExpirations();
        } catch (Throwable ex) {
            log.warn("alert_scheduled_vehicle_scan_failed errorType={}", ex.getClass().getSimpleName());
        }
    }

    public void scanCoachStudents() {
        List<SysCoach> coaches = coachMapper.selectList(null);
        if (coaches == null || coaches.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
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

    /**
     * 公安部 162 号令学习驾驶证明 90/30 天临期及到期防重预警（推送学员与绑定教练）。
     */
    public void scanLearningPermitExpirations() {
        if (studentMapper == null) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        int warnDays = Math.max(1, examPolicyProperties.getPermitWarnDays());
        int urgentDays = Math.max(1, Math.min(warnDays, examPolicyProperties.getPermitUrgentDays()));

        List<SysStudent> candidates = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                .lt(SysStudent::getLearningStage, 5)
                .isNull(SysStudent::getWithdrawStatus)
                .isNotNull(SysStudent::getLearningPermitExpireDate)
                .le(SysStudent::getLearningPermitExpireDate, today.plusDays(warnDays)));
        if (candidates == null || candidates.isEmpty()) {
            return;
        }

        for (SysStudent st : candidates) {
            if (st == null || st.getId() == null || st.getUserId() == null || st.getLearningPermitExpireDate() == null) {
                continue;
            }
            if (st.getWithdrawStatus() != null && !st.getWithdrawStatus().isBlank()) {
                continue;
            }
            if (st.getLearningStage() != null && st.getLearningStage() >= 5) {
                continue;
            }
            LocalDate expireDate = st.getLearningPermitExpireDate();
            long daysLeft = ChronoUnit.DAYS.between(today, expireDate);
            if (daysLeft > warnDays) {
                continue;
            }

            String tier;
            String severity;
            String title;
            String content;
            if (daysLeft < 0) {
                tier = "EXPIRED";
                severity = AlertNotificationService.SEVERITY_HIGH;
                title = "学习驾驶证明已到期";
                content = "您的 3 年期学习驾驶证明已于 " + expireDate + " 到期（162 号令），请联系驾校核实并重新建档。";
            } else if (daysLeft <= urgentDays) {
                tier = "URGENT_30D";
                severity = AlertNotificationService.SEVERITY_HIGH;
                title = "学习驾驶证明将在 " + daysLeft + " 天后到期";
                content = "您的学习驾驶证明将于 " + expireDate + " 到期，仅剩 " + daysLeft + " 天，请尽快统筹完成剩余科目考试。";
            } else {
                tier = "WARN_90D";
                severity = AlertNotificationService.SEVERITY_MEDIUM;
                title = "学习驾驶证明临近到期（剩余 " + daysLeft + " 天）";
                content = "您的学习驾驶证明将于 " + expireDate + " 到期，请提前规划练车与 12123 约考进度。";
            }

            String studentName = resolveUserDisplayName(st.getUserId(), "学员#" + st.getId());
            String baseDedup = "PERMIT_EXPIRE:S" + st.getId() + ":" + tier;

            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    st.getSchoolId(),
                    st.getUserId(),
                    Roles.STUDENT,
                    "LEARNING_PERMIT_EXPIRE",
                    severity,
                    "STUDENT",
                    st.getId(),
                    studentName,
                    title,
                    content,
                    "/app/exam-reg",
                    baseDedup,
                    null, null, null, null, null));

            if (st.getCoachId() != null) {
                SysCoach coach = coachMapper.selectById(st.getCoachId());
                if (coach != null && coach.getUserId() != null) {
                    alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                            st.getSchoolId(),
                            coach.getUserId(),
                            Roles.COACH,
                            "LEARNING_PERMIT_EXPIRE",
                            severity,
                            "STUDENT",
                            st.getId(),
                            studentName,
                            studentName + " · " + title,
                            "名下学员「" + studentName + "」的学习驾驶证明将于 " + expireDate + " 到期（剩余 " + Math.max(0, daysLeft) + " 天），请优先协助安排练车与约考。",
                            "/app/my-students",
                            baseDedup + ":COACH",
                            null, null, null, null, null));
                }
            }
        }
    }

    /**
     * 公安部 162 号令科目二/科目三第 4 次末次机会与第 5 次达上限风险防重预警。
     */
    public void scanPracticalAttemptRisks() {
        if (registrationMapper == null || studentMapper == null) {
            return;
        }
        int maxAttempts = Math.max(1, examPolicyProperties.getMaxPracticalAttempts());
        List<BizExamRegistration> failedRows = registrationMapper.selectList(
                new LambdaQueryWrapper<BizExamRegistration>()
                        .in(BizExamRegistration::getExamSubject, List.of("SUBJECT2", "SUBJECT3"))
                        .eq(BizExamRegistration::getStatus, "FAILED"));
        if (failedRows == null || failedRows.isEmpty()) {
            return;
        }

        Map<String, Integer> countByKey = new HashMap<>();
        Map<String, Long> studentByKey = new HashMap<>();
        Map<String, String> subjectByKey = new HashMap<>();
        for (BizExamRegistration r : failedRows) {
            if (r == null || r.getStudentId() == null || r.getExamSubject() == null) {
                continue;
            }
            if (!"FAILED".equalsIgnoreCase(r.getStatus())) {
                continue;
            }
            String subj = r.getExamSubject().trim().toUpperCase(Locale.ROOT);
            if (!"SUBJECT2".equals(subj) && !"SUBJECT3".equals(subj)) {
                continue;
            }
            String key = r.getStudentId() + ":" + subj;
            countByKey.merge(key, 1, Integer::sum);
            studentByKey.putIfAbsent(key, r.getStudentId());
            subjectByKey.putIfAbsent(key, subj);
        }

        for (Map.Entry<String, Integer> entry : countByKey.entrySet()) {
            int failedCount = entry.getValue();
            if (failedCount < maxAttempts - 1) {
                continue;
            }
            Long studentId = studentByKey.get(entry.getKey());
            String subj = subjectByKey.get(entry.getKey());
            SysStudent st = studentMapper.selectById(studentId);
            if (st == null || st.getUserId() == null) {
                continue;
            }
            if (st.getWithdrawStatus() != null && !st.getWithdrawStatus().isBlank()) {
                continue;
            }
            int currentStage = st.getLearningStage() == null ? 1 : st.getLearningStage();
            int subjectStage = "SUBJECT2".equals(subj) ? 2 : 3;
            if (currentStage > subjectStage) {
                continue;
            }

            String subjectLabel = "SUBJECT2".equals(subj) ? "科目二" : "科目三";
            boolean reachedLimit = failedCount >= maxAttempts;
            String tier = reachedLimit ? "LIMIT_REACHED" : "LAST_ATTEMPT";
            String title = reachedLimit
                    ? subjectLabel + "已达 162 号令 " + maxAttempts + " 次约考上限"
                    : subjectLabel + "仅剩最后 1 次约考机会";
            String content = reachedLimit
                    ? "按公安部 162 号令，" + subjectLabel + "已累计未通过 " + failedCount + " 次，已达上限，请联系驾校核实后续处理流程。"
                    : "按公安部 162 号令，" + subjectLabel + "已累计未通过 " + failedCount + " 次，请务必充分练车复盘后再预约第 " + maxAttempts + " 次考试。";

            String studentName = resolveUserDisplayName(st.getUserId(), "学员#" + st.getId());
            String baseDedup = "ATTEMPT_LIMIT:S" + st.getId() + ":" + subj + ":" + tier;

            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    st.getSchoolId(),
                    st.getUserId(),
                    Roles.STUDENT,
                    "EXAM_ATTEMPT_LIMIT",
                    AlertNotificationService.SEVERITY_HIGH,
                    "STUDENT",
                    st.getId(),
                    studentName,
                    title,
                    content,
                    "/app/exam-reg",
                    baseDedup,
                    null, null, null, null, null));

            if (st.getCoachId() != null) {
                SysCoach coach = coachMapper.selectById(st.getCoachId());
                if (coach != null && coach.getUserId() != null) {
                    alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                            st.getSchoolId(),
                            coach.getUserId(),
                            Roles.COACH,
                            "EXAM_ATTEMPT_LIMIT",
                            AlertNotificationService.SEVERITY_HIGH,
                            "STUDENT",
                            st.getId(),
                            studentName,
                            studentName + " · " + title,
                            "名下学员「" + studentName + "」" + content,
                            "/app/my-students",
                            baseDedup + ":COACH",
                            null, null, null, null, null));
                }
            }
        }
    }

    /**
     * 教练车年检/保险 30 天内到期防重预警（推送至所属驾校端，直达 /app/teaching-ops）。
     */
    public void scanVehicleExpirations() {
        if (vehicleMapper == null || schoolMapper == null) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate cutoff = today.plusDays(VEHICLE_EXPIRY_WINDOW_DAYS);
        List<BizVehicle> vehicles = vehicleMapper.selectList(new LambdaQueryWrapper<BizVehicle>()
                .in(BizVehicle::getStatus, List.of("AVAILABLE", "MAINTENANCE")));
        if (vehicles == null || vehicles.isEmpty()) {
            return;
        }

        Map<Long, SysSchool> schoolCache = new HashMap<>();
        for (BizVehicle v : vehicles) {
            if (v == null || v.getId() == null || v.getSchoolId() == null) {
                continue;
            }
            if ("RETIRED".equalsIgnoreCase(v.getStatus())) {
                continue;
            }
            SysSchool school = schoolCache.computeIfAbsent(v.getSchoolId(), schoolMapper::selectById);
            if (school == null || school.getUserId() == null) {
                continue;
            }
            String plate = v.getPlateNo() != null ? v.getPlateNo() : ("车辆#" + v.getId());

            if (v.getInspectionExpireDate() != null && !v.getInspectionExpireDate().isAfter(cutoff)) {
                emitVehicleExpiryAlert(school, v, plate, "INSPECTION", "年检", v.getInspectionExpireDate(), today);
            }
            if (v.getInsuranceExpireDate() != null && !v.getInsuranceExpireDate().isAfter(cutoff)) {
                emitVehicleExpiryAlert(school, v, plate, "INSURANCE", "保险", v.getInsuranceExpireDate(), today);
            }
        }
    }

    private void emitVehicleExpiryAlert(
            SysSchool school,
            BizVehicle vehicle,
            String plate,
            String kindCode,
            String kindLabel,
            LocalDate expireDate,
            LocalDate today) {
        long daysLeft = ChronoUnit.DAYS.between(today, expireDate);
        String severity = daysLeft <= VEHICLE_URGENT_DAYS
                ? AlertNotificationService.SEVERITY_HIGH
                : AlertNotificationService.SEVERITY_MEDIUM;
        String title = daysLeft < 0
                ? "教练车 " + plate + " " + kindLabel + "已过期"
                : "教练车 " + plate + " " + kindLabel + "将在 " + daysLeft + " 天后到期";
        String content = daysLeft < 0
                ? "教练车「" + plate + "」" + kindLabel + "已于 " + expireDate + " 过期，请及时停运年检/续保并在车队台账更新日期。"
                : "教练车「" + plate + "」" + kindLabel + "将于 " + expireDate + " 到期（剩余 " + daysLeft + " 天），请提前安排办理。";
        String dedupKey = "VEHICLE_EXPIRE:V" + vehicle.getId() + ":" + kindCode + ":" + expireDate;

        alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                school.getId(),
                school.getUserId(),
                Roles.SCHOOL,
                "VEHICLE_" + kindCode + "_EXPIRE",
                severity,
                "VEHICLE",
                vehicle.getId(),
                plate,
                title,
                content,
                "/app/teaching-ops",
                dedupKey,
                null, null, null, null, null));
    }

    private String resolveUserDisplayName(Long userId, String fallback) {
        if (userMapper == null || userId == null) {
            return fallback;
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            return fallback;
        }
        if (user.getNickname() != null && !user.getNickname().isBlank()) {
            return user.getNickname().trim();
        }
        return user.getUsername() != null && !user.getUsername().isBlank() ? user.getUsername().trim() : fallback;
    }
}
