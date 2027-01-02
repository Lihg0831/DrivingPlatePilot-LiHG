package com.jiakao.ydt.sms;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.AliyunSmsVerificationChannel;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.sms.channel.TencentSmsVerificationChannel;
import com.jiakao.ydt.sms.config.SmsProperties;
import com.jiakao.ydt.sms.dto.SmsSendVO;
import com.jiakao.ydt.sms.entity.SysSmsSendLog;
import com.jiakao.ydt.sms.mapper.SysSmsSendLogMapper;
import com.jiakao.ydt.sms.service.SmsOtpService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmsOtpServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-02T09:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private SmsProperties properties;
    private SecurityStateStore stateStore;
    private SvgCaptchaService captchaService;
    private AliyunSmsVerificationChannel aliyunChannel;
    private TencentSmsVerificationChannel tencentChannel;
    private DevLogVerificationChannel devLogChannel;
    private SysSmsSendLogMapper logMapper;
    private SmsOtpService service;

    @BeforeEach
    void setUp() {
        properties = new SmsProperties();
        stateStore = new SecurityStateStore();
        captchaService = new SvgCaptchaService(stateStore, 180);
        aliyunChannel = new AliyunSmsVerificationChannel(false, "", "", "");
        tencentChannel = mock(TencentSmsVerificationChannel.class);
        when(tencentChannel.isReady()).thenReturn(false);
        devLogChannel = spy(new DevLogVerificationChannel());
        logMapper = mock(SysSmsSendLogMapper.class);

        service = new SmsOtpService(
                properties, stateStore, captchaService,
                aliyunChannel, tencentChannel, devLogChannel, logMapper, FIXED_CLOCK);
    }

    @Test
    void requiresSvgCaptchaBeforeConsumingSmsQuotaAndDegradesSafelyWithoutKeys() {
        properties.setProvider("aliyun"); // configured to aliyun without keys -> DEGRADED_DEV_LOG

        // 1. Invalid captcha fails with 4011 WITHOUT consuming 60s cooldown
        assertThatThrownBy(() -> service.sendOtp("LOGIN", "13812345678", "203.0.113.10", "bad-id", "99"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.CAPTCHA_REQUIRED.getCode()));
        assertThat(stateStore.get(SmsOtpService.cooldownKey(SmsOtpService.phoneHash("13812345678")))).isEmpty();

        // 2. Valid captcha succeeds and logs only masked phone + phoneHash (never plaintext phone or OTP)
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            VerificationMessage msg = inv.getArgument(0);
            capturedOtp.set(msg.code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        var cap = captchaService.generate();
        String capAnswer = stateStore.get("sec:captcha:" + cap.getCaptchaId()).orElseThrow();

        SmsSendVO vo = service.sendOtp("LOGIN", "13812345678", "203.0.113.10", cap.getCaptchaId(), capAnswer);
        assertThat(vo.maskedPhone()).isEqualTo("138****5678");
        assertThat(vo.cooldownSeconds()).isEqualTo(60);
        assertThat(vo.degraded()).isTrue();
        assertThat(vo.providerUsed()).isEqualTo("DEVLOG");

        String otp = capturedOtp.get();
        assertThat(otp).matches("\\d{6}");

        String phoneHash = SmsOtpService.phoneHash("13812345678");
        String storedOtpHash = stateStore.get(SmsOtpService.otpKey("LOGIN", phoneHash)).orElseThrow();
        assertThat(storedOtpHash)
                .isEqualTo(RefreshTokenService.sha256Hex(otp))
                .isNotEqualTo(otp);

        ArgumentCaptor<SysSmsSendLog> logCaptor = ArgumentCaptor.forClass(SysSmsSendLog.class);
        verify(logMapper).insert(logCaptor.capture());
        SysSmsSendLog logRow = logCaptor.getValue();
        assertThat(logRow.getPhoneHash()).isEqualTo(phoneHash);
        assertThat(logRow.getPhoneMasked()).isEqualTo("138****5678");
        assertThat(logRow.getSendStatus()).isEqualTo("DEGRADED_DEV_LOG");
        assertThat(logRow.getProvider()).isEqualTo("DEVLOG");
        assertThat(logRow.toString()).doesNotContain("13812345678").doesNotContain(otp);
    }

    @Test
    void enforcesCooldownHourlyDailyAndIpRateLimitsWith429() {
        // Disable cooldown temporarily to test hourly limit = 5, then daily limit = 10
        properties.setPhoneCooldownSeconds(1);

        // First test cooldown = 60s blocks immediate second send
        properties.setPhoneCooldownSeconds(60);
        String cap1 = generateAndReadAnswer();
        String[] parts1 = cap1.split(":");
        service.sendOtp("LOGIN", "13900001111", "198.51.100.1", parts1[0], parts1[1]);

        String[] parts2 = generateAndReadAnswer().split(":");
        assertThatThrownBy(() -> service.sendOtp("LOGIN", "13900001111", "198.51.100.2", parts2[0], parts2[1]))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Simulate hourly limit (5/h)
        String pHour = "13900002222";
        String pHourHash = SmsOtpService.phoneHash(pHour);
        for (int i = 0; i < 5; i++) {
            stateStore.incrementWithWindow(SmsOtpService.phoneHourKey(pHourHash), java.time.Duration.ofHours(1));
        }
        String[] partsHour = generateAndReadAnswer().split(":");
        assertThatThrownBy(() -> service.sendOtp("LOGIN", pHour, "198.51.100.3", partsHour[0], partsHour[1]))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429))
                .hasMessageContaining("每小时");

        // Simulate daily limit (10/d)
        String pDay = "13900003333";
        String pDayHash = SmsOtpService.phoneHash(pDay);
        for (int i = 0; i < 10; i++) {
            stateStore.incrementWithWindow(SmsOtpService.phoneDayKey(pDayHash), java.time.Duration.ofHours(24));
        }
        String[] partsDay = generateAndReadAnswer().split(":");
        assertThatThrownBy(() -> service.sendOtp("LOGIN", pDay, "198.51.100.4", partsDay[0], partsDay[1]))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429))
                .hasMessageContaining("今日");

        // Simulate IP hourly limit (20/h)
        String ipHash = SmsOtpService.ipHash("203.0.113.99");
        for (int i = 0; i < 20; i++) {
            stateStore.incrementWithWindow(SmsOtpService.ipHourKey(ipHash), java.time.Duration.ofHours(1));
        }
        String[] partsIp = generateAndReadAnswer().split(":");
        assertThatThrownBy(() -> service.sendOtp("LOGIN", "13900004444", "203.0.113.99", partsIp[0], partsIp[1]))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429))
                .hasMessageContaining("网络");
    }

    @Test
    void otpIsSingleUseAndInvalidatesAfterFiveWrongAttempts() {
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        String[] cap1 = generateAndReadAnswer().split(":");
        service.sendOtp("LOGIN", "13711112222", "198.51.100.5", cap1[0], cap1[1]);
        String validOtp = capturedOtp.get();

        // 5 wrong attempts invalidate the OTP immediately
        String wrongOtp = "000000".equals(validOtp) ? "111111" : "000000";
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.verifyAndConsumeOtp("LOGIN", "13711112222", wrongOtp))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("错误");
        }
        assertThatThrownBy(() -> service.verifyAndConsumeOtp("LOGIN", "13711112222", wrongOtp))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("作废");

        // Even the real OTP is now rejected because it was invalidated
        assertThatThrownBy(() -> service.verifyAndConsumeOtp("LOGIN", "13711112222", validOtp))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");

        // Fresh OTP succeeds once, then immediately deleted (replay fails)
        String[] cap2 = generateAndReadAnswer().split(":");
        service.sendOtp("LOGIN", "13733334444", "198.51.100.6", cap2[0], cap2[1]);
        String otp2 = capturedOtp.get();

        service.verifyAndConsumeOtp("LOGIN", "13733334444", otp2);
        assertThatThrownBy(() -> service.verifyAndConsumeOtp("LOGIN", "13733334444", otp2))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");
    }

    @Test
    @SuppressWarnings("unchecked")
    void bindsToStateRedisTemplateProviderAndPreservesNoArgFallback() {
        SmsOtpService noArgService = new SmsOtpService();
        assertThat(noArgService.isRealProviderReady()).isFalse();

        StringRedisTemplate stateTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stateTemplate.opsForValue()).thenReturn(valueOps);
        StateRedisTemplateProvider stateProvider = new StateRedisTemplateProvider(stateTemplate, null, true);
        ObjectProvider<StateRedisTemplateProvider> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(stateProvider);

        SmsOtpService wired = new SmsOtpService(
                new SmsProperties(), provider, null, null, null, null, null, null, null);
        wired.issueAndSendOtpAfterCaptcha("LOGIN", "13612345678", "198.51.100.7");

        verify(valueOps).set(
                org.mockito.ArgumentMatchers.startsWith("sec:sms:otp:LOGIN:"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(java.time.Duration.ofSeconds(300)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void verifyAndConsumeOtpUsesAtomicLuaScriptInRedisAndAtomicComputeLocally() throws Exception {
        // 1. Redis path executes single DefaultRedisScript compare-and-delete
        StringRedisTemplate stateTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stateTemplate.opsForValue()).thenReturn(valueOps);
        StateRedisTemplateProvider stateProvider = new StateRedisTemplateProvider(stateTemplate, null, true);
        ObjectProvider<StateRedisTemplateProvider> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(stateProvider);

        SmsOtpService redisOtpService = new SmsOtpService(
                new SmsProperties(), provider, null, null, null, null, null, null, null);

        when(stateTemplate.execute(any(DefaultRedisScript.class), anyList(), anyString()))
                .thenReturn(1L)
                .thenReturn(-1L);

        redisOtpService.verifyAndConsumeOtp("LOGIN", "13811110000", "123456");
        verify(stateTemplate).execute(
                org.mockito.ArgumentMatchers.eq(SmsOtpService.COMPARE_AND_CONSUME_OTP_SCRIPT),
                org.mockito.ArgumentMatchers.eq(List.of(SmsOtpService.otpKey("LOGIN", SmsOtpService.phoneHash("13811110000")))),
                org.mockito.ArgumentMatchers.eq(RefreshTokenService.sha256Hex("123456")));

        assertThatThrownBy(() -> redisOtpService.verifyAndConsumeOtp("LOGIN", "13811110000", "123456"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无效或已过期");

        // 2. Concurrent local-memory verification allows strictly 1 winner
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(((VerificationMessage) inv.getArgument(0)).code());
            return inv.callRealMethod();
        }).when(devLogChannel).sendWithResult(any());

        String[] cap = generateAndReadAnswer().split(":");
        service.sendOtp("LOGIN", "13599998888", "198.51.100.88", cap[0], cap[1]);
        String validOtp = capturedOtp.get();

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        service.verifyAndConsumeOtp("LOGIN", "13599998888", validOtp);
                        successCount.incrementAndGet();
                    } catch (BusinessException expected) {
                        assertThat(expected.getMessage()).contains("无效或已过期");
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(successCount.get()).isEqualTo(1);
    }

    private String generateAndReadAnswer() {
        var cap = captchaService.generate();
        String ans = stateStore.get("sec:captcha:" + cap.getCaptchaId()).orElseThrow();
        return cap.getCaptchaId() + ":" + ans;
    }
}
