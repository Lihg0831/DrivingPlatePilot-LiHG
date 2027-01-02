package com.jiakao.ydt.sms.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.SmsHttpTransport;
import com.jiakao.ydt.security.verify.VerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.security.verify.VerificationSendResult;
import com.jiakao.ydt.sms.config.SmsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 腾讯云短信通道实现（FEAT-01）：
 * 基于纯 JDK 17 {@code HttpClient} 与 TC3-HMAC-SHA256 签名直连 {@code sms.tencentcloudapi.com} {@code SendSms}；
 * 未配置完整密钥时 {@link #isReady()} 返回 {@code false} 且绝不阻断启动。
 */
@Slf4j
@Component
public class TencentSmsVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "TENCENT_SMS";
    private static final String SERVICE = "sms";
    private static final String ACTION = "SendSms";
    private static final String VERSION = "2021-01-11";
    private static final DateTimeFormatter UTC_DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final SmsProperties smsProperties;
    private final SmsHttpTransport httpTransport;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public TencentSmsVerificationChannel(
            SmsProperties smsProperties,
            ObjectProvider<SmsHttpTransport> httpTransportProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(
                smsProperties,
                httpTransportProvider != null && httpTransportProvider.getIfAvailable() != null
                        ? httpTransportProvider.getIfAvailable()
                        : SmsHttpTransport.defaultJdkTransport(
                                Duration.ofMillis(Math.max(1000, smsProperties.getTencent().getConnectTimeoutMs()))),
                objectMapperProvider != null && objectMapperProvider.getIfAvailable() != null
                        ? objectMapperProvider.getIfAvailable()
                        : new ObjectMapper(),
                Clock.systemUTC());
    }

    public TencentSmsVerificationChannel(
            SmsProperties smsProperties,
            SmsHttpTransport httpTransport,
            ObjectMapper objectMapper,
            Clock clock) {
        this.smsProperties = Objects.requireNonNull(smsProperties, "smsProperties");
        this.httpTransport = Objects.requireNonNull(httpTransport, "httpTransport");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        SmsProperties.Tencent cfg = smsProperties.getTencent();
        return cfg.isEnabled()
                && hasText(cfg.getSecretId())
                && hasText(cfg.getSecretKey())
                && hasText(cfg.getSdkAppId())
                && hasText(cfg.getSignName())
                && hasText(cfg.getTemplateId());
    }

    @Override
    public void sendCode(VerificationMessage msg) {
        VerificationSendResult result = sendWithResult(msg);
        if (result.errorCode() != null) {
            throw new BusinessException(500, result.message());
        }
    }

    @Override
    public VerificationSendResult sendWithResult(VerificationMessage msg) {
        if (!isReady()) {
            throw new IllegalStateException("腾讯云短信通道尚未配置完整密钥与模板");
        }
        if (msg == null || msg.target() == null || msg.target().isBlank()) {
            throw new BusinessException(400, "接收手机号不能为空");
        }
        SmsProperties.Tencent cfg = smsProperties.getTencent();
        String phone = formatE164(msg.target().trim());
        String maskedPhone = DevLogVerificationChannel.maskPhone(msg.target().trim());
        boolean isOtp = msg.code() != null && !msg.code().isBlank();
        String activeTemplateId = (!isOtp && hasText(cfg.getNotifyTemplateId()))
                ? cfg.getNotifyTemplateId().trim()
                : cfg.getTemplateId().trim();

        Map<String, Object> payloadMap = new LinkedHashMap<>();
        payloadMap.put("PhoneNumberSet", List.of(phone));
        payloadMap.put("SmsSdkAppId", cfg.getSdkAppId().trim());
        payloadMap.put("SignName", cfg.getSignName().trim());
        payloadMap.put("TemplateId", activeTemplateId);
        payloadMap.put("TemplateParamSet", isOtp
                ? List.of(msg.code().trim(), String.valueOf(Math.max(1, msg.expireMinutes())))
                : List.of(nonBlank(msg.title(), "消息通知"), nonBlank(msg.bodyText(), "")));

        String payload;
        try {
            payload = objectMapper.writeValueAsString(payloadMap);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化腾讯云短信请求失败", ex);
        }

        URI endpointUri = URI.create(hasText(cfg.getEndpoint())
                ? cfg.getEndpoint().trim()
                : "https://sms.tencentcloudapi.com");
        String host = endpointUri.getHost() != null ? endpointUri.getHost() : "sms.tencentcloudapi.com";
        Instant now = Instant.now(clock);
        long timestamp = now.getEpochSecond();
        String date = UTC_DATE_FMT.format(now);

        String authorization = buildTc3Authorization(
                cfg.getSecretId().trim(), cfg.getSecretKey().trim(), host, payload, timestamp, date);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", authorization);
        headers.put("Content-Type", "application/json; charset=utf-8");
        headers.put("Host", host);
        headers.put("X-TC-Action", ACTION);
        headers.put("X-TC-Timestamp", String.valueOf(timestamp));
        headers.put("X-TC-Version", VERSION);
        headers.put("X-TC-Region", hasText(cfg.getRegion()) ? cfg.getRegion().trim() : "ap-guangzhou");

        Duration readTimeout = Duration.ofMillis(Math.max(1000, cfg.getReadTimeoutMs()));
        try {
            SmsHttpTransport.HttpResult res = httpTransport.post(endpointUri, headers, payload, readTimeout);
            JsonNode root = parseJsonSafely(res.body()).path("Response");
            JsonNode errorNode = root.path("Error");
            if (!errorNode.isMissingNode() && errorNode.hasNonNull("Code")) {
                String errCode = errorNode.path("Code").asText("TENCENT_ERROR");
                String errMsg = errorNode.path("Message").asText("腾讯云短信发送失败");
                log.warn("tencent_sms_api_error scene={} target={} errorCode={}",
                        msg.scene(), maskedPhone, errCode);
                return new VerificationSendResult(CHANNEL_TYPE, "TENCENT", false, null, errCode, errMsg);
            }
            JsonNode statusSet = root.path("SendStatusSet");
            if (res.statusCode() >= 200 && res.statusCode() < 300 && statusSet.isArray() && !statusSet.isEmpty()) {
                JsonNode first = statusSet.get(0);
                String code = first.path("Code").asText("");
                String serialNo = first.path("SerialNo").asText("");
                String message = first.path("Message").asText("");
                if ("Ok".equalsIgnoreCase(code)) {
                    log.info("tencent_sms_sent scene={} target={} serialNo={}", msg.scene(), maskedPhone, serialNo);
                    return new VerificationSendResult(CHANNEL_TYPE, "TENCENT", false, serialNo, null, "短信发送成功");
                }
                log.warn("tencent_sms_status_failed scene={} target={} errorCode={}",
                        msg.scene(), maskedPhone, code);
                return new VerificationSendResult(
                        CHANNEL_TYPE,
                        "TENCENT",
                        false,
                        null,
                        code.isBlank() ? "TENCENT_SEND_FAILED" : code,
                        message.isBlank() ? "腾讯云短信发送失败" : "短信发送失败：" + message);
            }
            log.warn("tencent_sms_unexpected_response scene={} target={} httpStatus={}",
                    msg.scene(), maskedPhone, res.statusCode());
            return new VerificationSendResult(
                    CHANNEL_TYPE, "TENCENT", false, null, "HTTP_" + res.statusCode(), "腾讯云短信服务响应异常");
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("tencent_sms_transport_error scene={} target={} errorType={}",
                    msg.scene(), maskedPhone, ex.getClass().getSimpleName());
            return new VerificationSendResult(
                    CHANNEL_TYPE, "TENCENT", false, null, "TRANSPORT_ERROR", "短信服务连接异常，请稍后重试");
        }
    }

    static String buildTc3Authorization(
            String secretId,
            String secretKey,
            String host,
            String payload,
            long timestamp,
            String date) {
        String canonicalHeaders = "content-type:application/json; charset=utf-8\n"
                + "host:" + host.toLowerCase(Locale.ROOT) + "\n"
                + "x-tc-action:" + ACTION.toLowerCase(Locale.ROOT) + "\n";
        String signedHeaders = "content-type;host;x-tc-action";
        String hashedPayload = sha256Hex(payload);
        String canonicalRequest = "POST\n/\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + hashedPayload;
        String credentialScope = date + "/" + SERVICE + "/tc3_request";
        String stringToSign = "TC3-HMAC-SHA256\n" + timestamp + "\n" + credentialScope + "\n" + sha256Hex(canonicalRequest);

        byte[] secretDate = hmacSha256(("TC3" + secretKey).getBytes(StandardCharsets.UTF_8), date);
        byte[] secretService = hmacSha256(secretDate, SERVICE);
        byte[] secretSigning = hmacSha256(secretService, "tc3_request");
        String signature = HexFormat.of().formatHex(hmacSha256(secretSigning, stringToSign));
        return "TC3-HMAC-SHA256 Credential=" + secretId + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
    }

    private JsonNode parseJsonSafely(String raw) {
        if (raw == null || raw.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    private static String formatE164(String phone) {
        if (phone.startsWith("+")) {
            return phone;
        }
        if (phone.length() == 11 && phone.startsWith("1")) {
            return "+86" + phone;
        }
        return phone;
    }

    private static byte[] hmacSha256(byte[] key, String msg) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("腾讯云 TC3 HmacSHA256 签名计算失败", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 摘要计算失败", ex);
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static String nonBlank(String s, String fallback) {
        return hasText(s) ? s.trim() : fallback;
    }
}
