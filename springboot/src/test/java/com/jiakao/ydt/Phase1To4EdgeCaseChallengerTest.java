package com.jiakao.ydt;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.billing.service.TuitionOrderService;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.AccountDeletionRequest;
import com.jiakao.ydt.compliance.dto.AccountDeletionStatusVO;
import com.jiakao.ydt.compliance.entity.BizAccountDeletionRequest;
import com.jiakao.ydt.compliance.entity.BizDataExportTask;
import com.jiakao.ydt.compliance.mapper.BizAccountDeletionRequestMapper;
import com.jiakao.ydt.compliance.mapper.BizDataExportTaskMapper;
import com.jiakao.ydt.compliance.mapper.SysLegalDocumentMapper;
import com.jiakao.ydt.compliance.mapper.SysUserConsentLogMapper;
import com.jiakao.ydt.compliance.service.AccountDeletionScheduler;
import com.jiakao.ydt.compliance.service.AccountDeletionService;
import com.jiakao.ydt.compliance.service.ConsentGateInterceptor;
import com.jiakao.ydt.compliance.service.ConsentService;
import com.jiakao.ydt.compliance.service.DataExportService;
import com.jiakao.ydt.compliance.service.LegalDocumentService;
import com.jiakao.ydt.config.DualRedisConfiguration;
import com.jiakao.ydt.config.RedisDualProperties;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.evalarena.entity.BizAiEvalCaseResult;
import com.jiakao.ydt.evalarena.entity.BizAiEvalRun;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalCaseResultMapper;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalRunMapper;
import com.jiakao.ydt.insurance.dto.InsurancePolicyCreateRequest;
import com.jiakao.ydt.insurance.dto.PassRatePredictionVO;
import com.jiakao.ydt.insurance.entity.BizInsuranceClaim;
import com.jiakao.ydt.insurance.entity.BizInsurancePolicy;
import com.jiakao.ydt.insurance.entity.BizPassRateSnapshot;
import com.jiakao.ydt.insurance.mapper.BizInsuranceClaimMapper;
import com.jiakao.ydt.insurance.mapper.BizInsurancePolicyMapper;
import com.jiakao.ydt.insurance.mapper.BizPassRateSnapshotMapper;
import com.jiakao.ydt.insurance.service.InsuranceExamEventListener;
import com.jiakao.ydt.insurance.service.InsuranceService;
import com.jiakao.ydt.insurance.service.PassRatePredictionService;
import com.jiakao.ydt.insurance.spi.LocalMockInsuranceGateway;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.controller.OcrController;
import com.jiakao.ydt.ocr.dto.OcrRecognizeRequest;
import com.jiakao.ydt.ocr.entity.BizOcrTaskLog;
import com.jiakao.ydt.ocr.mapper.BizOcrTaskLogMapper;
import com.jiakao.ydt.ocr.provider.AliyunOcrAdapter;
import com.jiakao.ydt.ocr.provider.BaiduOcrAdapter;
import com.jiakao.ydt.ocr.provider.LocalMockOcrAdapter;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.sandbox.dto.DemoSeedResultVO;
import com.jiakao.ydt.sandbox.service.SandboxDemoPackageSeeder;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.AliyunSmsVerificationChannel;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.sms.channel.TencentSmsVerificationChannel;
import com.jiakao.ydt.sms.config.SmsProperties;
import com.jiakao.ydt.sms.dto.SmsLoginRequest;
import com.jiakao.ydt.sms.entity.SysSmsSendLog;
import com.jiakao.ydt.sms.mapper.SysSmsSendLogMapper;
import com.jiakao.ydt.sms.service.SmsAuthService;
import com.jiakao.ydt.sms.service.SmsOtpService;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.ObjectStorageConfiguration;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import com.jiakao.ydt.storage.StoredObjectData;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import com.jiakao.ydt.controller.EnrollmentController;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.service.AuthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Gate 2 Empirical Challenger (Backend Security, Concurrency, Idempotency & Edge-Case Probes)
 * covering OPT-04, OPT-07, FEAT-01 ~ FEAT-04, plus full {@link YdtApplication} {@code @SpringBootTest} startup.
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "spring.cache.type=simple",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key",
                "app.questions.builtin-seed-enabled=false",
                "app.alerts.scheduled-scan-enabled=false",
                "app.payment.reconcile-enabled=false",
                "app.external-reminder.enabled=false",
                "app.lifecycle.enabled=false",
                "app.sms.provider=aliyun",
                "app.sms.aliyun.enabled=true",
                "app.sms.aliyun.access-key-id=test-ak",
                "app.sms.aliyun.access-key-secret=test-sk",
                "app.sms.aliyun.sign-name=驾考直通车",
                "app.sms.aliyun.template-code=SMS_123456"
        }
)
class Phase1To4EdgeCaseChallengerTest {

    @MockBean
    private DataSource dataSource;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private SmsOtpService springSmsOtpService;

    @Autowired
    private AliyunSmsVerificationChannel springAliyunSmsChannel;

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-02T06:00:00Z"), SHANGHAI);
    private static final Pattern ID_CARD_18_PATTERN = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x32
    };

    @BeforeAll
    static void initMybatisTables() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "challenger");
        assistant.setCurrentNamespace(Phase1To4EdgeCaseChallengerTest.class.getName());
        for (Class<?> entityClass : List.of(
                SysUser.class, SysStudent.class, SysCoach.class, SysSchool.class, SysMediaFile.class,
                SysSmsSendLog.class, BizOcrTaskLog.class, BizEnrollment.class, BizPassRateSnapshot.class,
                BizInsurancePolicy.class, BizInsuranceClaim.class, BizTuitionOrder.class, BizTuitionBill.class,
                BizPaymentTransaction.class, BizSchoolLedger.class, BizAccountDeletionRequest.class,
                BizDataExportTask.class, BizChatMessage.class, BizTrainingPackage.class, BizAgreementTemplate.class,
                BizAiEvalRun.class, BizAiEvalCaseResult.class, SysAuditLog.class)) {
            if (TableInfoHelper.getTableInfo(entityClass) == null) {
                TableInfoHelper.initTableInfo(assistant, entityClass);
            }
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // =========================================================================
    // 1. FEAT-01: SMS Probes
    // =========================================================================

    @Test
    void smsMissingOrInvalidCaptchaDoesNotLeakQuotaAndDevLogNeverLogsRawOtpOrPhone() {
        SmsProperties props = new SmsProperties();
        SecurityStateStore stateStore = new SecurityStateStore();
        SvgCaptchaService captchaService = new SvgCaptchaService(stateStore, 180);
        DevLogVerificationChannel devLog = spy(new DevLogVerificationChannel());
        SysSmsSendLogMapper logMapper = mock(SysSmsSendLogMapper.class);

        Logger devChannelLogger = (Logger) LoggerFactory.getLogger(DevLogVerificationChannel.class);
        Logger smsServiceLogger = (Logger) LoggerFactory.getLogger(SmsOtpService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        devChannelLogger.addAppender(appender);
        smsServiceLogger.addAppender(appender);

        try {
            SmsOtpService otpService = new SmsOtpService(
                    props, stateStore, captchaService,
                    new AliyunSmsVerificationChannel(false, "", "", ""),
                    mock(TencentSmsVerificationChannel.class),
                    devLog, logMapper, FIXED_CLOCK);

            String rawPhone = "13812345678";
            String phoneHash = SmsOtpService.phoneHash(rawPhone);
            String ip = "203.0.113.42";
            String ipHash = SmsOtpService.ipHash(ip);

            // Missing / blank / wrong captcha must all fail with CAPTCHA_REQUIRED without leaking quota
            for (String[] badCap : new String[][]{
                    {null, null},
                    {"", ""},
                    {"non-existent-id", "12"},
            }) {
                assertThatThrownBy(() -> otpService.sendOtp("LOGIN", rawPhone, ip, badCap[0], badCap[1]))
                        .isInstanceOf(BusinessException.class)
                        .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                                .isEqualTo(ResultCode.CAPTCHA_REQUIRED.getCode()));
            }
            var realCap = captchaService.generate();
            assertThatThrownBy(() -> otpService.sendOtp("LOGIN", rawPhone, ip, realCap.getCaptchaId(), "WRONG"))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ResultCode.CAPTCHA_REQUIRED.getCode()));

            assertThat(stateStore.get(SmsOtpService.cooldownKey(phoneHash))).isEmpty();
            assertThat(stateStore.getCount(SmsOtpService.phoneHourKey(phoneHash))).isZero();
            assertThat(stateStore.getCount(SmsOtpService.phoneDayKey(phoneHash))).isZero();
            assertThat(stateStore.getCount(SmsOtpService.ipHourKey(ipHash))).isZero();
            verify(logMapper, never()).insert(any());

            // Valid captcha succeeds and captures OTP; verify logs never expose plaintext OTP or 11-digit phone
            AtomicReference<String> capturedOtp = new AtomicReference<>();
            doAnswer(inv -> {
                capturedOtp.set(((VerificationMessage) inv.getArgument(0)).code());
                return inv.callRealMethod();
            }).when(devLog).sendWithResult(any());

            var validCap = captchaService.generate();
            String capAnswer = stateStore.get("sec:captcha:" + validCap.getCaptchaId()).orElseThrow();
            otpService.sendOtp("LOGIN", rawPhone, ip, validCap.getCaptchaId(), capAnswer);

            String otp = capturedOtp.get();
            assertThat(otp).matches("\\d{6}");

            // Also probe notification SMS log output
            otpService.sendNotificationSms("NOTIFY_BOOKING", rawPhone, "约车确认", "您已预约科二练车");

            assertThat(appender.list).isNotEmpty();
            for (ILoggingEvent ev : appender.list) {
                String msg = ev.getFormattedMessage();
                assertThat(msg)
                        .as("DevLog/SmsOtpService log must never contain plaintext OTP or raw 11-digit phone")
                        .doesNotContain(otp)
                        .doesNotContain(rawPhone);
            }
            assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList())
                    .anySatisfy(m -> assertThat(m)
                            .contains("138****5678")
                            .contains(DevLogVerificationChannel.OTP_REDACTED_MARKER));
        } finally {
            devChannelLogger.detachAppender(appender);
            smsServiceLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void smsFiveStrikeInvalidationSingleUseReplayAndDuplicatePhoneFailClosed() {
        SmsProperties props = new SmsProperties();
        props.setPhoneCooldownSeconds(1);
        SecurityStateStore stateStore = new SecurityStateStore();
        SvgCaptchaService captchaService = new SvgCaptchaService(stateStore, 180);
        DevLogVerificationChannel devLog = spy(new DevLogVerificationChannel());

        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLog).sendWithResult(any());

        SmsOtpService otpService = new SmsOtpService(
                props, stateStore, captchaService, null, null, devLog, null, FIXED_CLOCK);

        // 5-strike invalidation
        otpService.issueAndSendOtpAfterCaptcha("LOGIN", "13911112222", "198.51.100.1");
        String otp1 = capturedOtp.get();
        String wrongOtp = "111111".equals(otp1) ? "222222" : "111111";
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> otpService.verifyAndConsumeOtp("LOGIN", "13911112222", wrongOtp))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("错误");
        }
        assertThatThrownBy(() -> otpService.verifyAndConsumeOtp("LOGIN", "13911112222", wrongOtp))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("作废");
        assertThatThrownBy(() -> otpService.verifyAndConsumeOtp("LOGIN", "13911112222", otp1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");

        // Single-use OTP cannot be replayed on login
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        RefreshTokenService rtService = mock(RefreshTokenService.class);
        SmsAuthService authService = new SmsAuthService(
                otpService, userMapper, studentMapper, schoolMapper, coachMapper,
                new BCryptPasswordEncoder(), null,
                new com.jiakao.ydt.security.JwtUtils("0123456789abcdef0123456789abcdef0123456789abcdef", 120),
                rtService,
                new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties()));

        otpService.issueAndSendOtpAfterCaptcha("LOGIN", "13933334444", "198.51.100.2");
        String otp2 = capturedOtp.get();
        SysUser activeStu = new SysUser();
        activeStu.setId(11L);
        activeStu.setUsername("stu11");
        activeStu.setRoleCode(Roles.STUDENT);
        activeStu.setStatus(1);
        activeStu.setTokenVersion(0);
        when(userMapper.selectList(any())).thenReturn(List.of(activeStu));

        SmsLoginRequest loginReq = new SmsLoginRequest();
        loginReq.setPhone("13933334444");
        loginReq.setCode(otp2);
        assertThat(authService.loginBySms(loginReq, "198.51.100.2").getToken()).isNotBlank();

        // Replay must fail
        assertThatThrownBy(() -> authService.loginBySms(loginReq, "198.51.100.2"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");

        // Duplicate phone across 2 sys_user rows fails closed with 409 without issuing tokens
        otpService.issueAndSendOtpAfterCaptcha("LOGIN", "13955556666", "198.51.100.3");
        String otp3 = capturedOtp.get();
        SysUser dupA = new SysUser();
        dupA.setId(21L);
        dupA.setStatus(1);
        SysUser dupB = new SysUser();
        dupB.setId(22L);
        dupB.setStatus(1);
        when(userMapper.selectList(any())).thenReturn(List.of(dupA, dupB));

        SmsLoginRequest dupReq = new SmsLoginRequest();
        dupReq.setPhone("13955556666");
        dupReq.setCode(otp3);
        assertThatThrownBy(() -> authService.loginBySms(dupReq, "198.51.100.3"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409));
        verify(rtService, times(1)).issueFamily(any(), any());
    }

    // =========================================================================
    // 2. FEAT-02: OCR Probes
    // =========================================================================

    @Test
    void ocrBlocksCrossUserIdorRejectsFakeJpegMagicBytesMasksSummaryAndEnforces429() throws Exception {
        BizOcrTaskLogMapper taskLogMapper = mock(BizOcrTaskLogMapper.class);
        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);
        ObjectStorageService storage = mock(ObjectStorageService.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);

        OcrProperties props = new OcrProperties();
        ObjectMapper om = new ObjectMapper();
        MediaUrlSigner signer = new MediaUrlSigner("0123456789abcdef0123456789abcdef0123456789abcdef", 900L, 7200L, FIXED_CLOCK);
        PublicRateLimitGuard rateLimitGuard = new PublicRateLimitGuard(
                new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());

        OcrService ocrService = new OcrService(
                props,
                new AliyunOcrAdapter(props, om),
                new BaiduOcrAdapter(props, om),
                new LocalMockOcrAdapter(),
                taskLogMapper,
                mediaFileMapper,
                storage,
                new MediaFileValidator(),
                signer,
                null,
                rateLimitGuard,
                schoolMapper,
                coachMapper,
                userMapper,
                enrollmentMapper,
                om,
                FIXED_CLOCK);

        AtomicLong taskSeq = new AtomicLong(100L);
        List<BizOcrTaskLog> insertedLogs = new ArrayList<>();
        doAnswer(inv -> {
            BizOcrTaskLog row = inv.getArgument(0);
            row.setId(taskSeq.incrementAndGet());
            insertedLogs.add(row);
            return 1;
        }).when(taskLogMapper).insert(any(BizOcrTaskLog.class));

        OcrController controller = new OcrController(ocrService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        // User A owns file 10, User C owns fake-JPEG file 11, User B owns valid PNG file 12
        SysMediaFile userAFile = new SysMediaFile();
        userAFile.setId(10L);
        userAFile.setUploaderUserId(101L);
        userAFile.setSchoolId(5L);
        userAFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        userAFile.setObjectKey("qualification_doc/2027/01/02/a.png");
        userAFile.setOriginalFilename("a.png");
        userAFile.setDeleted(0);
        when(mediaFileMapper.selectById(10L)).thenReturn(userAFile);

        SysMediaFile fakeJpgFile = new SysMediaFile();
        fakeJpgFile.setId(11L);
        fakeJpgFile.setUploaderUserId(303L);
        fakeJpgFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        fakeJpgFile.setObjectKey("qualification_doc/2027/01/02/fake.jpg");
        fakeJpgFile.setOriginalFilename("evil.jpg");
        fakeJpgFile.setDeleted(0);
        when(mediaFileMapper.selectById(11L)).thenReturn(fakeJpgFile);

        SysMediaFile validPngFile = new SysMediaFile();
        validPngFile.setId(12L);
        validPngFile.setUploaderUserId(202L);
        validPngFile.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        validPngFile.setObjectKey("qualification_doc/2027/01/02/real.png");
        validPngFile.setOriginalFilename("real_id.png");
        validPngFile.setDeleted(0);
        when(mediaFileMapper.selectById(12L)).thenReturn(validPngFile);

        // Anonymous without bindToken -> 401
        SecurityContextHolder.clearContext();
        mvc.perform(post("/ocr/recognize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"ID_CARD_FRONT\",\"mediaFileId\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        // User B tries IDOR on User A's file 10 -> 403
        SecurityUser userB = new SecurityUser(202L, "userB", "", Roles.STUDENT, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userB, null, userB.getAuthorities()));

        mvc.perform(post("/ocr/recognize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"ID_CARD_FRONT\",\"mediaFileId\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        verify(storage, never()).getObject(userAFile.getObjectKey());

        // Fake-JPEG (SVG, HTML, ZIP bytes renamed .jpg) rejected by magic-byte check -> 400
        SecurityUser userC = new SecurityUser(303L, "userC", "", Roles.STUDENT, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userC, null, userC.getAuthorities()));
        for (byte[] disguisedBytes : new byte[][]{
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8),
                "<!DOCTYPE html><html><body>fake</body></html>".getBytes(StandardCharsets.UTF_8),
                new byte[]{'P', 'K', 0x03, 0x04, 0x14, 0x00}
        }) {
            when(storage.getObject(fakeJpgFile.getObjectKey()))
                    .thenReturn(new StoredObjectData(disguisedBytes, "image/jpeg", disguisedBytes.length));
            mvc.perform(post("/ocr/recognize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"docType\":\"ID_CARD_FRONT\",\"mediaFileId\":11}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));
        }
        assertThat(insertedLogs).isEmpty();

        // Valid PNG passes up to 6 times per minute for User B, 7th returns 429; ID card masked in DB log; business tables untouched
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userB, null, userB.getAuthorities()));
        when(storage.getObject(validPngFile.getObjectKey()))
                .thenReturn(new StoredObjectData(VALID_PNG_BYTES, "image/png", VALID_PNG_BYTES.length));
        for (int i = 0; i < 6; i++) {
            mvc.perform(post("/ocr/recognize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"docType\":\"ID_CARD_FRONT\",\"mediaFileId\":12}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0));
        }
        mvc.perform(post("/ocr/recognize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"ID_CARD_FRONT\",\"mediaFileId\":12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(429));

        assertThat(insertedLogs).hasSize(6);
        for (BizOcrTaskLog row : insertedLogs) {
            String summary = row.getExtractedSummaryMasked();
            assertThat(summary)
                    .contains("4201**********1234")
                    .doesNotContain("420111199805161234");
            assertThat(ID_CARD_18_PATTERN.matcher(summary).find()).isFalse();
        }
        verifyNoInteractions(schoolMapper, coachMapper, enrollmentMapper);
    }

    // =========================================================================
    // 3. FEAT-03: Prediction & Insurance Probes
    // =========================================================================

    @Test
    void predictionColdStartAndCoachCrossStudentIdorIncludingUserIdTrap() {
        BizPassRateSnapshotMapper snapshotMapper = mock(BizPassRateSnapshotMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);

        PassRatePredictionService service = new PassRatePredictionService(
                snapshotMapper, studentMapper, coachMapper, mock(SysSchoolMapper.class),
                mock(SysUserMapper.class), mockExamMapper, mock(BizWrongBookMapper.class),
                mock(BizQuestionMapper.class), null, trainingMapper,
                mock(BizExamRegistrationMapper.class), new ObjectMapper(), FIXED_CLOCK);

        SysStudent student = new SysStudent();
        student.setId(10L);
        student.setUserId(1001L);
        student.setSchoolId(5L);
        student.setCoachId(33L);
        student.setLearningStage(1);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(studentMapper.selectById(10L)).thenReturn(student);

        // 0, 1, 2 mock exams -> always coldStart=true & predictedPassRate=null
        SecurityUser stuActor = new SecurityUser(1001L, "stu1001", "", Roles.STUDENT, 5L, true);
        for (int count : new int[]{0, 1, 2}) {
            List<BizMockExam> exams = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                BizMockExam e = new BizMockExam();
                e.setScore(95);
                e.setCreateTime(LocalDateTime.of(2027, 1, 1, 10, 0));
                exams.add(e);
            }
            when(mockExamMapper.selectList(any())).thenReturn(exams);
            PassRatePredictionVO vo = service.predictMy(stuActor, "SUBJECT1");
            assertThat(vo.isColdStart()).isTrue();
            assertThat(vo.getPredictedPassRate()).isNull();
        }

        // Coach cross-student IDOR: even if attacker coach's userId == 33 (matching student.coachId!),
        // their SysCoach.id is 44 != 33 -> must reject with 403
        SysCoach attackerCoach = new SysCoach();
        attackerCoach.setId(44L);
        attackerCoach.setUserId(33L);
        when(coachMapper.selectOne(any())).thenReturn(attackerCoach);
        SecurityUser attackerCoachActor = new SecurityUser(33L, "coach_trap", "", Roles.COACH, 5L, true);

        assertThatThrownBy(() -> service.predictForStudent(attackerCoachActor, 10L, "SUBJECT1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
    }

    @Test
    void ledgerSchoolNetStrictlyExcludesInsurancePremiumAndUnpaidNeverIssuesPolicy() {
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        BizSchoolLedgerMapper ledgerMapper = mock(BizSchoolLedgerMapper.class);
        BizTrainingAgreementMapper agreementMapper = mock(BizTrainingAgreementMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

        PaymentProperties payProps = new PaymentProperties();
        payProps.setPlatformFeeRate(new BigDecimal("0.0600"));

        PaymentSettlementService settlementService = new PaymentSettlementService(
                orderMapper, billMapper, txMapper, refundMapper, ledgerMapper, agreementMapper,
                studentMapper, userMapper, coachMapper, schoolMapper, enrollmentMapper,
                mock(PaymentGatewayRouter.class), payProps, null, PiiCryptoService.noKeyFallback(),
                eventPublisher, mock(AlertNotificationService.class), null, packageMapper, FIXED_CLOCK);

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(7L);
        pkg.setInsuranceOptional(1);
        pkg.setInsurancePremiumCents(9900);
        pkg.setInsuranceCoverageCents(50000);
        when(packageMapper.selectById(7L)).thenReturn(pkg);

        // Installment 2-phase order: tuition 3000.00 (1500 + 1500) + insurance 99.00 on Phase 1 = 3099.00
        BizTuitionOrder order = new BizTuitionOrder();
        order.setId(801L);
        order.setOrderNo("ORD-INS-801");
        order.setSchoolId(5L);
        order.setPackageId(7L);
        order.setStudentUserId(1001L);
        order.setStudentId(10L);
        order.setTotalAmount(new BigDecimal("3099.00"));
        order.setPaidAmount(BigDecimal.ZERO);
        order.setPlatformFeeRate(new BigDecimal("0.0600"));
        order.setStatus("PENDING_PAY");
        order.setAutoEnrolled(1);
        order.setInsuranceSelected(1);

        BizTuitionBill bill1 = new BizTuitionBill();
        bill1.setId(901L);
        bill1.setOrderId(801L);
        bill1.setPhaseNo(1);
        bill1.setPhaseTitle("首期学费（含考试险）");
        bill1.setAmount(new BigDecimal("1599.00"));
        bill1.setPaidAmount(BigDecimal.ZERO);
        bill1.setStatus("PAYING");

        BizTuitionBill bill2 = new BizTuitionBill();
        bill2.setId(902L);
        bill2.setOrderId(801L);
        bill2.setPhaseNo(2);
        bill2.setPhaseTitle("尾款学费");
        bill2.setAmount(new BigDecimal("1500.00"));
        bill2.setPaidAmount(BigDecimal.ZERO);
        bill2.setStatus("UNPAID");

        BizPaymentTransaction txMismatch = new BizPaymentTransaction();
        txMismatch.setId(700L);
        txMismatch.setOutTradeNo("PAY-MISMATCH");
        txMismatch.setOrderId(801L);
        txMismatch.setBillId(901L);
        txMismatch.setAmount(new BigDecimal("1599.00"));
        txMismatch.setStatus("WAIT_BUYER_PAY");

        when(orderMapper.selectByIdForUpdate(801L)).thenReturn(order);
        when(billMapper.selectByIdForUpdate(901L)).thenReturn(bill1);
        when(billMapper.selectByIdForUpdate(902L)).thenReturn(bill2);
        when(billMapper.selectByOrderIdForUpdate(801L)).thenReturn(List.of(bill1, bill2));
        when(txMapper.selectByOutTradeNo("PAY-MISMATCH")).thenReturn(txMismatch);
        when(txMapper.selectByOutTradeNoForUpdate("PAY-MISMATCH")).thenReturn(txMismatch);
        when(studentMapper.selectOne(any())).thenReturn(null);

        // 1) Mismatch amount (unpaid / partial spoof) must NOT settle or emit TuitionOrderPaidEvent
        settlementService.confirmPaymentSucceeded(
                "PAY-MISMATCH", "GW-BAD", new BigDecimal("1500.00"),
                LocalDateTime.now(FIXED_CLOCK), true, "{}", "MATCHED");
        verify(ledgerMapper, never()).insert(any());
        verify(eventPublisher, never()).publishEvent(any(TuitionOrderPaidEvent.class));

        // 2) Valid Phase 1 payment (1599.00 = 1500 tuition + 99 insurance) -> schoolNet excludes 99.00
        BizPaymentTransaction tx1 = new BizPaymentTransaction();
        tx1.setId(701L);
        tx1.setOutTradeNo("PAY-PHASE1");
        tx1.setOrderId(801L);
        tx1.setBillId(901L);
        tx1.setAmount(new BigDecimal("1599.00"));
        tx1.setStatus("WAIT_BUYER_PAY");
        when(txMapper.selectByOutTradeNo("PAY-PHASE1")).thenReturn(tx1);
        when(txMapper.selectByOutTradeNoForUpdate("PAY-PHASE1")).thenReturn(tx1);

        List<BizSchoolLedger> ledgers = new ArrayList<>();
        when(ledgerMapper.insert(any(BizSchoolLedger.class))).thenAnswer(inv -> {
            ledgers.add(inv.getArgument(0));
            return 1;
        });

        settlementService.confirmPaymentSucceeded(
                "PAY-PHASE1", "GW-1", new BigDecimal("1599.00"),
                LocalDateTime.now(FIXED_CLOCK), true, "{}", "MATCHED");

        // 3) Valid Phase 2 payment (1500.00 tuition only) -> schoolNet based on 1500.00
        BizPaymentTransaction tx2 = new BizPaymentTransaction();
        tx2.setId(702L);
        tx2.setOutTradeNo("PAY-PHASE2");
        tx2.setOrderId(801L);
        tx2.setBillId(902L);
        tx2.setAmount(new BigDecimal("1500.00"));
        tx2.setStatus("WAIT_BUYER_PAY");
        when(txMapper.selectByOutTradeNo("PAY-PHASE2")).thenReturn(tx2);
        when(txMapper.selectByOutTradeNoForUpdate("PAY-PHASE2")).thenReturn(tx2);

        settlementService.confirmPaymentSucceeded(
                "PAY-PHASE2", "GW-2", new BigDecimal("1500.00"),
                LocalDateTime.now(FIXED_CLOCK), true, "{}", "MATCHED");

        assertThat(ledgers).hasSize(2);
        // Phase 1: 1599 - 99 = 1500 gross; 6% fee = 90; net = 1410.00
        assertThat(ledgers.get(0).getGrossAmount()).isEqualByComparingTo("1500.00");
        assertThat(ledgers.get(0).getPlatformFeeAmount()).isEqualByComparingTo("90.00");
        assertThat(ledgers.get(0).getSchoolNetAmount()).isEqualByComparingTo("1410.00");
        // Phase 2: 1500 gross; 6% fee = 90; net = 1410.00
        assertThat(ledgers.get(1).getGrossAmount()).isEqualByComparingTo("1500.00");
        assertThat(ledgers.get(1).getSchoolNetAmount()).isEqualByComparingTo("1410.00");
        BigDecimal totalSchoolNet = ledgers.stream()
                .map(BizSchoolLedger::getSchoolNetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(totalSchoolNet).isEqualByComparingTo("2820.00");
    }

    @Test
    void failedExamEventIsIdempotentAndRetroactivePurchaseBlockedOnPassedFailedRejected() {
        BizInsurancePolicyMapper policyMapper = mock(BizInsurancePolicyMapper.class);
        BizInsuranceClaimMapper claimMapper = mock(BizInsuranceClaimMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        BizExamRegistrationMapper examRegMapper = mock(BizExamRegistrationMapper.class);
        AlertNotificationService alertService = mock(AlertNotificationService.class);

        InsuranceService insuranceService = new InsuranceService(
                policyMapper, claimMapper, new LocalMockInsuranceGateway(FIXED_CLOCK),
                studentMapper, mock(SysUserMapper.class), examRegMapper,
                mock(BizTuitionOrderMapper.class), mock(BizTrainingPackageMapper.class),
                mock(SysMediaFileMapper.class), mock(MediaStorageService.class),
                alertService, FIXED_CLOCK);

        SysStudent student = new SysStudent();
        student.setId(10L);
        student.setUserId(1001L);
        when(studentMapper.selectById(10L)).thenReturn(student);
        when(studentMapper.selectOne(any())).thenReturn(student);

        BizInsurancePolicy activePolicy = new BizInsurancePolicy();
        activePolicy.setId(11L);
        activePolicy.setPolicyNo("POL-ACTIVE-11");
        activePolicy.setStudentId(10L);
        activePolicy.setStudentUserId(1001L);
        activePolicy.setSubject("SUBJECT2");
        activePolicy.setCoverageCents(50000);
        activePolicy.setStatus("ACTIVE");
        activePolicy.setExpiresAt(LocalDateTime.now(FIXED_CLOCK).plusDays(90));
        when(policyMapper.selectList(any())).thenReturn(List.of(activePolicy));

        // Stateful claim store to simulate duplicate ExamResultRecordedEvent(FAILED) delivery
        List<BizInsuranceClaim> storedClaims = new ArrayList<>();
        when(claimMapper.selectOne(any())).thenAnswer(inv -> storedClaims.isEmpty() ? null : storedClaims.get(0));
        when(claimMapper.insert(any(BizInsuranceClaim.class))).thenAnswer(inv -> {
            BizInsuranceClaim c = inv.getArgument(0);
            c.setId((long) (storedClaims.size() + 1));
            storedClaims.add(c);
            return 1;
        });

        InsuranceExamEventListener listener = new InsuranceExamEventListener(
                mock(PassRatePredictionService.class), insuranceService);
        ExamResultRecordedEvent failedEvent = new ExamResultRecordedEvent(
                501L, 5L, 10L, "SUBJECT2", "FAILED", 70, LocalDate.of(2027, 1, 2));

        listener.onExamResultRecorded(failedEvent);
        listener.onExamResultRecorded(failedEvent);

        assertThat(storedClaims).hasSize(1);
        verify(claimMapper, times(1)).insert(any(BizInsuranceClaim.class));
        verify(alertService, times(1)).emitSystemAlert(any());

        // Retroactive insurance purchase blocked for PASSED, FAILED, REJECTED, and paymentConfirmed=false
        SecurityUser stuActor = new SecurityUser(1001L, "stu1001", "", Roles.STUDENT, 5L, true);
        for (String terminalStatus : List.of("PASSED", "FAILED", "REJECTED")) {
            BizExamRegistration reg = new BizExamRegistration();
            reg.setId(600L);
            reg.setStudentId(10L);
            reg.setExamSubject("SUBJECT2");
            reg.setStatus(terminalStatus);
            when(examRegMapper.selectById(600L)).thenReturn(reg);

            InsurancePolicyCreateRequest req = new InsurancePolicyCreateRequest();
            req.setExamRegId(600L);
            req.setSubject("SUBJECT2");
            req.setAgreedToTerms(true);
            req.setPaymentConfirmed(true);
            assertThatThrownBy(() -> insuranceService.purchasePolicy(stuActor, req))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不允许追溯补购");
        }

        // Unpaid policy request rejected
        InsurancePolicyCreateRequest unpaidReq = new InsurancePolicyCreateRequest();
        unpaidReq.setSubject("SUBJECT2");
        unpaidReq.setAgreedToTerms(true);
        unpaidReq.setPaymentConfirmed(false);
        assertThatThrownBy(() -> insuranceService.purchasePolicy(stuActor, unpaidReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("支付确认");
        verify(policyMapper, never()).insert(any());
    }

    // =========================================================================
    // 4. FEAT-04: PIPL Compliance Probes
    // =========================================================================

    @Test
    void consentGateEnforces200Plus40301OnAuthenticatedWritesOnlyAndMediaZipBlockedWhileExportMasked() throws Exception {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        ConsentService consentService = mock(ConsentService.class);
        when(consentService.hasPendingMajorConsent(77L)).thenReturn(true);

        ComplianceProperties props = new ComplianceProperties();
        props.setEnforceConsentGate(true);
        ConsentGateInterceptor interceptor = new ConsentGateInterceptor(consentService, props, om);

        // Guest / anonymous POSTs allowed
        SecurityContextHolder.clearContext();
        for (String guestPath : List.of("/api/appointments", "/api/chat/guest/session", "/api/auth/login")) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", guestPath);
            req.setContextPath("/api");
            assertThat(interceptor.preHandle(req, new MockHttpServletResponse(), new Object())).isTrue();
        }

        // Authenticated unconsented PUT/PATCH/DELETE/POST on protected endpoints -> 200 + 40301
        SecurityUser su = new SecurityUser(77L, "stu77", "", Roles.STUDENT, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(su, null, su.getAuthorities()));

        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            MockHttpServletRequest req = new MockHttpServletRequest(method, "/api/enrollments/1");
            req.setContextPath("/api");
            MockHttpServletResponse res = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(req, res, new Object())).isFalse();
            assertThat(res.getStatus()).isEqualTo(200);
            JsonNode body = om.readTree(res.getContentAsString());
            assertThat(body.path("code").asInt()).isEqualTo(40301);
        }

        // MediaFileValidator strictly rejects ZIP upload even for ADMIN
        MediaFileValidator validator = new MediaFileValidator();
        byte[] zipHeader = new byte[]{'P', 'K', 0x03, 0x04, 0x14, 0x00, 0x00, 0x00};
        for (String scope : List.of("AVATAR", "CHAT_MEDIA", "QUALIFICATION_DOC")) {
            assertThatThrownBy(() -> validator.validate(scope, zipHeader, "archive.zip", "ADMIN", false, null))
                    .isInstanceOf(BusinessException.class);
        }

        // DataExportService ZIP excludes password / idCardCipher / idCardHash / tokenVersion / raw PII
        Map<String, byte[]> objectStore = new ConcurrentHashMap<>();
        ObjectStorageService storage = new ObjectStorageService() {
            @Override public String providerName() { return PROVIDER_LOCAL; }
            @Override public void putObject(String k, byte[] c, String t) { objectStore.put(k, c); }
            @Override public StoredObjectData getObject(String k) {
                byte[] b = objectStore.get(k);
                return b == null ? null : new StoredObjectData(b, "application/zip", b.length);
            }
            @Override public void deleteObject(String k) { objectStore.remove(k); }
            @Override public boolean exists(String k) { return objectStore.containsKey(k); }
        };
        SysMediaFileMapper mediaMapper = mock(SysMediaFileMapper.class);
        AtomicLong seq = new AtomicLong(10L);
        Map<Long, SysMediaFile> mediaDb = new ConcurrentHashMap<>();
        when(mediaMapper.insert(any(SysMediaFile.class))).thenAnswer(inv -> {
            SysMediaFile f = inv.getArgument(0);
            f.setId(seq.incrementAndGet());
            mediaDb.put(f.getId(), f);
            return 1;
        });
        StorageProperties sProps = new StorageProperties();
        sProps.setUrlSigningSecret("0123456789abcdef0123456789abcdef0123456789abcdef");
        MediaStorageService mediaStorage = new MediaStorageService(
                sProps, storage, validator,
                new MediaUrlSigner(sProps.getUrlSigningSecret(), 900L, 7200L, FIXED_CLOCK),
                mediaMapper, null, null, null, FIXED_CLOCK);

        BizDataExportTaskMapper exportTaskMapper = mock(BizDataExportTaskMapper.class);
        when(exportTaskMapper.insert(any(BizDataExportTask.class))).thenAnswer(inv -> {
            inv.<BizDataExportTask>getArgument(0).setId(99L);
            return 1;
        });
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUser user = new SysUser();
        user.setId(77L);
        user.setUsername("stu77");
        user.setPassword("$2a$10$DO_NOT_EXPORT_PASSWORD_HASH");
        user.setPhone("13987654321");
        user.setEmail("stu77@example.com");
        user.setRoleCode(Roles.STUDENT);
        user.setTokenVersion(9);
        when(userMapper.selectById(77L)).thenReturn(user);

        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysStudent st = new SysStudent();
        st.setId(770L);
        st.setUserId(77L);
        st.setIdCardNo("420102199901018888");
        st.setIdCardCipher("ENC:v1:DO_NOT_EXPORT_CIPHER");
        st.setIdCardHash("DO_NOT_EXPORT_BLIND_HASH");
        st.setIdCardMasked("4201**********8888");
        when(studentMapper.selectOne(any())).thenReturn(st);

        DataExportService exportService = new DataExportService(
                exportTaskMapper, userMapper, studentMapper,
                mock(SysCoachMapper.class), mock(SysSchoolMapper.class),
                mock(BizEnrollmentMapper.class), mock(BizTuitionOrderMapper.class),
                mock(BizAppointmentMapper.class), mock(BizTrainingMapper.class),
                mock(BizMockExamMapper.class),
                new ConsentService(new LegalDocumentService(mock(SysLegalDocumentMapper.class), FIXED_CLOCK),
                        mock(SysUserConsentLogMapper.class), props, FIXED_CLOCK),
                mediaStorage, props, om, FIXED_CLOCK);

        var vo = exportService.exportMyData(77L);
        byte[] zipBytes = objectStore.get(mediaDb.get(vo.mediaFileId()).getObjectKey());
        StringBuilder allJson = new StringBuilder();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                allJson.append(new String(zis.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            }
        }
        assertThat(allJson.toString())
                .doesNotContain("password")
                .doesNotContain("DO_NOT_EXPORT_PASSWORD_HASH")
                .doesNotContain("idCardCipher")
                .doesNotContain("DO_NOT_EXPORT_CIPHER")
                .doesNotContain("idCardHash")
                .doesNotContain("DO_NOT_EXPORT_BLIND_HASH")
                .doesNotContain("tokenVersion")
                .doesNotContain("420102199901018888")
                .doesNotContain("13987654321");
    }

    @Test
    void deletionBlocksObligationsCancelsCooldownAndSchedulerDoubleRunIsIdempotentPreservingFinancialRows() {
        BizAccountDeletionRequestMapper reqMapper = mock(BizAccountDeletionRequestMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizTuitionBillMapper billMapper = mock(BizTuitionBillMapper.class);
        BizRefundRequestMapper refundMapper = mock(BizRefundRequestMapper.class);
        BizSchoolLedgerMapper ledgerMapper = mock(BizSchoolLedgerMapper.class);
        BizInsuranceClaimMapper claimMapper = mock(BizInsuranceClaimMapper.class);
        BizChatMessageMapper chatMsgMapper = mock(BizChatMessageMapper.class);
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        ChatSessionEvictor chatSessionEvictor = mock(ChatSessionEvictor.class);
        SmsOtpService smsOtpService = mock(SmsOtpService.class);

        AccountDeletionService service = new AccountDeletionService(
                reqMapper, userMapper, studentMapper, coachMapper, schoolMapper, enrollmentMapper,
                orderMapper, billMapper, refundMapper, ledgerMapper, claimMapper, chatMsgMapper,
                smsOtpService, null, new SecurityStateStore(), refreshTokenService, chatSessionEvictor,
                new BCryptPasswordEncoder(), new ComplianceProperties(), FIXED_CLOCK);

        // Stateful user + financial order + deletion requests
        SysUser stuUser = new SysUser();
        stuUser.setId(55L);
        stuUser.setUsername("stu55");
        stuUser.setNickname("王小明");
        stuUser.setPhone("13800005555");
        stuUser.setEmail("stu55@example.com");
        stuUser.setRoleCode(Roles.STUDENT);
        stuUser.setTokenVersion(3);
        stuUser.setStatus(1);

        SysUser adminUser = new SysUser();
        adminUser.setId(1L);
        adminUser.setRoleCode(Roles.ADMIN);
        adminUser.setPhone("13800000001");
        adminUser.setStatus(1);

        when(userMapper.selectById(1L)).thenReturn(adminUser);
        when(userMapper.selectById(55L)).thenReturn(stuUser);

        AccountDeletionRequest delReq = new AccountDeletionRequest();
        delReq.setChannel("SMS_OTP");
        delReq.setCode("123456");

        // Block ADMIN
        assertThatThrownBy(() -> service.requestDeletion(1L, delReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("管理员");

        // Block unpaid bill
        when(billMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(55L, delReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未支付");

        // Block active claim
        when(billMapper.selectCount(any())).thenReturn(0L);
        when(refundMapper.selectCount(any())).thenReturn(0L);
        when(claimMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.requestDeletion(55L, delReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("理赔");

        // Clear obligations -> submit cooldown -> cancel works
        when(claimMapper.selectCount(any())).thenReturn(0L);
        when(reqMapper.selectOne(any())).thenReturn(null);
        AtomicReference<BizAccountDeletionRequest> savedReq = new AtomicReference<>();
        when(reqMapper.insert(any(BizAccountDeletionRequest.class))).thenAnswer(inv -> {
            BizAccountDeletionRequest r = inv.getArgument(0);
            r.setId(901L);
            savedReq.set(r);
            return 1;
        });
        AccountDeletionStatusVO pending = service.requestDeletion(55L, delReq);
        assertThat(pending.status()).isEqualTo(AccountDeletionService.STATUS_PENDING_COOLDOWN);

        when(reqMapper.selectOne(any())).thenReturn(savedReq.get());
        AccountDeletionStatusVO cancelled = service.cancelDeletion(55L);
        assertThat(cancelled.status()).isEqualTo(AccountDeletionService.STATUS_CANCELLED);
        assertThat(cancelled.canCancel()).isFalse();

        // Due deletion request with stateful DB simulation
        BizAccountDeletionRequest due = new BizAccountDeletionRequest();
        due.setId(902L);
        due.setUserId(55L);
        due.setStatus(AccountDeletionService.STATUS_PENDING_COOLDOWN);
        due.setCooldownUntil(LocalDateTime.now(FIXED_CLOCK).minusMinutes(1));

        BizTuitionOrder financialOrder = new BizTuitionOrder();
        financialOrder.setId(888L);
        financialOrder.setOrderNo("ORD-KEEP-888");
        financialOrder.setTotalAmount(new BigDecimal("3280.00"));
        financialOrder.setPaidAmount(new BigDecimal("3280.00"));
        financialOrder.setApplicantName("王小明");
        financialOrder.setPhone("13800005555");
        financialOrder.setEmail("stu55@example.com");

        SysStudent st = new SysStudent();
        st.setId(505L);
        st.setUserId(55L);
        st.setIdCardNo("4201**********5555");
        st.setIdCardCipher("ENC:v1:cipher");
        st.setIdCardHash("hash55");
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(orderMapper.selectList(any())).thenReturn(List.of(financialOrder));

        when(reqMapper.selectById(902L)).thenReturn(due);
        when(reqMapper.selectList(any())).thenAnswer(inv ->
                AccountDeletionService.STATUS_PENDING_COOLDOWN.equals(due.getStatus()) ? List.of(due) : List.of());

        AtomicInteger tokenVersionHolder = new AtomicInteger(stuUser.getTokenVersion());
        when(userMapper.update(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            LambdaUpdateWrapper<SysUser> wrapper = inv.getArgument(1);
            String setSql = wrapper.getSqlSet();
            assertThat(setSql).contains("token_version");
            assertThat(wrapper.getParamNameValuePairs().values())
                    .contains("deleted_user_55", "已注销用户#55", 0, 4);
            stuUser.setUsername("deleted_user_55");
            stuUser.setPhone(null);
            stuUser.setEmail(null);
            stuUser.setStatus(0);
            stuUser.setTokenVersion(tokenVersionHolder.incrementAndGet());
            return 1;
        });

        when(orderMapper.update(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            LambdaUpdateWrapper<BizTuitionOrder> wrapper = inv.getArgument(1);
            assertThat(wrapper.getSqlSet()).doesNotContain("total_amount").doesNotContain("paid_amount");
            financialOrder.setApplicantName("已注销用户");
            financialOrder.setPhone(null);
            financialOrder.setEmail(null);
            return 1;
        });

        AccountDeletionScheduler scheduler = new AccountDeletionScheduler(reqMapper, service, FIXED_CLOCK);
        // Run 1 executes anonymization & bumps tokenVersion 3 -> 4
        assertThat(scheduler.processDueDeletions()).isEqualTo(1);
        assertThat(due.getStatus()).isEqualTo(AccountDeletionService.STATUS_COMPLETED);
        assertThat(stuUser.getTokenVersion()).isEqualTo(4);
        assertThat(stuUser.getUsername()).isEqualTo("deleted_user_55");
        assertThat(stuUser.getPhone()).isNull();
        // Financial order amounts & orderNo strictly preserved while PII wiped
        assertThat(financialOrder.getOrderNo()).isEqualTo("ORD-KEEP-888");
        assertThat(financialOrder.getTotalAmount()).isEqualByComparingTo("3280.00");
        assertThat(financialOrder.getPaidAmount()).isEqualByComparingTo("3280.00");
        assertThat(financialOrder.getApplicantName()).isEqualTo("已注销用户");
        assertThat(financialOrder.getPhone()).isNull();

        // Run 2 is strictly idempotent: 0 processed, tokenVersion stays 4, revokeAllForUser called once
        assertThat(scheduler.processDueDeletions()).isZero();
        assertThat(service.anonymizeUserAccount(due)).isFalse();
        assertThat(stuUser.getTokenVersion()).isEqualTo(4);
        verify(refreshTokenService, times(1)).revokeAllForUser(55L);
        verify(chatSessionEvictor, times(1)).evictIdentity("USER:55", "账号已注销");
    }

    // =========================================================================
    // 5. OPT-04 / OPT-07: Dual Redis & Sandbox Seeder Probes
    // =========================================================================

    @Test
    void blankRedisStateHostAndBlankObjectStorageProviderFallBackSafely() {
        new ApplicationContextRunner()
                .withUserConfiguration(PrimaryRedisBeanConfig.class, DualRedisConfiguration.class)
                .withPropertyValues("spring.data.redis.state.host=   ", "REDIS_STATE_HOST=   ")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(StringRedisTemplate.class);
                    StateRedisTemplateProvider provider = ctx.getBean(StateRedisTemplateProvider.class);
                    assertThat(provider.isDedicated()).isFalse();
                    assertThat(provider.stateTemplate()).isSameAs(ctx.getBean(StringRedisTemplate.class));
                });

        new ApplicationContextRunner()
                .withUserConfiguration(StoragePropsEnableConfig.class, ObjectStorageConfiguration.class)
                .withPropertyValues("OBJECT_STORAGE_PROVIDER=   ", "APP_STORAGE_PROVIDER=", "app.storage.provider=")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(ObjectStorageService.class);
                    assertThat(ctx.getBean(ObjectStorageService.class)).isInstanceOf(LocalDiskObjectStorageService.class);
                });
    }

    @Test
    void sandboxDemoPackageSeederIsStrictlyIdempotentOnDoubleRun() {
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        BizAgreementTemplateMapper templateMapper = mock(BizAgreementTemplateMapper.class);
        BizAiEvalRunMapper evalRunMapper = mock(BizAiEvalRunMapper.class);
        BizAiEvalCaseResultMapper evalCaseMapper = mock(BizAiEvalCaseResultMapper.class);
        SysAuditLogMapper auditLogMapper = mock(SysAuditLogMapper.class);

        SysSchool s1 = new SysSchool();
        s1.setId(1L);
        s1.setStatus(1);
        SysSchool s2 = new SysSchool();
        s2.setId(2L);
        s2.setStatus(1);
        when(schoolMapper.selectList(any())).thenReturn(List.of(s1, s2));

        // Stateful in-memory counters simulating real DB persistence across double-run
        AtomicInteger school1Packages = new AtomicInteger(0);
        AtomicInteger school2Packages = new AtomicInteger(0);
        AtomicInteger templateCount = new AtomicInteger(0);
        AtomicInteger evalRunCount = new AtomicInteger(0);
        AtomicInteger evalCaseCount = new AtomicInteger(0);
        AtomicInteger auditLogCount = new AtomicInteger(0);

        // Alternating selectCount per school (school 1, then school 2) on each run
        AtomicInteger pkgQueryTurn = new AtomicInteger(0);
        when(packageMapper.selectCount(any())).thenAnswer(inv -> {
            int turn = pkgQueryTurn.getAndIncrement() % 2;
            return (long) (turn == 0 ? school1Packages.get() : school2Packages.get());
        });
        when(packageMapper.insert(any(BizTrainingPackage.class))).thenAnswer(inv -> {
            BizTrainingPackage p = inv.getArgument(0);
            if (Long.valueOf(1L).equals(p.getSchoolId())) {
                school1Packages.incrementAndGet();
            } else if (Long.valueOf(2L).equals(p.getSchoolId())) {
                school2Packages.incrementAndGet();
            }
            return 1;
        });

        when(templateMapper.selectCount(any())).thenAnswer(inv -> (long) templateCount.get());
        when(templateMapper.insert(any(BizAgreementTemplate.class))).thenAnswer(inv -> {
            templateCount.incrementAndGet();
            return 1;
        });

        when(evalRunMapper.selectCount(any())).thenAnswer(inv -> (long) evalRunCount.get());
        when(evalRunMapper.insert(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            BizAiEvalRun r = inv.getArgument(0);
            r.setId((long) evalRunCount.incrementAndGet());
            return 1;
        });

        when(evalCaseMapper.insert(any(BizAiEvalCaseResult.class))).thenAnswer(inv -> {
            evalCaseCount.incrementAndGet();
            return 1;
        });

        when(auditLogMapper.selectCount(any())).thenAnswer(inv -> (long) auditLogCount.get());
        when(auditLogMapper.insert(any(SysAuditLog.class))).thenAnswer(inv -> {
            auditLogCount.incrementAndGet();
            return 1;
        });

        SandboxDemoPackageSeeder seeder = new SandboxDemoPackageSeeder(
                schoolMapper, packageMapper, templateMapper,
                evalRunMapper, evalCaseMapper, auditLogMapper, new ObjectMapper());

        DemoSeedResultVO firstRun = seeder.seedForExistingSchools(true, 1L);
        assertThat(firstRun.getSchoolsSeeded()).isEqualTo(2);
        assertThat(firstRun.getPackagesCreated()).isEqualTo(4);
        assertThat(firstRun.getTemplatesCreated()).isEqualTo(1);
        assertThat(firstRun.getEvalRunsCreated()).isEqualTo(1);
        assertThat(firstRun.getAuditLogsCreated()).isEqualTo(5);

        DemoSeedResultVO secondRun = seeder.seedForExistingSchools(true, 1L);
        assertThat(secondRun.getSchoolsSeeded()).isZero();
        assertThat(secondRun.getPackagesCreated()).isZero();
        assertThat(secondRun.getTemplatesCreated()).isZero();
        assertThat(secondRun.getEvalRunsCreated()).isZero();
        assertThat(secondRun.getAuditLogsCreated()).isZero();

        assertThat(school1Packages.get()).isEqualTo(2);
        assertThat(school2Packages.get()).isEqualTo(2);
        assertThat(templateCount.get()).isEqualTo(1);
        assertThat(evalRunCount.get()).isEqualTo(1);
        assertThat(evalCaseCount.get()).isEqualTo(4);
        assertThat(auditLogCount.get()).isEqualTo(5);
    }

    // =========================================================================
    // 6. Post-fix Challenger Probes: Full @SpringBootTest, Atomic OTP Lua, Cross-Tenant ocrTaskId
    // =========================================================================

    @Test
    void fullSpringBootApplicationBootsWithAllNewDomainMappersAndSmsPropertiesSync() {
        assertThat(applicationContext).isNotNull();

        // @MapperScan across all 4 new vertical domain packages
        assertThat(applicationContext.getBean(SysSmsSendLogMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizOcrTaskLogMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizPassRateSnapshotMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizInsurancePolicyMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizInsuranceClaimMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(SysLegalDocumentMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(SysUserConsentLogMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizAccountDeletionRequestMapper.class)).isNotNull();
        assertThat(applicationContext.getBean(BizDataExportTaskMapper.class)).isNotNull();

        // Domain services & compliance gate wired cleanly
        assertThat(applicationContext.getBean(OcrService.class)).isNotNull();
        assertThat(applicationContext.getBean(PassRatePredictionService.class)).isNotNull();
        assertThat(applicationContext.getBean(InsuranceService.class)).isNotNull();
        assertThat(applicationContext.getBean(ConsentGateInterceptor.class)).isNotNull();
        assertThat(applicationContext.getBean(StateRedisTemplateProvider.class)).isNotNull();

        // AliyunSmsVerificationChannel synchronized with app.sms.aliyun.* SmsProperties
        assertThat(springAliyunSmsChannel.isReady()).isTrue();
        assertThat(springSmsOtpService.isRealProviderReady()).isTrue();
        assertThat(springSmsOtpService.resolveActiveChannel()).isSameAs(springAliyunSmsChannel);
    }

    @Test
    @SuppressWarnings("unchecked")
    void smsOtpAtomicConcurrentVerificationAllowsExactlyOneWinnerAndUsesRedisLuaScript() throws Exception {
        // 1. Concurrent 16-thread race on in-memory atomic compareAndConsume -> exactly 1 winner
        SmsProperties props = new SmsProperties();
        props.setPhoneCooldownSeconds(1);
        SecurityStateStore stateStore = new SecurityStateStore();
        DevLogVerificationChannel devLog = spy(new DevLogVerificationChannel());
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLog).sendWithResult(any());

        SmsOtpService otpService = new SmsOtpService(
                props, stateStore, new SvgCaptchaService(stateStore, 180),
                null, null, devLog, null, FIXED_CLOCK);

        String phone = "13800009999";
        otpService.issueAndSendOtpAfterCaptcha("LOGIN", phone, "198.51.100.9");
        String validOtp = capturedOtp.get();

        int threads = 16;
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    readyLatch.countDown();
                    assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        otpService.verifyAndConsumeOtp("LOGIN", phone, validOtp);
                        return true;
                    } catch (BusinessException ex) {
                        return false;
                    }
                }));
            }
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();

            int successCount = 0;
            for (Future<Boolean> f : futures) {
                if (Boolean.TRUE.equals(f.get(5, TimeUnit.SECONDS))) {
                    successCount++;
                }
            }
            assertThat(successCount)
                    .as("Concurrent valid OTP verification must allow strictly 1 atomic winner")
                    .isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        // 2. Redis mode executes atomic Lua DefaultRedisScript (1L=CONSUMED, 0L=MISMATCH, -1L=MISSING)
        StringRedisTemplate mockRedis = mock(StringRedisTemplate.class);
        org.springframework.data.redis.core.ValueOperations<String, String> valueOps =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(mockRedis.opsForValue()).thenReturn(valueOps);
        SecurityStateStore redisStore = new SecurityStateStore(mockRedis);
        SmsOtpService redisOtpService = new SmsOtpService(
                props, redisStore, new SvgCaptchaService(redisStore, 180),
                null, null, devLog, null, FIXED_CLOCK);

        String expectedHash = RefreshTokenService.sha256Hex("654321");
        when(mockRedis.execute(any(DefaultRedisScript.class), any(List.class), any()))
                .thenReturn(1L, -1L);

        redisOtpService.verifyAndConsumeOtp("LOGIN", "13800008888", "654321");
        assertThatThrownBy(() -> redisOtpService.verifyAndConsumeOtp("LOGIN", "13800008888", "654321"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");

        verify(mockRedis, times(2)).execute(
                any(DefaultRedisScript.class),
                org.mockito.ArgumentMatchers.eq(List.of(
                        SmsOtpService.otpKey("LOGIN", SmsOtpService.phoneHash("13800008888")))),
                org.mockito.ArgumentMatchers.eq(expectedHash));
    }

    @Test
    void ocrSubmissionBlocksCrossTenantOcrTaskIdWrongDocTypeAndAlreadyBoundMedia() {
        BizOcrTaskLogMapper taskLogMapper = mock(BizOcrTaskLogMapper.class);
        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);
        ObjectStorageService storage = mock(ObjectStorageService.class);
        OcrProperties props = new OcrProperties();
        ObjectMapper om = new ObjectMapper();
        MediaUrlSigner signer = new MediaUrlSigner("0123456789abcdef0123456789abcdef0123456789abcdef", 900L, 7200L, FIXED_CLOCK);

        OcrService ocrService = new OcrService(
                props,
                new AliyunOcrAdapter(props, om),
                new BaiduOcrAdapter(props, om),
                new LocalMockOcrAdapter(),
                taskLogMapper,
                mediaFileMapper,
                storage,
                new MediaFileValidator(),
                signer,
                null,
                null,
                mock(SysSchoolMapper.class),
                mock(SysCoachMapper.class),
                mock(SysUserMapper.class),
                mock(BizEnrollmentMapper.class),
                om,
                FIXED_CLOCK);

        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        EnrollmentController enrollmentController = new EnrollmentController(
                enrollmentMapper, PiiCryptoService.noKeyFallback(), ocrService);

        // User 101 owns OCR task 801 (media 51); School user 202 owns media 52 and OCR task 802 (BUSINESS_LICENSE)
        BizOcrTaskLog foreignTask = new BizOcrTaskLog();
        foreignTask.setId(801L);
        foreignTask.setUserId(101L);
        foreignTask.setDocType("ID_CARD_FRONT");
        foreignTask.setMediaFileId(51L);
        when(taskLogMapper.selectById(801L)).thenReturn(foreignTask);

        BizOcrTaskLog wrongDocTask = new BizOcrTaskLog();
        wrongDocTask.setId(802L);
        wrongDocTask.setUserId(202L);
        wrongDocTask.setDocType("BUSINESS_LICENSE");
        wrongDocTask.setMediaFileId(52L);
        when(taskLogMapper.selectById(802L)).thenReturn(wrongDocTask);

        BizOcrTaskLog anonTask = new BizOcrTaskLog();
        anonTask.setId(803L);
        anonTask.setUserId(null);
        anonTask.setDocType("BUSINESS_LICENSE");
        anonTask.setMediaFileId(99L);
        when(taskLogMapper.selectById(803L)).thenReturn(anonTask);

        SecurityUser schoolActor = new SecurityUser(202L, "sch202", "", Roles.SCHOOL, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolActor, null, schoolActor.getAuthorities()));

        // A. Cross-tenant ocrTaskId on EnrollmentController.create -> 403 before enrollment insert
        EnrollmentController.EnrollBody crossTaskBody = new EnrollmentController.EnrollBody();
        crossTaskBody.setApplicantName("张三");
        crossTaskBody.setPhone("13800001111");
        crossTaskBody.setIdCardFileId(52L);
        crossTaskBody.setOcrTaskId(801L);
        assertThatThrownBy(() -> enrollmentController.create(crossTaskBody))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
        verify(enrollmentMapper, never()).insert(any());

        // B. Mismatched docType ocrTaskId on EnrollmentController.create -> 400 before enrollment insert
        EnrollmentController.EnrollBody wrongDocBody = new EnrollmentController.EnrollBody();
        wrongDocBody.setApplicantName("张三");
        wrongDocBody.setPhone("13800001111");
        wrongDocBody.setIdCardFileId(52L);
        wrongDocBody.setOcrTaskId(802L);
        assertThatThrownBy(() -> enrollmentController.create(wrongDocBody))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400))
                .hasMessageContaining("证件类型");
        verify(enrollmentMapper, never()).insert(any());

        // C. Anonymous onboarding (AuthService.registerSchool / registerCoach) claiming foreign or file-mismatched ocrTaskId -> 403
        SysUserMapper authUserMapper = mock(SysUserMapper.class);
        SysSchoolMapper authSchoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper authCoachMapper = mock(SysCoachMapper.class);
        when(authUserMapper.selectCount(any())).thenReturn(0L);

        AuthService authService = new AuthService(
                authUserMapper, authSchoolMapper, mock(SysStudentMapper.class),
                authCoachMapper, mock(BizReviewMapper.class),
                new BCryptPasswordEncoder(),
                new com.jiakao.ydt.security.JwtUtils("0123456789abcdef0123456789abcdef0123456789abcdef", 120));
        ReflectionTestUtils.setField(authService, "ocrService", ocrService);
        ReflectionTestUtils.setField(authService, "mediaStorageService", mock(MediaStorageService.class));

        RegisterSchoolRequest schoolReqForeign = new RegisterSchoolRequest();
        schoolReqForeign.setCity("武汉");
        schoolReqForeign.setName("测试驾校");
        schoolReqForeign.setShortName("测试");
        schoolReqForeign.setLicenseNo("91420100MA4K998877");
        schoolReqForeign.setUsername("sch_cross_1");
        schoolReqForeign.setPassword("Pass1234");
        schoolReqForeign.setLicenseAttachmentFileId(52L);
        schoolReqForeign.setLicenseAttachmentBindToken("tok-52");
        schoolReqForeign.setOcrTaskId(802L); // BUSINESS_LICENSE owned by authenticated user 202 -> must reject 403
        assertThatThrownBy(() -> authService.registerSchool(schoolReqForeign))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        RegisterSchoolRequest schoolReqMismatchFile = new RegisterSchoolRequest();
        schoolReqMismatchFile.setCity("武汉");
        schoolReqMismatchFile.setName("测试驾校");
        schoolReqMismatchFile.setShortName("测试");
        schoolReqMismatchFile.setLicenseNo("91420100MA4K998877");
        schoolReqMismatchFile.setUsername("sch_cross_2");
        schoolReqMismatchFile.setPassword("Pass1234");
        schoolReqMismatchFile.setLicenseAttachmentFileId(11L);
        schoolReqMismatchFile.setLicenseAttachmentBindToken("tok-11");
        schoolReqMismatchFile.setOcrTaskId(803L); // media 99 != 11
        assertThatThrownBy(() -> authService.registerSchool(schoolReqMismatchFile))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        SysSchool activeSchool = new SysSchool();
        activeSchool.setId(5L);
        activeSchool.setStatus(1);
        when(authSchoolMapper.selectById(5L)).thenReturn(activeSchool);
        RegisterCoachRequest coachReqWrongDoc = new RegisterCoachRequest();
        coachReqWrongDoc.setSchoolId(5L);
        coachReqWrongDoc.setUsername("coach_cross_1");
        coachReqWrongDoc.setPassword("Pass1234");
        coachReqWrongDoc.setLicenseNo("JZ-4201-001");
        coachReqWrongDoc.setLicenseAttachmentFileId(11L);
        coachReqWrongDoc.setLicenseAttachmentBindToken("tok-11");
        coachReqWrongDoc.setOcrTaskId(803L); // BUSINESS_LICENSE instead of COACH_LICENSE
        assertThatThrownBy(() -> authService.registerCoach(coachReqWrongDoc))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
        verify(authUserMapper, never()).insert(any());

        // D. bindSingleEnrollmentDoc CAS check rejects already-bound & CAS-lost media files
        SysMediaFile casLostPending = new SysMediaFile();
        casLostPending.setId(55L);
        casLostPending.setUploaderUserId(202L);
        casLostPending.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        casLostPending.setBindStatus(MediaStorageService.BIND_PENDING);
        casLostPending.setDeleted(0);
        when(mediaFileMapper.selectById(55L)).thenReturn(casLostPending);
        when(mediaFileMapper.bindPendingFile(
                org.mockito.ArgumentMatchers.eq(55L),
                org.mockito.ArgumentMatchers.eq(MediaFileValidator.SCOPE_QUALIFICATION_DOC),
                org.mockito.ArgumentMatchers.eq("ENROLLMENT"),
                org.mockito.ArgumentMatchers.eq(700L),
                any())).thenReturn(0);

        assertThatThrownBy(() -> ocrService.bindEnrollmentDocuments(schoolActor, 700L, 55L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400))
                .hasMessageContaining("已被使用");

        SysMediaFile boundToOther = new SysMediaFile();
        boundToOther.setId(56L);
        boundToOther.setUploaderUserId(202L);
        boundToOther.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        boundToOther.setBindStatus(MediaStorageService.BIND_BOUND);
        boundToOther.setOwnerRefType("ENROLLMENT");
        boundToOther.setOwnerRefId(999L);
        boundToOther.setDeleted(0);
        when(mediaFileMapper.selectById(56L)).thenReturn(boundToOther);

        assertThatThrownBy(() -> ocrService.bindEnrollmentDocuments(schoolActor, 700L, 56L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400))
                .hasMessageContaining("已被其他业务记录绑定");
    }

    static class PrimaryRedisBeanConfig {
        @Bean
        StringRedisTemplate primaryRedisTemplate() {
            StringRedisTemplate tpl = mock(StringRedisTemplate.class);
            when(tpl.getConnectionFactory()).thenReturn(mock(RedisConnectionFactory.class));
            return tpl;
        }
    }

    @EnableConfigurationProperties(StorageProperties.class)
    static class StoragePropsEnableConfig {
    }
}
