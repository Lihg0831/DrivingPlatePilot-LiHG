package com.jiakao.ydt.agent.school;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.monitor.SchoolAlertMonitorHook;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 驾校端实时与定时教练质量监测钩子实现（方案 A：实时推送驾校顶栏铃铛 + 高危可选自动直发教练）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchoolAlertMonitorService implements SchoolAlertMonitorHook {

    private static final int REALTIME_REVIEW_WINDOW_DAYS = 365;

    private static final Set<String> REVIEW_RULES = Set.of(SchoolCoachMonitorEngine.RULE_LOW_RATING);
    private static final Set<String> EXAM_RULES = Set.of(SchoolCoachMonitorEngine.RULE_STUDENT_REPEAT_EXAM);
    private static final Set<String> ASSIGN_RULES = Set.of(
            SchoolCoachMonitorEngine.RULE_LOW_STUDENTS,
            SchoolCoachMonitorEngine.RULE_OVERLOAD);
    private static final Set<String> SCHEDULED_RULES = Set.of(
            SchoolCoachMonitorEngine.RULE_LOW_STUDENTS,
            SchoolCoachMonitorEngine.RULE_OVERLOAD,
            SchoolCoachMonitorEngine.RULE_INACTIVE_TRAINING,
            SchoolCoachMonitorEngine.RULE_STALLED_STUDENTS);

    private final SchoolCoachQualityCollector collector;
    private final SchoolCoachMonitorEngine monitorEngine;
    private final SchoolCoachQualityMapper qualityMapper;
    private final SysSchoolMapper schoolMapper;
    private final AlertNotificationService alertNotificationService;

    @Override
    public void onCoachEvent(Long schoolId, Long coachId, String triggerType) {
        if (schoolId == null || coachId == null) {
            return;
        }
        Set<String> allowedRules = switch (triggerType == null ? "" : triggerType) {
            case "COACH_REVIEW" -> REVIEW_RULES;
            case "EXAM_RESULT" -> EXAM_RULES;
            case "STUDENT_ASSIGNED" -> ASSIGN_RULES;
            default -> Set.of(
                    SchoolCoachMonitorEngine.RULE_LOW_RATING,
                    SchoolCoachMonitorEngine.RULE_STUDENT_REPEAT_EXAM,
                    SchoolCoachMonitorEngine.RULE_LOW_STUDENTS,
                    SchoolCoachMonitorEngine.RULE_OVERLOAD);
        };
        List<Long> schoolUsers = qualityMapper.selectActiveSchoolUserIds(schoolId);
        if (schoolUsers == null || schoolUsers.isEmpty()) {
            return;
        }
        SchoolCoachQualityFacts.Snapshot snapshot = collector.collectSingleCoach(
                schoolId, coachId, REALTIME_REVIEW_WINDOW_DAYS, LocalDateTime.now());
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        SchoolCoachQualityFacts.CoachPortrait coach = snapshot.coaches().get(0);
        SchoolCoachMonitorEngine.CoachFinding finding = monitorEngine.evaluateCoach(coach);
        emitForSchoolUsers(schoolId, schoolUsers, finding, allowedRules);
    }

    @Override
    public void runScheduledScan() {
        List<SysSchool> schools = schoolMapper.selectList(
                new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getStatus, 1));
        if (schools == null || schools.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (SysSchool school : schools) {
            if (school == null || school.getId() == null) {
                continue;
            }
            try {
                List<Long> schoolUsers = qualityMapper.selectActiveSchoolUserIds(school.getId());
                if (schoolUsers == null || schoolUsers.isEmpty()) {
                    continue;
                }
                SchoolCoachQualityFacts.Snapshot snapshot = collector.collectForSchool(
                        school.getId(), REALTIME_REVIEW_WINDOW_DAYS, now);
                if (snapshot == null || snapshot.isEmpty()) {
                    continue;
                }
                SchoolCoachMonitorEngine.MonitorReport report = monitorEngine.evaluate(snapshot, null);
                for (SchoolCoachMonitorEngine.CoachFinding finding : report.findings()) {
                    emitForSchoolUsers(school.getId(), schoolUsers, finding, SCHEDULED_RULES);
                }
            } catch (Throwable ex) {
                log.warn("school_scheduled_alert_scan_failed schoolId={} errorType={}",
                        school.getId(), ex.getClass().getSimpleName());
            }
        }
    }

    private void emitForSchoolUsers(
            Long schoolId,
            List<Long> schoolUserIds,
            SchoolCoachMonitorEngine.CoachFinding finding,
            Set<String> allowedRules) {
        SchoolCoachQualityFacts.CoachPortrait coach = finding.coach();
        for (SchoolCoachMonitorEngine.RuleHit hit : finding.hits()) {
            if (!allowedRules.contains(hit.ruleCode())) {
                continue;
            }
            String actionPath = SchoolCoachMonitorEngine.RULE_STUDENT_REPEAT_EXAM.equals(hit.ruleCode())
                    ? "/app/exam-reg"
                    : (SchoolCoachMonitorEngine.RULE_INACTIVE_TRAINING.equals(hit.ruleCode())
                    ? "/app/trainings" : "/app/users");
            String title = coach.displayName() + " · " + hit.reminderTitle();
            String content = coach.displayName() + "：" + hit.reason() + "。建议：" + hit.suggestedAction();
            for (Long schoolUserId : schoolUserIds) {
                if (schoolUserId == null) {
                    continue;
                }
                alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                        schoolId,
                        schoolUserId,
                        Roles.SCHOOL,
                        hit.ruleCode(),
                        hit.severity(),
                        "COACH",
                        coach.coachId(),
                        coach.displayName(),
                        title,
                        content,
                        actionPath,
                        hit.dedupKey() + ":to=" + schoolUserId,
                        coach.userId(),
                        Roles.COACH,
                        hit.reminderTitle(),
                        hit.reminderContent(),
                        "/app/intelligent-assistant"));
            }
        }
    }
}
