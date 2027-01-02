package com.jiakao.ydt.sms;

import com.jiakao.ydt.alert.event.AppointmentConfirmedEvent;
import com.jiakao.ydt.alert.event.EnrollmentSucceededEvent;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.extnotify.channel.DevLogExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.EmailExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.WebhookExternalNotifyChannel;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefRequest;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderScanSummaryVO;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderLog;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderPref;
import com.jiakao.ydt.extnotify.listener.ExternalNotifyEventListener;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderLogMapper;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderPrefMapper;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.sms.channel.SmsExternalNotifyChannel;
import com.jiakao.ydt.sms.config.SmsProperties;
import com.jiakao.ydt.sms.entity.SysSmsSendLog;
import com.jiakao.ydt.sms.mapper.SysSmsSendLogMapper;
import com.jiakao.ydt.sms.service.SmsOtpService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalSmsNotifyIntegrationTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), SHANGHAI);

    private BizExternalReminderPrefMapper prefMapper;
    private BizExternalReminderLogMapper logMapper;
    private BizExamRegistrationMapper regMapper;
    private BizAppointmentMapper apptMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private SysSmsSendLogMapper smsLogMapper;
    private ExternalReminderService reminderService;
    private ExternalNotifyEventListener eventListener;

    @BeforeEach
    void setUp() {
        prefMapper = mock(BizExternalReminderPrefMapper.class);
        logMapper = mock(BizExternalReminderLogMapper.class);
        regMapper = mock(BizExamRegistrationMapper.class);
        apptMapper = mock(BizAppointmentMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        smsLogMapper = mock(SysSmsSendLogMapper.class);

        EmailExternalNotifyChannel emailChannel = mock(EmailExternalNotifyChannel.class);
        when(emailChannel.channelType()).thenReturn("EMAIL");
        when(emailChannel.isReady()).thenReturn(false);

        WebhookExternalNotifyChannel webhookChannel = mock(WebhookExternalNotifyChannel.class);
        when(webhookChannel.channelType()).thenReturn("WEBHOOK");

        ExternalReminderProperties extProps = new ExternalReminderProperties();
        DevLogExternalNotifyChannel devLogChannel = new DevLogExternalNotifyChannel(extProps);
        WebhookUrlValidator validator = new WebhookUrlValidator(
                extProps, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});

        SmsOtpService smsOtpService = new SmsOtpService(
                new SmsProperties(), new SecurityStateStore(), null,
                null, null, new DevLogVerificationChannel(), smsLogMapper, FIXED_CLOCK);
        SmsExternalNotifyChannel smsChannel = new SmsExternalNotifyChannel(smsOtpService);

        reminderService = new ExternalReminderService(
                prefMapper, logMapper, regMapper, apptMapper, studentMapper, userMapper,
                emailChannel, webhookChannel, devLogChannel, List.of(smsChannel),
                validator, new PiiCryptoService("", false), extProps,
                new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties()),
                FIXED_CLOCK);

        eventListener = new ExternalNotifyEventListener(reminderService, studentMapper, schoolMapper);
    }

    @Test
    void savesSmsEnabledPrefAndDispatches24hExamAndDomainEventSmsNotifications() {
        SecurityUser studentUser = new SecurityUser(801L, "stu801", "", "STUDENT", 1L, true);
        when(prefMapper.selectOne(any())).thenReturn(null);

        ExternalReminderPrefRequest prefReq = new ExternalReminderPrefRequest();
        prefReq.setEmailEnabled(false);
        prefReq.setSmsEnabled(true);
        prefReq.setRemindExam24h(true);
        prefReq.setRemindAppt2h(true);

        ExternalReminderPrefVO vo = reminderService.updatePreferences(studentUser, prefReq);
        assertThat(vo.isSmsEnabled()).isTrue();

        ArgumentCaptor<BizExternalReminderPref> savedPref = ArgumentCaptor.forClass(BizExternalReminderPref.class);
        verify(prefMapper).insert(savedPref.capture());
        BizExternalReminderPref activePref = savedPref.getValue();
        assertThat(activePref.getSmsEnabled()).isEqualTo(1);

        // Prepare student & user with phone
        SysStudent student = new SysStudent();
        student.setId(91L);
        student.setUserId(801L);
        SysUser user = new SysUser();
        user.setId(801L);
        user.setStatus(1);
        user.setPhone("13811119999");

        when(prefMapper.selectOne(any())).thenReturn(activePref);
        when(studentMapper.selectById(91L)).thenReturn(student);
        when(userMapper.selectById(801L)).thenReturn(user);
        when(logMapper.selectCount(any())).thenReturn(0L);

        // 1. 24h exam reminder scan triggers SMS channel (degraded devlog safely)
        BizExamRegistration exam = new BizExamRegistration();
        exam.setId(501L);
        exam.setStudentId(91L);
        exam.setExamSubject("SUBJECT2");
        exam.setExamDate(LocalDate.of(2026, 12, 31));
        exam.setStatus("APPROVED");
        when(regMapper.selectList(any())).thenReturn(List.of(exam));
        when(apptMapper.selectList(any())).thenReturn(List.of());

        ExternalReminderScanSummaryVO summary = reminderService.scanAndDispatch(false);
        assertThat(summary.getExamSent()).isEqualTo(1);

        // 2. Enrollment & Appointment domain events trigger SMS notifications
        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("启航驾校");
        when(schoolMapper.selectById(1L)).thenReturn(school);

        eventListener.onEnrollmentSucceeded(new EnrollmentSucceededEvent(1L, 91L, 801L, 300L, "启航驾校"));
        eventListener.onAppointmentConfirmed(new AppointmentConfirmedEvent(
                701L, 1L, 91L, 12L, "SUBJECT2", LocalDateTime.of(2026, 12, 31, 14, 0)));

        ArgumentCaptor<BizExternalReminderLog> extLogs = ArgumentCaptor.forClass(BizExternalReminderLog.class);
        verify(logMapper, times(3)).insert(extLogs.capture());
        List<String> reminderTypes = extLogs.getAllValues().stream()
                .map(BizExternalReminderLog::getReminderType)
                .toList();
        assertThat(reminderTypes).containsExactlyInAnyOrder("EXAM_24H", "ENROLLMENT_SUCCESS", "APPOINTMENT_CONFIRMED");
        assertThat(extLogs.getAllValues()).allMatch(l -> "SMS".equals(l.getChannelType()));
        assertThat(extLogs.getAllValues()).allMatch(l -> "138****9999".equals(l.getTargetMasked()));

        ArgumentCaptor<SysSmsSendLog> smsLogs = ArgumentCaptor.forClass(SysSmsSendLog.class);
        verify(smsLogMapper, times(3)).insert(smsLogs.capture());
        assertThat(smsLogs.getAllValues()).allMatch(s -> "138****9999".equals(s.getPhoneMasked()));
        assertThat(smsLogs.getAllValues()).noneMatch(s -> "13811119999".equals(s.getPhoneHash()));
    }
}
