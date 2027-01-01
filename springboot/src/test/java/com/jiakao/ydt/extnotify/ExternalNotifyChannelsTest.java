package com.jiakao.ydt.extnotify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.extnotify.channel.DevLogExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.EmailExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.WebhookExternalNotifyChannel;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.verify.SmtpEmailVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalNotifyChannelsTest {

    private static final String TEST_KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    @Test
    void emailChannelDelegatesToSmtpChannelAndHandlesFailureGracefully() {
        SmtpEmailVerificationChannel smtpChannel = mock(SmtpEmailVerificationChannel.class);
        when(smtpChannel.isReady()).thenReturn(true);

        EmailExternalNotifyChannel emailChannel = new EmailExternalNotifyChannel(smtpChannel);
        assertThat(emailChannel.isReady()).isTrue();

        ExternalNotifyMessage msg = new ExternalNotifyMessage(
                10L, "EXAM_24H", 55L, "student@example.com", null,
                "科目二开考提醒", "请准时参加考试", LocalDateTime.of(2027, 1, 5, 9, 0), "/app/exam-reg");
        ExternalNotifyResult okResult = emailChannel.send(msg);
        assertThat(okResult.status()).isEqualTo(ExternalNotifyStatus.SENT);
        assertThat(okResult.targetMasked()).isEqualTo("st***@example.com");

        ArgumentCaptor<VerificationMessage> verCaptor = ArgumentCaptor.forClass(VerificationMessage.class);
        verify(smtpChannel).sendCode(verCaptor.capture());
        assertThat(verCaptor.getValue().target()).isEqualTo("student@example.com");
        assertThat(verCaptor.getValue().subject()).contains("科目二开考提醒");

        // Failure returns FAILED instead of throwing
        doThrow(new BusinessException(500, "SMTP timeout")).when(smtpChannel).sendCode(any());
        ExternalNotifyResult failResult = emailChannel.send(msg);
        assertThat(failResult.status()).isEqualTo(ExternalNotifyStatus.FAILED);
        assertThat(failResult.message()).contains("SMTP timeout");
    }

    @Test
    void webhookChannelValidatesSsrfAtDeliveryAttachesHmacSignatureAndMasksQuery() throws Exception {
        ExternalReminderProperties props = new ExternalReminderProperties();
        PiiCryptoService crypto = new PiiCryptoService(TEST_KEY, true);
        String secretCipher = crypto.encryptSecret("MyCaseSensitiveSecret!99", PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);

        // 1. Delivery-time DNS rebinding to 127.0.0.1 must block without invoking HTTP transport
        WebhookUrlValidator ssrfValidator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("127.0.0.1")});
        WebhookExternalNotifyChannel.WebhookHttpTransport mockTransport = mock(WebhookExternalNotifyChannel.WebhookHttpTransport.class);
        WebhookExternalNotifyChannel blockedChannel = new WebhookExternalNotifyChannel(
                ssrfValidator, crypto, new ObjectMapper(), mockTransport,
                Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneId.of("Asia/Shanghai")));

        ExternalNotifyMessage msg = new ExternalNotifyMessage(
                10L, "APPT_2H", 77L, "https://hooks.example.com/notify?access_token=secret123",
                secretCipher, "约车提醒", "2小时后练车", LocalDateTime.of(2026, 12, 30, 20, 0), "/app/appointments");

        ExternalNotifyResult blocked = blockedChannel.send(msg);
        assertThat(blocked.status()).isEqualTo(ExternalNotifyStatus.FAILED);
        assertThat(blocked.targetMasked()).isEqualTo("https://hooks.example.com/notify");
        verify(mockTransport, never()).postJson(any(), any(), any());

        // 2. Public IP succeeds with X-YDT-Signature and masked URL
        WebhookUrlValidator publicValidator = new WebhookUrlValidator(
                props, host -> new InetAddress[]{InetAddress.getByName("104.18.26.90")});
        AtomicReference<String> capturedPayload = new AtomicReference<>();
        AtomicReference<String> capturedSig = new AtomicReference<>();
        WebhookExternalNotifyChannel okChannel = new WebhookExternalNotifyChannel(
                publicValidator, crypto, new ObjectMapper(),
                (uri, body, sig) -> {
                    capturedPayload.set(body);
                    capturedSig.set(sig);
                    return new WebhookExternalNotifyChannel.WebhookHttpResponse(200, "ok");
                },
                Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneId.of("Asia/Shanghai")));

        ExternalNotifyResult sent = okChannel.send(msg);
        assertThat(sent.status()).isEqualTo(ExternalNotifyStatus.SENT);
        assertThat(sent.targetMasked()).isEqualTo("https://hooks.example.com/notify");
        assertThat(capturedPayload.get()).contains("\"eventType\":\"APPT_2H\"").contains("\"actionPath\":\"/app/appointments\"");
        assertThat(capturedSig.get()).isEqualTo(
                WebhookExternalNotifyChannel.computeHmacSha256Hex("MyCaseSensitiveSecret!99", capturedPayload.get()));

        // 3. HTTP 500 or IOException -> FAILED
        WebhookExternalNotifyChannel failChannel = new WebhookExternalNotifyChannel(
                publicValidator, crypto, new ObjectMapper(),
                (uri, body, sig) -> {
                    throw new IOException("connection reset");
                },
                Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneId.of("Asia/Shanghai")));
        assertThat(failChannel.send(msg).status()).isEqualTo(ExternalNotifyStatus.FAILED);
    }

    @Test
    void devLogChannelReturnsDegradedDevLogAndHonorsFlag() {
        ExternalReminderProperties props = new ExternalReminderProperties();
        DevLogExternalNotifyChannel channel = new DevLogExternalNotifyChannel(props);
        assertThat(channel.isReady()).isTrue();

        ExternalNotifyResult res = channel.send(new ExternalNotifyMessage(
                1L, "TEST", 0L, "https://hooks.example.com/cb?token=xyz", null,
                "测试", "内容", LocalDateTime.now(), "/app/exam-reg"));
        assertThat(res.status()).isEqualTo(ExternalNotifyStatus.DEGRADED_DEV_LOG);
        assertThat(res.targetMasked()).isEqualTo("https://hooks.example.com/cb");

        props.setAllowDevFallback(false);
        assertThat(channel.isReady()).isFalse();
    }
}
