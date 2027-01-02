package com.jiakao.ydt.extnotify;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.extnotify.channel.DevLogExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.EmailExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.WebhookExternalNotifyChannel;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.controller.ExternalReminderController;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefRequest;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderScanSummaryVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderTestResultVO;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderLog;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderPref;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderLogMapper;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderPrefMapper;
import com.jiakao.ydt.extnotify.scheduler.ExternalReminderScheduler;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalReminderServiceAndSchedulerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    // 2026-12-30 12:00:00 Asia/Shanghai
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), SHANGHAI);
    private static final String TEST_KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private BizExternalReminderPrefMapper prefMapper;
    private BizExternalReminderLogMapper logMapper;
    private BizExamRegistrationMapper registrationMapper;
    private BizAppointmentMapper appointmentMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private EmailExternalNotifyChannel emailChannel;
    private WebhookExternalNotifyChannel webhookChannel;
    private DevLogExternalNotifyChannel devLogChannel;
    private WebhookUrlValidator webhookUrlValidator;
    private PiiCryptoService piiCryptoService;
    private ExternalReminderProperties properties;
    private PublicRateLimitGuard rateLimitGuard;
    private ExternalReminderService service;

    @BeforeEach
    void setUp() {
        prefMapper = mock(BizExternalReminderPrefMapper.class);
        logMapper = mock(BizExternalReminderLogMapper.class);
        registrationMapper = mock(BizExamRegistrationMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        emailChannel = mock(EmailExternalNotifyChannel.class);
        webhookChannel = mock(WebhookExternalNotifyChannel.class);
        properties = new ExternalReminderProperties();
        devLogChannel = new DevLogExternalNotifyChannel(properties);
        webhookUrlValidator = new WebhookUrlValidator(
                properties, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});
        piiCryptoService = new PiiCryptoService(TEST_KEY, true);
        rateLimitGuard = new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());

        service = new ExternalReminderService(
                prefMapper, logMapper, registrationMapper, appointmentMapper,
                studentMapper, userMapper, emailChannel, webhookChannel, devLogChannel,
                webhookUrlValidator, piiCryptoService, properties, rateLimitGuard, FIXED_CLOCK);
    }

    @Test
    void preferencesEncryptSecretWithoutEchoAndMaskWebhookUrl() {
        SecurityUser student = new SecurityUser(101L, "stu", "", Roles.STUDENT, 10L, true);
        when(prefMapper.selectOne(any())).thenReturn(null);

        ExternalReminderPrefRequest req = new ExternalReminderPrefRequest();
        req.setEmailEnabled(true);
        req.setEmailAddress("stu@example.com");
        req.setWebhookEnabled(true);
        req.setWebhookUrl("https://oapi.dingtalk.com/robot/send?access_token=secret_token_99");
        req.setWebhookSecret("CaseSensitiveSecret");
        req.setRemindExam24h(true);
        req.setRemindAppt2h(true);

        ExternalReminderPrefVO vo = service.updatePreferences(student, req);
        assertThat(vo.isHasWebhookSecret()).isTrue();
        assertThat(vo.isHasWebhookUrl()).isTrue();
        assertThat(vo.getWebhookUrl()).isEqualTo("https://oapi.dingtalk.com/robot/send");
        assertThat(vo.getEmailAddress()).isEqualTo("stu@example.com");

        ArgumentCaptor<BizExternalReminderPref> captor = ArgumentCaptor.forClass(BizExternalReminderPref.class);
        verify(prefMapper).insert(captor.capture());
        String cipher = captor.getValue().getWebhookSecretCipher();
        assertThat(cipher).startsWith("ENC:v1:");
        assertThat(piiCryptoService.decryptSecret(cipher, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isEqualTo("CaseSensitiveSecret");
    }

    @Test
    void preferencesFailWhenSavingSecretWithoutMasterKeyButAllowEmailOnlyWithoutMasterKey() {
        PiiCryptoService noKeyCrypto = new PiiCryptoService("", false);
        ExternalReminderService noKeyService = new ExternalReminderService(
                prefMapper, logMapper, registrationMapper, appointmentMapper,
                studentMapper, userMapper, emailChannel, webhookChannel, devLogChannel,
                webhookUrlValidator, noKeyCrypto, properties, rateLimitGuard, FIXED_CLOCK);

        SecurityUser student = new SecurityUser(102L, "stu2", "", Roles.STUDENT, 10L, true);

        // Saving webhookSecret without master key -> 400
        ExternalReminderPrefRequest withSecret = new ExternalReminderPrefRequest();
        withSecret.setWebhookEnabled(true);
        withSecret.setWebhookUrl("https://hooks.example.com/cb");
        withSecret.setWebhookSecret("secret123");
        assertThatThrownBy(() -> noKeyService.updatePreferences(student, withSecret))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Saving email-only without secret succeeds without master key
        ExternalReminderPrefRequest emailOnly = new ExternalReminderPrefRequest();
        emailOnly.setEmailEnabled(true);
        emailOnly.setEmailAddress("dev@example.com");
        emailOnly.setWebhookEnabled(false);
        ExternalReminderPrefVO vo = noKeyService.updatePreferences(student, emailOnly);
        assertThat(vo.getEmailAddress()).isEqualTo("dev@example.com");
        assertThat(vo.isHasWebhookSecret()).isFalse();
    }

    @Test
    void sendTestFallsBackToDevLogWhenNoRealChannelReadyAndEnforcesRateLimit() {
        SecurityUser student = new SecurityUser(103L, "stu3", "", Roles.STUDENT, 10L, true);
        SysUser user = new SysUser();
        user.setId(103L);
        user.setEmail("stu3@example.com");
        when(userMapper.selectById(103L)).thenReturn(user);
        when(emailChannel.isReady()).thenReturn(false);

        ExternalReminderTestResultVO res = service.sendTestReminder(student);
        assertThat(res.getStatus()).isEqualTo("DEGRADED_DEV_LOG");
        assertThat(res.getMessage()).contains("降级");
        assertThat(res.getResults()).hasSize(1);
        assertThat(res.getResults().get(0).getTargetMasked()).isEqualTo("st***@example.com");
        verify(logMapper).insert(any(BizExternalReminderLog.class));

        // Exhaust rate limit (default 10 per 10 minutes)
        for (int i = 0; i < 9; i++) {
            service.sendTestReminder(student);
        }
        assertThatThrownBy(() -> service.sendTestReminder(student))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }

    @Test
    void scanDispatches24hExamAnd2hAppointmentWithDedupIsolationAndSkipsInactive() {
        when(emailChannel.isReady()).thenReturn(true);

        // Exam 1: throws/fails on student 1 -> must NOT abort Exam 2
        BizExamRegistration exam1 = new BizExamRegistration();
        exam1.setId(11L);
        exam1.setStudentId(1L);
        exam1.setExamSubject("SUBJECT2");
        exam1.setExamDate(LocalDate.of(2026, 12, 31)); // 2026-12-31 09:00 is 21h from 2026-12-30 12:00
        exam1.setStatus("APPROVED");

        // Exam 2: valid active student 2 with email
        BizExamRegistration exam2 = new BizExamRegistration();
        exam2.setId(12L);
        exam2.setStudentId(2L);
        exam2.setExamSubject("SUBJECT3");
        exam2.setExamDate(LocalDate.of(2026, 12, 31));
        exam2.setStatus("APPROVED");

        // Exam 3: withdrawn student 3 -> skipped
        BizExamRegistration exam3 = new BizExamRegistration();
        exam3.setId(13L);
        exam3.setStudentId(3L);
        exam3.setExamSubject("SUBJECT1");
        exam3.setExamDate(LocalDate.of(2026, 12, 31));
        exam3.setStatus("APPROVED");

        when(registrationMapper.selectList(any())).thenReturn(List.of(exam1, exam2, exam3));

        // Appointment 1: valid 1.5h ahead -> 2026-12-30 13:30
        BizAppointment appt1 = new BizAppointment();
        appt1.setId(201L);
        appt1.setStudentId(2L);
        appt1.setSubjectType("SUBJECT2");
        appt1.setAppointmentTime(LocalDateTime.of(2026, 12, 30, 13, 30));
        appt1.setStatus("BOOKED");

        // Appointment 2: disabled user 4 -> skipped
        BizAppointment appt2 = new BizAppointment();
        appt2.setId(202L);
        appt2.setStudentId(4L);
        appt2.setSubjectType("SUBJECT3");
        appt2.setAppointmentTime(LocalDateTime.of(2026, 12, 30, 13, 45));
        appt2.setStatus("BOOKED");

        when(appointmentMapper.selectList(any())).thenReturn(List.of(appt1, appt2));

        when(studentMapper.selectById(1L)).thenThrow(new RuntimeException("Simulated DB glitch"));

        SysStudent s2 = new SysStudent();
        s2.setId(2L);
        s2.setUserId(2002L);
        when(studentMapper.selectById(2L)).thenReturn(s2);

        SysStudent s3 = new SysStudent();
        s3.setId(3L);
        s3.setUserId(2003L);
        s3.setWithdrawStatus("WITHDRAWN");
        when(studentMapper.selectById(3L)).thenReturn(s3);

        SysStudent s4 = new SysStudent();
        s4.setId(4L);
        s4.setUserId(2004L);
        when(studentMapper.selectById(4L)).thenReturn(s4);

        SysUser u2 = new SysUser();
        u2.setId(2002L);
        u2.setStatus(1);
        u2.setEmail("active@example.com");
        when(userMapper.selectById(2002L)).thenReturn(u2);

        SysUser u4 = new SysUser();
        u4.setId(2004L);
        u4.setStatus(0);
        u4.setEmail("disabled@example.com");
        when(userMapper.selectById(2004L)).thenReturn(u4);

        when(prefMapper.selectOne(any())).thenReturn(null);
        when(logMapper.selectCount(any())).thenReturn(0L);
        when(emailChannel.send(any())).thenReturn(
                new ExternalNotifyResult("EMAIL", ExternalNotifyStatus.SENT, "ac***@example.com", "ok"));

        ExternalReminderScanSummaryVO summary = service.scanAndDispatch(false);
        assertThat(summary.getExamCandidates()).isEqualTo(3);
        assertThat(summary.getExamSent()).isEqualTo(1);
        assertThat(summary.getApptCandidates()).isEqualTo(2);
        assertThat(summary.getApptSent()).isEqualTo(1);
        assertThat(summary.getFailed()).isEqualTo(1);
        assertThat(summary.getSkipped()).isEqualTo(2);

        ArgumentCaptor<BizExternalReminderLog> logCaptor = ArgumentCaptor.forClass(BizExternalReminderLog.class);
        verify(logMapper, times(2)).insert(logCaptor.capture());
        List<String> dedupKeys = logCaptor.getAllValues().stream().map(BizExternalReminderLog::getDedupKey).toList();
        assertThat(dedupKeys).containsExactlyInAnyOrder(
                "EXAM_24H:12:2026-12-31:EMAIL",
                "APPT_2H:201:202612301330:EMAIL");
        assertThat(logCaptor.getAllValues())
                .noneMatch(l -> "DEGRADED_DEV_LOG".equals(l.getStatus()));
    }

    @Test
    void scanSkipsUsersWithNeitherEmailNorWebhookAndNeverSpamsDevLog() {
        when(emailChannel.isReady()).thenReturn(false);

        BizAppointment appt = new BizAppointment();
        appt.setId(301L);
        appt.setStudentId(5L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2026, 12, 30, 13, 0));
        appt.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(appt));
        when(registrationMapper.selectList(any())).thenReturn(List.of());

        SysStudent s5 = new SysStudent();
        s5.setId(5L);
        s5.setUserId(2005L);
        when(studentMapper.selectById(5L)).thenReturn(s5);
        SysUser u5 = new SysUser();
        u5.setId(2005L);
        u5.setStatus(1);
        when(userMapper.selectById(2005L)).thenReturn(u5);
        when(prefMapper.selectOne(any())).thenReturn(null);

        ExternalReminderScanSummaryVO summary = service.scanAndDispatch(false);
        assertThat(summary.getApptSent()).isZero();
        assertThat(summary.getSkipped()).isEqualTo(1);
        verify(logMapper, never()).insert(any());
    }

    @Test
    void schedulerDefaultsAndControllerSecurityAnnotationsMatchContract() throws Exception {
        ExternalReminderProperties defaults = new ExternalReminderProperties();
        assertThat(defaults.isEnabled()).isFalse();
        assertThat(defaults.getScanIntervalMs()).isEqualTo(300_000L);
        assertThat(defaults.getScanInitialDelayMs()).isEqualTo(60_000L);
        assertThat(defaults.isAllowDevFallback()).isTrue();
        assertThat(defaults.isAllowHttpWebhook()).isFalse();

        ConditionalOnProperty cond = ExternalReminderScheduler.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(cond).isNotNull();
        assertThat(cond.prefix()).isEqualTo("app.external-reminder");
        assertThat(cond.name()).containsExactly("enabled");
        assertThat(cond.havingValue()).isEqualTo("true");

        Method scheduledMethod = ExternalReminderScheduler.class.getDeclaredMethod("scheduledScan");
        Scheduled scheduled = scheduledMethod.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.initialDelayString()).contains("scan-initial-delay-ms:60000");

        ExternalReminderService mockSvc = mock(ExternalReminderService.class);
        ExternalReminderScheduler scheduler = new ExternalReminderScheduler(mockSvc, defaults);
        scheduler.scheduledScan();
        verify(mockSvc, never()).scanAndDispatch(false);

        defaults.setEnabled(true);
        when(mockSvc.scanAndDispatch(false)).thenReturn(new ExternalReminderScanSummaryVO(0, 0, 0, 0, 0, 0, LocalDateTime.now(FIXED_CLOCK)));
        scheduler.scheduledScan();
        verify(mockSvc, times(1)).scanAndDispatch(false);

        // Controller annotations
        Method updateMethod = ExternalReminderController.class.getDeclaredMethod(
                "updatePreferences", ExternalReminderPrefRequest.class);
        AuditLog prefAudit = updateMethod.getAnnotation(AuditLog.class);
        assertThat(prefAudit).isNotNull();
        assertThat(prefAudit.module()).isEqualTo("NOTIFICATION");
        assertThat(prefAudit.action()).isEqualTo("EXTERNAL_REMINDER_PREF_UPDATE");

        Method scanMethod = ExternalReminderController.class.getDeclaredMethod("scanNow");
        assertThat(scanMethod.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(scanMethod.getAnnotation(AuditLog.class).action()).isEqualTo("EXTERNAL_REMINDER_SCAN");

        // Page query checks
        when(logMapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10));
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        assertThat(service.listLogs(admin, 1, 10)).isNotNull();
    }

    @Test
    void mybatisPlusTableInfoResolvesExactV20261233ColumnNames() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");

        TableInfo prefTable = TableInfoHelper.initTableInfo(assistant, BizExternalReminderPref.class);
        assertThat(prefTable.getTableName()).isEqualTo("biz_external_reminder_pref");
        assertThat(prefTable.getKeyColumn()).isEqualTo("id");
        List<String> prefColumns = prefTable.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .toList();
        assertThat(prefColumns).containsExactlyInAnyOrder(
                "user_id",
                "email_enabled",
                "email_address",
                "webhook_enabled",
                "webhook_url",
                "webhook_secret_cipher",
                "sms_enabled",
                "remind_exam_24h",
                "remind_appt_2h",
                "create_time",
                "update_time");

        TableInfo logTable = TableInfoHelper.initTableInfo(assistant, BizExternalReminderLog.class);
        assertThat(logTable.getTableName()).isEqualTo("biz_external_reminder_log");
        assertThat(logTable.getKeyColumn()).isEqualTo("id");
        List<String> logColumns = logTable.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .toList();
        assertThat(logColumns).containsExactlyInAnyOrder(
                "user_id",
                "reminder_type",
                "target_id",
                "channel_type",
                "target_masked",
                "dedup_key",
                "status",
                "error_message",
                "sent_at");
    }
}
