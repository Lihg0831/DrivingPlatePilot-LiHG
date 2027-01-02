package com.jiakao.ydt.sms;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.security.verify.AliyunSmsVerificationChannel;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.SmsHttpTransport;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.security.verify.VerificationSendResult;
import com.jiakao.ydt.sms.channel.TencentSmsVerificationChannel;
import com.jiakao.ydt.sms.config.SmsProperties;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SmsChannelsAndSigningTest {

    private static final Clock FIXED_UTC = Clock.fixed(Instant.parse("2027-01-02T08:30:00Z"), ZoneOffset.UTC);

    @Test
    void aliyunChannelIsNotReadyWithoutKeysAndSignsDysmsapiSendSmsCorrectly() {
        AliyunSmsVerificationChannel missingKeys = new AliyunSmsVerificationChannel(true, "ak", "sign", "tpl");
        assertThat(missingKeys.isReady()).isFalse();

        AtomicReference<URI> capturedUri = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        SmsHttpTransport transport = (uri, headers, body, timeout) -> {
            capturedUri.set(uri);
            capturedBody.set(body);
            return new SmsHttpTransport.HttpResult(200,
                    "{\"Message\":\"OK\",\"RequestId\":\"req-1\",\"BizId\":\"biz-8899\",\"Code\":\"OK\"}");
        };

        AliyunSmsVerificationChannel ready = new AliyunSmsVerificationChannel(
                true, "LTAI5tTestKey", "testSecret123", "驾考直通车", "SMS_123456", "",
                "cn-hangzhou", "https://dysmsapi.aliyuncs.com/",
                Duration.ofSeconds(5), transport, new ObjectMapper(), FIXED_UTC);
        assertThat(ready.isReady()).isTrue();
        assertThat(ready.channelType()).isEqualTo("ALIYUN_SMS");

        VerificationSendResult res = ready.sendWithResult(
                VerificationMessage.smsOtp("13812345678", "654321", "LOGIN", 5));
        assertThat(res.degraded()).isFalse();
        assertThat(res.errorCode()).isNull();
        assertThat(res.vendorMsgId()).isEqualTo("biz-8899");
        assertThat(res.provider()).isEqualTo("ALIYUN");

        assertThat(capturedUri.get().toString()).isEqualTo("https://dysmsapi.aliyuncs.com/");
        assertThat(capturedBody.get())
                .contains("Action=SendSms")
                .contains("Version=2017-05-25")
                .contains("SignatureMethod=HMAC-SHA1")
                .contains("Signature=")
                .contains("PhoneNumbers=13812345678");
    }

    @Test
    void aliyunChannelReturnsErrorResultWithoutThrowingOnVendorFailure() {
        SmsHttpTransport transport = (uri, headers, body, timeout) ->
                new SmsHttpTransport.HttpResult(400,
                        "{\"Code\":\"isv.MOBILE_NUMBER_ILLEGAL\",\"Message\":\"invalid mobile\"}");

        AliyunSmsVerificationChannel ready = new AliyunSmsVerificationChannel(
                true, "ak", "sk", "sign", "tpl", "",
                "cn-hangzhou", "https://dysmsapi.aliyuncs.com/",
                Duration.ofSeconds(5), transport, new ObjectMapper(), FIXED_UTC);

        VerificationSendResult res = ready.sendWithResult(
                VerificationMessage.smsOtp("13812345678", "112233", "LOGIN", 5));
        assertThat(res.errorCode()).isEqualTo("isv.MOBILE_NUMBER_ILLEGAL");
        assertThat(res.degraded()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aliyunChannelBecomesReadyFromSmsPropertiesWhenOnlySmsProviderIsSet() {
        SmsProperties props = new SmsProperties();
        MockEnvironment env = new MockEnvironment()
                .withProperty("SMS_PROVIDER", "aliyun")
                .withProperty("ALIYUN_SMS_ACCESS_KEY_ID", "LTAI5tEnvKey")
                .withProperty("ALIYUN_SMS_ACCESS_KEY_SECRET", "envSecret456")
                .withProperty("ALIYUN_SMS_SIGN_NAME", "驾考直通车")
                .withProperty("ALIYUN_SMS_TEMPLATE_CODE", "SMS_ENV_001");
        ReflectionTestUtils.setField(props, "environment", env);
        props.applyEnvFallbacks();

        ObjectProvider<SmsProperties> propsProvider = mock(ObjectProvider.class);
        when(propsProvider.getIfAvailable()).thenReturn(props);

        // Simulate @Value("${app.sms.aliyun.enabled:${ALIYUN_SMS_ENABLED:false}}") evaluating to false
        AliyunSmsVerificationChannel channel = new AliyunSmsVerificationChannel(
                propsProvider, false, "", "", "", "", "", "", "", 5000, 8000, null, null);
        assertThat(channel.isReady()).isTrue();
    }

    @Test
    void tencentChannelIsNotReadyWithoutKeysAndSignsTc3HmacSha256Correctly() {
        SmsProperties props = new SmsProperties();
        TencentSmsVerificationChannel missing = new TencentSmsVerificationChannel(
                props, (u, h, b, t) -> null, new ObjectMapper(), FIXED_UTC);
        assertThat(missing.isReady()).isFalse();

        props.getTencent().setEnabled(true);
        props.getTencent().setSecretId("AKIDtestSecretId");
        props.getTencent().setSecretKey("testSecretKey123");
        props.getTencent().setSdkAppId("1400000001");
        props.getTencent().setSignName("驾考直通车");
        props.getTencent().setTemplateId("100001");

        AtomicReference<Map<String, String>> capturedHeaders = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        SmsHttpTransport transport = (uri, headers, body, timeout) -> {
            capturedHeaders.set(headers);
            capturedBody.set(body);
            return new SmsHttpTransport.HttpResult(200,
                    "{\"Response\":{\"SendStatusSet\":[{\"SerialNo\":\"tc-serial-1\",\"Code\":\"Ok\",\"Message\":\"send success\"}],\"RequestId\":\"r1\"}}");
        };

        TencentSmsVerificationChannel ready = new TencentSmsVerificationChannel(
                props, transport, new ObjectMapper(), FIXED_UTC);
        assertThat(ready.isReady()).isTrue();
        assertThat(ready.channelType()).isEqualTo("TENCENT_SMS");

        VerificationSendResult res = ready.sendWithResult(
                VerificationMessage.smsOtp("13987654321", "998877", "LOGIN", 5));
        assertThat(res.degraded()).isFalse();
        assertThat(res.errorCode()).isNull();
        assertThat(res.vendorMsgId()).isEqualTo("tc-serial-1");
        assertThat(res.provider()).isEqualTo("TENCENT");

        assertThat(capturedHeaders.get().get("Authorization"))
                .startsWith("TC3-HMAC-SHA256 Credential=AKIDtestSecretId/2027-01-02/sms/tc3_request, SignedHeaders=content-type;host;x-tc-action, Signature=");
        assertThat(capturedHeaders.get().get("X-TC-Action")).isEqualTo("SendSms");
        assertThat(capturedHeaders.get().get("X-TC-Version")).isEqualTo("2021-01-11");
        assertThat(capturedBody.get()).contains("\"+8613987654321\"").contains("\"998877\"");
    }

    @Test
    void devLogChannelNeverLogsPlaintextPhoneOrOtp() {
        Logger logger = (Logger) LoggerFactory.getLogger(DevLogVerificationChannel.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            DevLogVerificationChannel channel = new DevLogVerificationChannel();
            VerificationSendResult res = channel.sendWithResult(
                    VerificationMessage.smsOtp("13812345678", "739204", "LOGIN", 5));

            assertThat(res.degraded()).isTrue();
            assertThat(res.provider()).isEqualTo("DEVLOG");
            List<String> messages = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
            assertThat(messages).isNotEmpty();
            for (String line : messages) {
                assertThat(line)
                        .doesNotContain("13812345678")
                        .doesNotContain("739204")
                        .contains("138****5678")
                        .contains(DevLogVerificationChannel.OTP_REDACTED_MARKER);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }
}
