package com.jiakao.ydt.alert;

import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.dto.AlertPreferenceRequest;
import com.jiakao.ydt.alert.dto.AlertRemindRequest;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.entity.SysAlertPreference;
import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.alert.mapper.SysAlertPreferenceMapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AlertNotificationAndSseTest {

    private BizAlertNotificationMapper notificationMapper;
    private SysAlertPreferenceMapper preferenceMapper;
    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private AlertSseHub sseHub;
    private AlertProperties properties;
    private AlertNotificationService service;

    @BeforeEach
    void setUp() {
        notificationMapper = mock(BizAlertNotificationMapper.class);
        preferenceMapper = mock(SysAlertPreferenceMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        sseHub = new AlertSseHub();
        properties = new AlertProperties();
        service = new AlertNotificationService(
                notificationMapper, preferenceMapper, coachMapper, studentMapper, userMapper, sseHub, properties);
    }

    @AfterEach
    void tearDown() {
        sseHub.shutdown();
    }

    @Test
    void coachCanRemindOwnStudentRedactsPiiAndMarksSourceHandled() {
        SecurityUser coachUser = new SecurityUser(20L, "coach1", "pw", Roles.COACH, 1L, true);
        SysCoach myCoach = new SysCoach();
        myCoach.setId(200L);
        myCoach.setUserId(20L);
        myCoach.setSchoolId(1L);
        when(coachMapper.selectOne(any())).thenReturn(myCoach);

        SysStudent student = new SysStudent();
        student.setId(300L);
        student.setUserId(30L);
        student.setSchoolId(1L);
        student.setCoachId(200L);
        when(studentMapper.selectById(300L)).thenReturn(student);

        SysUser studentUser = new SysUser();
        studentUser.setId(30L);
        studentUser.setNickname("学员小陈");
        when(userMapper.selectById(30L)).thenReturn(studentUser);
        when(notificationMapper.countRecentManualReminders(eq(20L), eq(30L), any())).thenReturn(0L);

        BizAlertNotification sourceAlert = new BizAlertNotification();
        sourceAlert.setId(900L);
        sourceAlert.setRecipientUserId(20L);
        sourceAlert.setStatus(AlertNotificationService.STATUS_UNREAD);
        when(notificationMapper.selectById(900L)).thenReturn(sourceAlert);
        when(notificationMapper.selectCount(any())).thenReturn(0L);

        AlertRemindRequest req = new AlertRemindRequest();
        req.setTargetType("STUDENT");
        req.setTargetId(300L);
        req.setRuleCode("STUDENT_MOCK_LOW");
        req.setTitle("科目一模考提醒");
        req.setContent("请尽快清理错题并联系 13812345678 预约复盘");
        req.setSourceAlertId(900L);

        BizAlertNotification sent = service.sendManualReminder(coachUser, req);

        assertEquals(30L, sent.getRecipientUserId());
        assertEquals(Roles.STUDENT, sent.getRecipientRole());
        assertEquals(AlertNotificationService.TYPE_ACTION_REMINDER, sent.getAlertType());
        assertEquals("/app/my-driving", sent.getActionPath());
        assertFalse(sent.getContent().contains("13812345678"), "手机号必须被脱敏");
        assertEquals(AlertNotificationService.STATUS_HANDLED, sourceAlert.getStatus());
        verify(notificationMapper).insert(any(BizAlertNotification.class));
        verify(notificationMapper).updateById(sourceAlert);
    }

    @Test
    void coachCannotRemindOtherCoachesStudentAndSchoolCannotRemindOtherSchoolCoach() {
        SecurityUser coachUser = new SecurityUser(20L, "coach1", "pw", Roles.COACH, 1L, true);
        SysCoach myCoach = new SysCoach();
        myCoach.setId(200L);
        myCoach.setUserId(20L);
        myCoach.setSchoolId(1L);
        when(coachMapper.selectOne(any())).thenReturn(myCoach);

        SysStudent otherStudent = new SysStudent();
        otherStudent.setId(301L);
        otherStudent.setUserId(31L);
        otherStudent.setSchoolId(1L);
        otherStudent.setCoachId(999L);
        when(studentMapper.selectById(301L)).thenReturn(otherStudent);

        AlertRemindRequest coachReq = new AlertRemindRequest();
        coachReq.setTargetType("STUDENT");
        coachReq.setTargetId(301L);
        coachReq.setTitle("提醒");
        coachReq.setContent("请抓紧练习");

        BusinessException ex1 = assertThrows(BusinessException.class,
                () -> service.sendManualReminder(coachUser, coachReq));
        assertEquals(403, ex1.getCode());

        SecurityUser schoolUser = new SecurityUser(10L, "school1", "pw", Roles.SCHOOL, 1L, true);
        SysCoach foreignCoach = new SysCoach();
        foreignCoach.setId(500L);
        foreignCoach.setUserId(50L);
        foreignCoach.setSchoolId(2L);
        when(coachMapper.selectById(500L)).thenReturn(foreignCoach);

        AlertRemindRequest schoolReq = new AlertRemindRequest();
        schoolReq.setTargetType("COACH");
        schoolReq.setTargetId(500L);
        schoolReq.setTitle("整改提醒");
        schoolReq.setContent("请关注教学质量");

        BusinessException ex2 = assertThrows(BusinessException.class,
                () -> service.sendManualReminder(schoolUser, schoolReq));
        assertEquals(403, ex2.getCode());
    }

    @Test
    void manualReminderEnforcesTenMinuteThrottleWith429() {
        SecurityUser schoolUser = new SecurityUser(10L, "school1", "pw", Roles.SCHOOL, 1L, true);
        SysCoach coach = new SysCoach();
        coach.setId(200L);
        coach.setUserId(20L);
        coach.setSchoolId(1L);
        when(coachMapper.selectById(200L)).thenReturn(coach);
        when(notificationMapper.countRecentManualReminders(eq(10L), eq(20L), any())).thenReturn(1L);

        AlertRemindRequest req = new AlertRemindRequest();
        req.setTargetType("COACH");
        req.setTargetId(200L);
        req.setTitle("评价整改提醒");
        req.setContent("近期低星评价偏多，请复盘带教沟通方式");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.sendManualReminder(schoolUser, req));
        assertEquals(429, ex.getCode());
        verify(notificationMapper, never()).insert(any());
    }

    @Test
    void systemAlertRespectsCooldownAndAutoForwardsHighSeverityWhenEnabled() {
        SysAlertPreference pref = new SysAlertPreference();
        pref.setUserId(20L);
        pref.setRoleCode(Roles.COACH);
        pref.setAutoForwardEnabled(1);
        pref.setCooldownHours(24);
        when(preferenceMapper.selectById(20L)).thenReturn(pref);
        when(notificationMapper.countRecentByDedupKey(any(), any())).thenReturn(0L);

        AlertNotificationService.SystemAlertCommand cmd = new AlertNotificationService.SystemAlertCommand(
                1L, 20L, Roles.COACH,
                "STUDENT_EXAM_REPEAT_FAIL", "HIGH",
                "STUDENT", 300L, "学员小陈",
                "学员小陈 · 关于科目二复考提醒",
                "科目二已累计参考 3 次且未通过 2 次",
                "/app/my-students",
                "STUDENT_EXAM_REPEAT_FAIL:student=300:subj=SUBJECT2",
                30L, Roles.STUDENT,
                "关于科目二复考提醒",
                "建议先暂停盲目约考，与教练复盘失分环节",
                "/app/my-driving");

        boolean emitted = service.emitSystemAlert(cmd);
        assertTrue(emitted);

        ArgumentCaptor<BizAlertNotification> captor = ArgumentCaptor.forClass(BizAlertNotification.class);
        verify(notificationMapper, times(2)).insert(captor.capture());
        List<BizAlertNotification> inserted = captor.getAllValues();
        assertEquals(AlertNotificationService.TYPE_MONITOR_ALERT, inserted.get(0).getAlertType());
        assertEquals(20L, inserted.get(0).getRecipientUserId());
        assertEquals(AlertNotificationService.TYPE_ACTION_REMINDER, inserted.get(1).getAlertType());
        assertEquals(30L, inserted.get(1).getRecipientUserId());

        // Second identical emission inside cooldown window is suppressed
        when(notificationMapper.countRecentByDedupKey(eq(cmd.dedupKey()), any())).thenReturn(1L);
        assertFalse(service.emitSystemAlert(cmd));
    }

    @Test
    void studentCannotModifyAlertPreferencesWhileCoachCan() {
        SecurityUser studentUser = new SecurityUser(30L, "stu1", "pw", Roles.STUDENT, 1L, true);
        AlertPreferenceRequest req = new AlertPreferenceRequest();
        req.setAutoForwardEnabled(true);
        req.setCooldownHours(12);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updatePreferences(studentUser, req));
        assertEquals(403, ex.getCode());

        SecurityUser coachUser = new SecurityUser(20L, "coach1", "pw", Roles.COACH, 1L, true);
        when(preferenceMapper.selectById(20L)).thenReturn(null);
        SysAlertPreference saved = service.updatePreferences(coachUser, req);
        assertEquals(1, saved.getAutoForwardEnabled());
        assertEquals(12, saved.getCooldownHours());
        verify(preferenceMapper).insert(any(SysAlertPreference.class));
    }

    @Test
    void sseHubEnforcesPerUserConnectionLimit() {
        SseEmitter e1 = sseHub.subscribe(100L);
        SseEmitter e2 = sseHub.subscribe(100L);
        assertNotNull(e1);
        assertNotNull(e2);
        assertEquals(2, sseHub.activeConnectionCount());

        BusinessException ex = assertThrows(BusinessException.class, () -> sseHub.subscribe(100L));
        assertEquals(503, ex.getCode());
    }
}
