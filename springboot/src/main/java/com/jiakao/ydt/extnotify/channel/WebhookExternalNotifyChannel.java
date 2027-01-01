package com.jiakao.ydt.extnotify.channel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyChannel;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 站外 Webhook 提醒通道：投递前二次 SSRF 校验、Redirect.NEVER、5s 超时、URL 脱敏与可选 HMAC-SHA256 签名。
 */
@Slf4j
@Component
public class WebhookExternalNotifyChannel implements ExternalNotifyChannel {

    public static final String CHANNEL_TYPE = "WEBHOOK";
    public static final String SIGNATURE_HEADER = "X-YDT-Signature";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final WebhookUrlValidator webhookUrlValidator;
    private final PiiCryptoService piiCryptoService;
    private final ObjectMapper objectMapper;
    private final WebhookHttpTransport httpTransport;
    private final Clock clock;

    @Autowired
    public WebhookExternalNotifyChannel(
            WebhookUrlValidator webhookUrlValidator,
            PiiCryptoService piiCryptoService,
            ObjectMapper objectMapper) {
        this(webhookUrlValidator, piiCryptoService, objectMapper, defaultTransport(), Clock.system(SHANGHAI));
    }

    public WebhookExternalNotifyChannel(
            WebhookUrlValidator webhookUrlValidator,
            PiiCryptoService piiCryptoService,
            ObjectMapper objectMapper,
            WebhookHttpTransport httpTransport,
            Clock clock) {
        this.webhookUrlValidator = Objects.requireNonNull(webhookUrlValidator, "webhookUrlValidator");
        this.piiCryptoService = Objects.requireNonNull(piiCryptoService, "piiCryptoService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.httpTransport = Objects.requireNonNull(httpTransport, "httpTransport");
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public ExternalNotifyResult send(ExternalNotifyMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String maskedUrl = WebhookUrlValidator.maskUrl(message.target());
        String validatedUrl;
        try {
            validatedUrl = webhookUrlValidator.validateAndNormalize(message.target());
        } catch (BusinessException ex) {
            log.warn("external_webhook_ssrf_blocked userId={} target={}", message.userId(), maskedUrl);
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    maskedUrl,
                    truncateMessage(ex.getMessage(), "Webhook 地址未通过安全校验"));
        }

        String payload;
        try {
            payload = buildPayloadJson(message);
        } catch (JsonProcessingException ex) {
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.FAILED, maskedUrl, "Webhook 消息序列化失败");
        }

        String signature = null;
        if (message.secretCipher() != null && !message.secretCipher().isBlank()) {
            try {
                String secret = piiCryptoService.decryptSecret(
                        message.secretCipher(), PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);
                if (secret != null && !secret.isEmpty()) {
                    signature = computeHmacSha256Hex(secret, payload);
                }
            } catch (RuntimeException ex) {
                log.warn("external_webhook_secret_decrypt_failed userId={} target={}", message.userId(), maskedUrl);
                return new ExternalNotifyResult(
                        CHANNEL_TYPE,
                        ExternalNotifyStatus.FAILED,
                        maskedUrl,
                        "Webhook 签名密钥解密失败");
            }
        }

        try {
            WebhookHttpResponse resp = httpTransport.postJson(URI.create(validatedUrl), payload, signature);
            int statusCode = resp == null ? 0 : resp.statusCode();
            if (statusCode >= 200 && statusCode < 300) {
                log.info("external_webhook_sent userId={} reminderType={} target={} status={}",
                        message.userId(), message.reminderType(), maskedUrl, statusCode);
                return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.SENT, maskedUrl, "Webhook 投递成功");
            }
            log.warn("external_webhook_http_error userId={} target={} status={}", message.userId(), maskedUrl, statusCode);
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    maskedUrl,
                    "Webhook 接收端返回 HTTP " + statusCode);
        } catch (IOException | RuntimeException ex) {
            log.warn("external_webhook_delivery_failed userId={} target={} errorType={}",
                    message.userId(), maskedUrl, ex.getClass().getSimpleName());
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    maskedUrl,
                    "Webhook 网络投递失败");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    maskedUrl,
                    "Webhook 投递被中断");
        }
    }

    private String buildPayloadJson(ExternalNotifyMessage message) throws JsonProcessingException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventType", message.reminderType());
        body.put("title", message.title());
        body.put("content", message.content());
        body.put("targetTime", message.targetTime() == null ? null : message.targetTime().format(ISO_FMT));
        body.put("actionPath", message.actionPath());
        body.put("timestamp", LocalDateTime.now(clock).format(ISO_FMT));
        return objectMapper.writeValueAsString(body);
    }

    public static String computeHmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 签名失败", ex);
        }
    }

    private static WebhookHttpTransport defaultTransport() {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(TIMEOUT)
                .build();
        return (uri, jsonBody, signature) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("User-Agent", "JiakaoYDT-ExternalReminder/1.0");
            if (signature != null && !signature.isBlank()) {
                builder.header(SIGNATURE_HEADER, signature);
            }
            HttpRequest request = builder
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new WebhookHttpResponse(response.statusCode(), response.body());
        };
    }

    private static String truncateMessage(String msg, String fallback) {
        if (msg == null || msg.isBlank()) {
            return fallback;
        }
        String clean = msg.trim();
        return clean.length() <= 200 ? clean : clean.substring(0, 200);
    }

    public record WebhookHttpResponse(int statusCode, String body) {
    }

    @FunctionalInterface
    public interface WebhookHttpTransport {
        WebhookHttpResponse postJson(URI uri, String jsonBody, String signature)
                throws IOException, InterruptedException;
    }
}
