package com.jiakao.ydt.extnotify;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.controller.AppointmentController;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysCoach;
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
import com.jiakao.ydt.extnotify.dto.ExternalReminderTestResultVO;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderLog;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderPref;
import com.jiakao.ydt.extnotify.ics.IcsCalendarBuilder;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderLogMapper;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderPrefMapper;
import com.jiakao.ydt.extnotify.scheduler.ExternalReminderScheduler;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.service.AppointmentCommandService;
import com.jiakao.ydt.service.ExamReadinessService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.UserDisplayService;
import com.jiakao.ydt.studyplus.dto.OfflineSyncRequest;
import com.jiakao.ydt.studyplus.dto.OfflineSyncVO;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicRequest;
import com.jiakao.ydt.studyplus.dto.StudyQuestionPageVO;
import com.jiakao.ydt.studyplus.entity.BizPracticeProgress;
import com.jiakao.ydt.studyplus.entity.BizStudyCheckin;
import com.jiakao.ydt.studyplus.mapper.BizPracticeProgressMapper;
import com.jiakao.ydt.studyplus.mapper.BizStudyCheckinMapper;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Gate 2 Challenger: empirical edge-case, security, boundary, and DDL alignment probes for Pkg 4.
 */
class Pkg4EdgeCaseChallengerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), SHANGHAI);
    private static final String MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // -------------------------------------------------------------------------
    // 1. .ics RFC 5545 & Security Probes
    // -------------------------------------------------------------------------

    @Test
    void icsNeutralizesCrlfLfAndBareCrInjectionsAcrossSummaryLocationAndDescription() {
        IcsCalendarBuilder builder = new IcsCalendarBuilder(FIXED_CLOCK);

        BizAppointment appt = new BizAppointment();
        appt.setId(701L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2027, 1, 5, 10, 0));
        appt.setDurationMinutes(120);
        appt.setCoachNickname("王教练\r\nSUMMARY:FAKE\rUID:evil@hack\nMETHOD:CANCEL");
        appt.setStudentNickname("赵学员\rX-STUDENT:EVIL\nATTENDEE:evil@x.com");
        appt.setVehiclePlateNo("鄂A12345\r\nBEGIN:VALARM");
        appt.setRemark("备注1\r\nX-REMARK:INJECT\r裸回车\n换行;分号,逗号\\反斜杠");

        byte[] bytes = builder.buildAppointmentIcs(
                appt,
                "示例驾校\r\nX-SCHOOL:BAD",
                "光谷大道88号\rX-ADDR:BAD\n二号门");
        String ics = new String(bytes, StandardCharsets.UTF_8);
        String unfolded = ics.replace("\r\n ", "");
        List<String> lines = List.of(unfolded.split("\r\n"));

        assertThat(lines).noneMatch(line ->
                line.startsWith("SUMMARY:FAKE")
                        || line.startsWith("UID:evil")
                        || line.startsWith("METHOD:CANCEL")
                        || line.startsWith("X-STUDENT:")
                        || line.startsWith("ATTENDEE:")
                        || line.startsWith("X-REMARK:")
                        || line.startsWith("X-SCHOOL:")
                        || line.startsWith("X-ADDR:"));
        assertThat(lines.stream().filter(l -> l.startsWith("SUMMARY:")).count()).isEqualTo(1);
        assertThat(lines.stream().filter(l -> l.startsWith("LOCATION:")).count()).isEqualTo(1);
        // VEVENT DESCRIPTION + VALARM DESCRIPTION = 2
        assertThat(lines.stream().filter(l -> l.startsWith("DESCRIPTION:")).count()).isEqualTo(2);
        assertThat(lines.stream().filter(l -> l.equals("BEGIN:VALARM")).count()).isEqualTo(1);
        assertThat(unfolded).contains("换行\\;分号\\,逗号\\\\反斜杠");

        // Exam registration injection probe
        BizExamRegistration reg = new BizExamRegistration();
        reg.setId(702L);
        reg.setExamSubject("SUBJECT3");
        reg.setExamDate(LocalDate.of(2027, 1, 9));
        reg.setVenueName("考场A\r\nX-VENUE:INJECT\r裸CR\n二厅");
        reg.setStudentNickname("孙学员\r\nX-EXAM:BAD");
        reg.setOfficialReceiptNo("HB001\r\nSTATUS:CANCELLED");
        reg.setRemark("提醒\n注意事项");

        String examIcs = new String(builder.buildExamRegistrationIcs(reg), StandardCharsets.UTF_8);
        String examUnfolded = examIcs.replace("\r\n ", "");
        List<String> examLines = List.of(examUnfolded.split("\r\n"));
        assertThat(examLines).noneMatch(line ->
                line.startsWith("X-VENUE:")
                        || line.startsWith("X-EXAM:")
                        || line.startsWith("STATUS:CANCELLED"));
    }

    @Test
    void icsFoldLineOver3ByteCjkProducesValidUtf8AndEveryPhysicalLineAtMost75Octets() throws Exception {
        // 3-byte CJK chars positioned so byte 75 falls mid-character without safe UTF-8 folding
        String longCjk = "SUMMARY:" + "驾考科目二倒车入库边角线精准控制实操训练超长中文折叠验证".repeat(4);
        String folded = IcsCalendarBuilder.foldLine(longCjk);

        String[] physicalLines = folded.split("\r\n");
        assertThat(physicalLines.length).isGreaterThan(1);
        for (int i = 0; i < physicalLines.length; i++) {
            byte[] lineBytes = physicalLines[i].getBytes(StandardCharsets.UTF_8);
            assertThat(lineBytes.length)
                    .as("Physical line %d exceeds 75 octets: %s", i, physicalLines[i])
                    .isLessThanOrEqualTo(75);
            // Strict UTF-8 decoding (no malformed/unmappable byte sequences)
            String decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(lineBytes))
                    .toString();
            assertThat(decoded).isEqualTo(physicalLines[i]);
            if (i > 0) {
                assertThat(physicalLines[i]).startsWith(" ");
            }
        }
        assertThat(folded.replace("\r\n ", "")).isEqualTo(longCjk);

        // Full calendar output with long 3-byte CJK + 4-byte emoji surrogate pairs
        IcsCalendarBuilder builder = new IcsCalendarBuilder(FIXED_CLOCK);
        BizAppointment appt = new BizAppointment();
        appt.setId(703L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2027, 1, 8, 9, 0));
        appt.setRemark("🚗".repeat(5) + "中文三字节字符边界折叠测试".repeat(8));
        byte[] icsBytes = builder.buildAppointmentIcs(appt, "光谷示范驾校总校训练场区", "武汉市东湖新技术开发区光谷大道特1号");

        String decodedIcs = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(icsBytes))
                .toString();
        for (String physicalLine : decodedIcs.split("\r\n")) {
            assertThat(physicalLine.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        }
    }

    @Test
    void examIcsBlocksCrossSchoolAndUnboundCoachIdorAndCancelledAppointmentReturns400() {
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        UserDisplayService userDisplayService = mock(UserDisplayService.class);
        ExamRegistrationController examController = new ExamRegistrationController(
                regMapper, studentMapper, coachMapper, userDisplayService,
                mock(ExamRegistrationCommandService.class), mock(ExamReadinessService.class),
                new IcsCalendarBuilder(FIXED_CLOCK));

        BizExamRegistration reg = new BizExamRegistration();
        reg.setId(500L);
        reg.setSchoolId(10L);
        reg.setStudentId(50L);
        reg.setExamSubject("SUBJECT2");
        reg.setExamDate(LocalDate.of(2027, 2, 1));
        reg.setStatus("APPROVED");
        when(regMapper.selectById(500L)).thenReturn(reg);

        SysStudent student = new SysStudent();
        student.setId(50L);
        student.setUserId(5001L);
        student.setSchoolId(10L);
        student.setCoachId(20L);
        when(studentMapper.selectById(50L)).thenReturn(student);

        // Cross-school coach even with identical coachId=20 -> 403
        setAuth(601L, Roles.COACH, 99L);
        SysCoach crossSchoolCoach = new SysCoach();
        crossSchoolCoach.setId(20L);
        crossSchoolCoach.setSchoolId(99L);
        when(coachMapper.selectOne(any())).thenReturn(crossSchoolCoach);
        assertThatThrownBy(() -> examController.exportIcs(500L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Same-school unbound coach (coachId=21 != 20) -> 403
        setAuth(602L, Roles.COACH, 10L);
        SysCoach unboundCoach = new SysCoach();
        unboundCoach.setId(21L);
        unboundCoach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(unboundCoach);
        assertThatThrownBy(() -> examController.exportIcs(500L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Student with null coachId -> even bound-school coach gets 403
        student.setCoachId(null);
        SysCoach sameSchoolCoach = new SysCoach();
        sameSchoolCoach.setId(20L);
        sameSchoolCoach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(sameSchoolCoach);
        assertThatThrownBy(() -> examController.exportIcs(500L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Cancelled appointment ICS -> 400
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        AppointmentCommandService apptCmd = new AppointmentCommandService(
                apptMapper, studentMapper, coachMapper, mock(BizTrainingMapper.class), new IntegrationProperties());
        AppointmentController apptController = new AppointmentController(
                apptMapper, studentMapper, coachMapper, userDisplayService, apptCmd,
                null, mock(SysSchoolMapper.class), new IcsCalendarBuilder(FIXED_CLOCK));

        BizAppointment cancelled = new BizAppointment();
        cancelled.setId(901L);
        cancelled.setSchoolId(10L);
        cancelled.setStudentId(50L);
        cancelled.setCoachId(20L);
        cancelled.setAppointmentTime(LocalDateTime.of(2027, 2, 2, 10, 0));
        cancelled.setStatus("CANCELLED");
        when(apptMapper.selectById(901L)).thenReturn(cancelled);

        setAuth(1L, Roles.ADMIN, null);
        assertThatThrownBy(() -> apptController.exportIcs(901L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // 2. Webhook SSRF & Secret Masking Probes
    // -------------------------------------------------------------------------

    @Test
    void webhookValidatorRejectsTrailingDotReservedHostnames() {
        ExternalReminderProperties props = new ExternalReminderProperties();
        WebhookUrlValidator publicDnsValidator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});

        // Trailing-dot FQDN forms of reserved/loopback hostnames must be blocked at hostname level
        for (String trailingDotUrl : List.of(
                "https://localhost./hook",
                "https://api.localhost./hook",
                "https://svc.local./hook",
                "https://db.internal./hook",
                "https://metadata.google.internal./computeMetadata/v1/")) {
            assertThatThrownBy(() -> publicDnsValidator.validateAndNormalize(trailingDotUrl))
                    .describedAs("Expected SSRF hostname block for trailing-dot URL: %s", trailingDotUrl)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void webhookValidatorRejectsUserinfoFragmentsAndSpecialIps() throws Exception {
        ExternalReminderProperties props = new ExternalReminderProperties();
        WebhookUrlValidator publicDnsValidator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});

        // Userinfo and fragments (including empty fragment '#') must be rejected
        for (String badUri : List.of(
                "https://user:secret@hooks.example.com/notify",
                "https://user@hooks.example.com/notify",
                "https://hooks.example.com/notify#frag",
                "https://hooks.example.com/notify#")) {
            assertThatThrownBy(() -> publicDnsValidator.validateAndNormalize(badUri))
                    .as("Expected userinfo/fragment rejection for URL: %s", badUri)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }

        // Special IP vectors (both string literal and explicit 16-byte IPv6 forms)
        List<InetAddress> blockedAddrs = List.of(
                InetAddress.getByName("0.0.0.0"),
                InetAddress.getByName("100.64.0.1"),
                InetAddress.getByName("100.127.255.254"),
                InetAddress.getByName("::ffff:127.0.0.1"),
                InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1}),
                InetAddress.getByName("::ffff:169.254.169.254"),
                InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, (byte) 169, (byte) 254, (byte) 169, (byte) 254}),
                InetAddress.getByName("64:ff9b::127.0.0.1"),
                InetAddress.getByName("64:ff9b:1::127.0.0.1"));

        for (InetAddress addr : blockedAddrs) {
            WebhookUrlValidator ipValidator = new WebhookUrlValidator(props, host -> new InetAddress[]{addr});
            assertThatThrownBy(() -> ipValidator.validateAndNormalize("https://webhook.example.com/hook"))
                    .as("Expected SSRF IP block for resolved address: %s", addr.getHostAddress())
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void webhookQueryTokenIsStrippedFromPrefVoAndTargetMaskedAndPiiCryptoIsCaseSensitiveAndFailClosed() {
        // 1. PiiCryptoService case-preserving roundtrip & fail-closed on missing master key
        PiiCryptoService crypto = new PiiCryptoService(MASTER_KEY, true);
        String mixedSecret = "AbCdEf_123!@#_XyZ_秘钥";
        String cipher = crypto.encryptSecret(mixedSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);
        assertThat(cipher).startsWith("ENC:v1:");
        assertThat(crypto.decryptSecret(cipher, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isEqualTo(mixedSecret);
        assertThatThrownBy(() -> crypto.decryptSecret(cipher, "wrong_aad"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(500);

        PiiCryptoService noKey = new PiiCryptoService("", false);
        assertThat(noKey.isMasterKeyConfigured()).isFalse();
        assertThatThrownBy(() -> noKey.encryptSecret(mixedSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> noKey.decryptSecret(cipher, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(500);

        // 2. Query-string ?token=secret stripped from ExternalReminderPrefVO and targetMasked
        BizExternalReminderPrefMapper prefMapper = mock(BizExternalReminderPrefMapper.class);
        BizExternalReminderLogMapper logMapper = mock(BizExternalReminderLogMapper.class);
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        EmailExternalNotifyChannel emailChannel = mock(EmailExternalNotifyChannel.class);
        ExternalReminderProperties props = new ExternalReminderProperties();
        WebhookUrlValidator validator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});
        WebhookExternalNotifyChannel webhookChannel = new WebhookExternalNotifyChannel(
                validator,
                crypto,
                new ObjectMapper(),
                (uri, body, sig) -> new WebhookExternalNotifyChannel.WebhookHttpResponse(200, "ok"),
                FIXED_CLOCK);

        ExternalReminderService service = new ExternalReminderService(
                prefMapper, logMapper, regMapper, apptMapper, studentMapper, userMapper,
                emailChannel, webhookChannel, new DevLogExternalNotifyChannel(props),
                validator, crypto, props,
                new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties()),
                FIXED_CLOCK);

        SecurityUser stu = new SecurityUser(301L, "stu301", "", Roles.STUDENT, 1L, true);
        when(prefMapper.selectOne(any())).thenReturn(null);

        ExternalReminderPrefRequest req = new ExternalReminderPrefRequest();
        req.setEmailEnabled(false);
        req.setWebhookEnabled(true);
        req.setWebhookUrl("https://hooks.example.com/robot/send?token=secret-abc-999");
        req.setWebhookSecret(mixedSecret);

        ExternalReminderPrefVO updatedVo = service.updatePreferences(stu, req);
        assertThat(updatedVo.getWebhookUrl()).isEqualTo("https://hooks.example.com/robot/send");
        assertThat(updatedVo.getWebhookUrl()).doesNotContain("secret-abc-999").doesNotContain("token=");
        assertThat(updatedVo.isHasWebhookSecret()).isTrue();

        ArgumentCaptor<BizExternalReminderPref> savedCaptor = ArgumentCaptor.forClass(BizExternalReminderPref.class);
        verify(prefMapper).insert(savedCaptor.capture());
        when(prefMapper.selectOne(any())).thenReturn(savedCaptor.getValue());
        when(userMapper.selectById(301L)).thenReturn(new SysUser());
        when(emailChannel.isReady()).thenReturn(false);

        ExternalReminderPrefVO fetchedVo = service.getPreferences(stu);
        assertThat(fetchedVo.getWebhookUrl()).isEqualTo("https://hooks.example.com/robot/send");

        ExternalReminderTestResultVO testRes = service.sendTestReminder(stu);
        assertThat(testRes.getResults()).hasSize(1);
        assertThat(testRes.getResults().get(0).getTargetMasked()).isEqualTo("https://hooks.example.com/robot/send");

        ArgumentCaptor<BizExternalReminderLog> logCaptor = ArgumentCaptor.forClass(BizExternalReminderLog.class);
        verify(logMapper).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().getTargetMasked()).isEqualTo("https://hooks.example.com/robot/send");
        assertThat(logCaptor.getValue().getTargetMasked()).doesNotContain("secret-abc-999");
    }

    // -------------------------------------------------------------------------
    // 3. StudyPlus, Multi-License Isolation & Scheduler Probes
    // -------------------------------------------------------------------------

    @Test
    void exactLicenseTokenIsolationAndActiveSimulationRedactionAndOfflineSyncBoundaries() {
        BizQuestion c1c2 = question(1L, 1, "小车基础", "C1,C2");
        BizQuestion aOnly = question(2L, 1, "客车专有", "A");
        BizQuestion bOnly = question(3L, 1, "货车专有", "B");
        BizQuestion defMoto = question(4L, 1, "摩托专有", "D,E,F");
        BizQuestion legacyNull = question(5L, 1, "历史通用", null);

        List<BizQuestion> pool = List.of(c1c2, aOnly, bOnly, defMoto, legacyNull);

        // C1,C2 + NULL must NOT match A, B, D, E, F
        for (String nonC : List.of("A", "B", "D", "E", "F")) {
            assertThat(QuestionQueryService.filterInMemory(pool, nonC, "ALL", "ALL"))
                    .extracting(BizQuestion::getId)
                    .doesNotContain(1L, 5L);
        }
        assertThat(QuestionQueryService.filterInMemory(pool, "C1", "ALL", "ALL"))
                .extracting(BizQuestion::getId)
                .containsExactly(1L, 5L);
        assertThat(QuestionQueryService.filterInMemory(pool, "E", "ALL", "ALL"))
                .extracting(BizQuestion::getId)
                .containsExactly(4L);

        // StudyPlusService probes
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        BizMockExamSessionMapper sessionMapper = mock(BizMockExamSessionMapper.class);
        BizPracticeProgressMapper progressMapper = mock(BizPracticeProgressMapper.class);
        BizStudyCheckinMapper checkinMapper = mock(BizStudyCheckinMapper.class);
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);

        StudyPlusService service = new StudyPlusService(
                queryService, sessionMapper, progressMapper, checkinMapper, wrongBookMapper,
                new ObjectMapper(), null, null, FIXED_CLOCK);
        SecurityUser student = new SecurityUser(88L, "stu88", "", Roles.STUDENT, 1L, true);

        when(queryService.listBySubject(1)).thenReturn(List.of(c1c2, aOnly));
        when(queryService.mapByIds(List.of(1L))).thenReturn(Map.of(1L, c1c2));

        // Active SIMULATION containing question 1: redacts question 1 in /questions, blocks /mnemonic and /offline-pack
        BizMockExamSession activeSim = new BizMockExamSession();
        activeSim.setUserId(88L);
        activeSim.setStatus("ACTIVE");
        activeSim.setMode("SIMULATION");
        activeSim.setQuestionIdsJson("[1]");
        activeSim.setExpiresAt(LocalDateTime.now(FIXED_CLOCK).plusMinutes(15));
        when(sessionMapper.selectList(any())).thenReturn(List.of(activeSim));

        StudyQuestionPageVO page = service.questions(student, 1, "ALL", "ALL", "ALL", "RECITE", 0, 20);
        assertThat(page.getItems().get(0).getRedactedBySimulation()).isTrue();
        assertThat(page.getItems().get(0).getAnswer()).isNull();
        assertThat(page.getItems().get(0).getAnalysis()).isNull();
        assertThat(page.getItems().get(0).getMnemonicHint()).isNull();
        assertThat(page.getItems().get(1).getRedactedBySimulation()).isNull();
        assertThat(page.getItems().get(1).getAnswer()).isEqualTo("A");

        StudyMnemonicRequest mnemonicReq = new StudyMnemonicRequest();
        mnemonicReq.setQuestionId(1L);
        assertThatThrownBy(() -> service.mnemonic(student, mnemonicReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.offlinePack(student, 1, "C1", "ALL", 100))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // offline-sync > 200 cap rejected with 400
        OfflineSyncRequest overCap = new OfflineSyncRequest();
        List<OfflineSyncRequest.WrongItem> items201 = new ArrayList<>();
        for (int i = 1; i <= 201; i++) {
            OfflineSyncRequest.WrongItem w = new OfflineSyncRequest.WrongItem();
            w.setQuestionId((long) i);
            w.setUserAnswer("B");
            items201.add(w);
        }
        overCap.setWrongItems(items201);
        assertThatThrownBy(() -> service.offlineSync(88L, overCap))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        verify(wrongBookMapper, never()).upsertWrongBook(any(), any(), any(), any(), any());

        // offline-sync isolates unknown questionIds
        when(queryService.mapByIds(any())).thenReturn(Map.of(1L, c1c2));
        when(checkinMapper.selectList(any())).thenReturn(List.of());
        OfflineSyncRequest mixedSync = new OfflineSyncRequest();
        OfflineSyncRequest.WrongItem valid = new OfflineSyncRequest.WrongItem();
        valid.setQuestionId(1L);
        valid.setUserAnswer("B");
        OfflineSyncRequest.WrongItem unknown = new OfflineSyncRequest.WrongItem();
        unknown.setQuestionId(999999L);
        unknown.setUserAnswer("C");
        OfflineSyncRequest.WrongItem invalidId = new OfflineSyncRequest.WrongItem();
        invalidId.setQuestionId(-5L);
        invalidId.setUserAnswer("D");
        mixedSync.setWrongItems(List.of(valid, unknown, invalidId));

        OfflineSyncVO syncVO = service.offlineSync(88L, mixedSync);
        assertThat(syncVO.getSyncedWrongCount()).isEqualTo(1);
        assertThat(syncVO.getIgnoredCount()).isEqualTo(2);
        verify(wrongBookMapper, times(1)).upsertWrongBook(eq(88L), eq(1L), eq("B"), eq("A"), any());
    }

    @Test
    void schedulerPerRecordFailureIsolationAndIdempotentDedupKey() {
        BizExternalReminderPrefMapper prefMapper = mock(BizExternalReminderPrefMapper.class);
        BizExternalReminderLogMapper logMapper = mock(BizExternalReminderLogMapper.class);
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        EmailExternalNotifyChannel emailChannel = mock(EmailExternalNotifyChannel.class);
        WebhookExternalNotifyChannel webhookChannel = mock(WebhookExternalNotifyChannel.class);
        ExternalReminderProperties props = new ExternalReminderProperties();
        props.setEnabled(true);
        WebhookUrlValidator validator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});

        ExternalReminderService service = new ExternalReminderService(
                prefMapper, logMapper, regMapper, apptMapper, studentMapper, userMapper,
                emailChannel, webhookChannel, new DevLogExternalNotifyChannel(props),
                validator, new PiiCryptoService(MASTER_KEY, true), props,
                new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties()),
                FIXED_CLOCK);

        when(emailChannel.isReady()).thenReturn(true);
        when(regMapper.selectList(any())).thenReturn(List.of());

        // Appt 1 throws, Appt 2 hits DuplicateKeyException on log insert, Appt 3 succeeds
        BizAppointment appt1 = appt(101L, 1L, LocalDateTime.of(2026, 12, 30, 13, 0));
        BizAppointment appt2 = appt(102L, 2L, LocalDateTime.of(2026, 12, 30, 13, 15));
        BizAppointment appt3 = appt(103L, 3L, LocalDateTime.of(2026, 12, 30, 13, 30));
        when(appointmentMapperOr(apptMapper)).thenReturn(List.of(appt1, appt2, appt3));

        when(studentMapper.selectById(1L)).thenThrow(new RuntimeException("boom-1"));
        SysStudent s2 = student(2L, 202L);
        SysStudent s3 = student(3L, 203L);
        when(studentMapper.selectById(2L)).thenReturn(s2);
        when(studentMapper.selectById(3L)).thenReturn(s3);
        when(userMapper.selectById(202L)).thenReturn(activeUser(202L, "u2@example.com"));
        when(userMapper.selectById(203L)).thenReturn(activeUser(203L, "u3@example.com"));
        when(prefMapper.selectOne(any())).thenReturn(null);
        when(logMapper.selectCount(any())).thenReturn(0L);
        when(emailChannel.send(any())).thenReturn(
                new ExternalNotifyResult("EMAIL", ExternalNotifyStatus.SENT, "u*@example.com", "ok"));
        when(logMapper.insert(any()))
                .thenThrow(new DuplicateKeyException("dup"))
                .thenReturn(1);

        ExternalReminderScheduler scheduler = new ExternalReminderScheduler(service, props);
        scheduler.scheduledScan();

        // Both appt2 and appt3 reached send without aborting on appt1 exception or appt2 DuplicateKeyException
        verify(emailChannel, times(2)).send(any());

        // Second scan where dedupExists returns 1L skips all sends idempotently
        when(logMapper.selectCount(any())).thenReturn(1L);
        ExternalReminderScanSummaryVO second = service.scanAndDispatch(false);
        assertThat(second.getSkipped()).isGreaterThanOrEqualTo(2);
        verify(emailChannel, times(2)).send(any());
    }

    // -------------------------------------------------------------------------
    // 4. Entity-to-DDL Alignment Probe (V20261233)
    // -------------------------------------------------------------------------

    @Test
    void bizQuestionAndAllFourPkg4EntitiesAlignWithV20261233Ddl() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");

        TableInfo qInfo = TableInfoHelper.initTableInfo(assistant, BizQuestion.class);
        assertThat(qInfo.getTableName()).isEqualTo("biz_question");
        Set<String> qCols = columnSet(qInfo);
        assertThat(qCols).contains("license_types", "region_code", "special_topic");

        TableInfo progressInfo = TableInfoHelper.initTableInfo(assistant, BizPracticeProgress.class);
        assertThat(progressInfo.getTableName()).isEqualTo("biz_practice_progress");
        assertThat(progressInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(progressInfo)).containsExactlyInAnyOrder(
                "user_id", "subject", "license_type", "region_code", "special_topic",
                "practice_mode", "last_question_id", "last_index", "total_count",
                "answered_count", "correct_count", "create_time", "update_time");

        TableInfo checkinInfo = TableInfoHelper.initTableInfo(assistant, BizStudyCheckin.class);
        assertThat(checkinInfo.getTableName()).isEqualTo("biz_study_checkin");
        assertThat(checkinInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(checkinInfo)).containsExactlyInAnyOrder(
                "user_id", "checkin_date", "questions_count", "correct_count",
                "study_minutes", "audio_minutes", "sim_count", "create_time", "update_time");

        TableInfo prefInfo = TableInfoHelper.initTableInfo(assistant, BizExternalReminderPref.class);
        assertThat(prefInfo.getTableName()).isEqualTo("biz_external_reminder_pref");
        assertThat(prefInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(prefInfo)).containsExactlyInAnyOrder(
                "user_id", "email_enabled", "email_address", "webhook_enabled",
                "webhook_url", "webhook_secret_cipher", "sms_enabled", "remind_exam_24h",
                "remind_appt_2h", "create_time", "update_time");

        TableInfo logInfo = TableInfoHelper.initTableInfo(assistant, BizExternalReminderLog.class);
        assertThat(logInfo.getTableName()).isEqualTo("biz_external_reminder_log");
        assertThat(logInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(logInfo)).containsExactlyInAnyOrder(
                "user_id", "reminder_type", "target_id", "channel_type",
                "target_masked", "dedup_key", "status", "error_message", "sent_at");
    }

    private static Set<String> columnSet(TableInfo tableInfo) {
        return tableInfo.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .collect(Collectors.toSet());
    }

    private static List<BizAppointment> appointmentMapperOr(BizAppointmentMapper mapper) {
        return mapper.selectList(any());
    }

    private static BizQuestion question(Long id, int subject, String title, String licenseTypes) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setTitle(title);
        q.setOptionA("A");
        q.setOptionB("B");
        q.setAnswer("A");
        q.setAnalysis("解析");
        q.setChapter("交规");
        q.setLicenseTypes(licenseTypes);
        return q;
    }

    private static BizAppointment appt(Long id, Long studentId, LocalDateTime time) {
        BizAppointment a = new BizAppointment();
        a.setId(id);
        a.setStudentId(studentId);
        a.setSubjectType("SUBJECT2");
        a.setAppointmentTime(time);
        a.setStatus("BOOKED");
        return a;
    }

    private static SysStudent student(Long id, Long userId) {
        SysStudent s = new SysStudent();
        s.setId(id);
        s.setUserId(userId);
        return s;
    }

    private static SysUser activeUser(Long id, String email) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setStatus(1);
        u.setEmail(email);
        return u;
    }

    private static void setAuth(Long userId, String role, Long schoolId) {
        SecurityUser user = new SecurityUser(userId, role.toLowerCase(), "", role, schoolId, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}
