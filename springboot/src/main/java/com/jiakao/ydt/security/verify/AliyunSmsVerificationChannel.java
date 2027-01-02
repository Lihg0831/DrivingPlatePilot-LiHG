package com.jiakao.ydt.security.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.sms.config.SmsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 阿里云短信通道实现（FEAT-01）：
 * 基于纯 JDK 17 {@code HttpClient} 与 Dysmsapi {@code 2017-05-25} RPC HMAC-SHA1 签名调用 {@code SendSms}；
 * 未配置完整密钥时 {@link #isReady()} 返回 {@code false} 且绝不阻断应用启动。
 */
@Slf4j
@Component
public class AliyunSmsVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "ALIYUN_SMS";
    private static final String DEFAULT_ENDPOINT = "https://dysmsapi.aliyuncs.com/";
    private static final DateTimeFormatter UTC_ISO_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final boolean enabled;
    private final String accessKeyId;
    private final String accessKeySecret;
    private final String signName;
    private final String templateCode;
    private final String notifyTemplateCode;
    private final String regionId;
    private final String endpoint;
    private final Duration readTimeout;
    private final SmsHttpTransport httpTransport;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public AliyunSmsVerificationChannel(
            ObjectProvider<SmsProperties> smsPropertiesProvider,
            @Value("${app.sms.aliyun.enabled:${ALIYUN_SMS_ENABLED:false}}") boolean enabled,
            @Value("${app.sms.aliyun.access-key-id:${ALIYUN_SMS_ACCESS_KEY_ID:}}") String accessKeyId,
            @Value("${app.sms.aliyun.access-key-secret:${ALIYUN_SMS_ACCESS_KEY_SECRET:}}") String accessKeySecret,
            @Value("${app.sms.aliyun.sign-name:${ALIYUN_SMS_SIGN_NAME:}}") String signName,
            @Value("${app.sms.aliyun.template-code:${ALIYUN_SMS_TEMPLATE_CODE:}}") String templateCode,
            @Value("${app.sms.aliyun.notify-template-code:${ALIYUN_SMS_NOTIFY_TEMPLATE_CODE:}}") String notifyTemplateCode,
            @Value("${app.sms.aliyun.region-id:cn-hangzhou}") String regionId,
            @Value("${app.sms.aliyun.endpoint:" + DEFAULT_ENDPOINT + "}") String endpoint,
            @Value("${app.sms.aliyun.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${app.sms.aliyun.read-timeout-ms:8000}") int readTimeoutMs,
            ObjectProvider<SmsHttpTransport> httpTransportProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(
                resolveEnabled(enabled, smsPropertiesProvider),
                resolveField(accessKeyId, smsPropertiesProvider, SmsProperties.Aliyun::getAccessKeyId),
                resolveField(accessKeySecret, smsPropertiesProvider, SmsProperties.Aliyun::getAccessKeySecret),
                resolveField(signName, smsPropertiesProvider, SmsProperties.Aliyun::getSignName),
                resolveField(templateCode, smsPropertiesProvider, SmsProperties.Aliyun::getTemplateCode),
                resolveField(notifyTemplateCode, smsPropertiesProvider, SmsProperties.Aliyun::getNotifyTemplateCode),
                resolveField(regionId, smsPropertiesProvider, SmsProperties.Aliyun::getRegionId),
                resolveField(endpoint, smsPropertiesProvider, SmsProperties.Aliyun::getEndpoint),
                Duration.ofMillis(Math.max(1000, resolveReadTimeoutMs(readTimeoutMs, smsPropertiesProvider))),
                httpTransportProvider != null && httpTransportProvider.getIfAvailable() != null
                        ? httpTransportProvider.getIfAvailable()
                        : SmsHttpTransport.defaultJdkTransport(Duration.ofMillis(
                                Math.max(1000, resolveConnectTimeoutMs(connectTimeoutMs, smsPropertiesProvider)))),
                objectMapperProvider != null && objectMapperProvider.getIfAvailable() != null
                        ? objectMapperProvider.getIfAvailable()
                        : new ObjectMapper(),
                Clock.systemUTC());
    }

    /** Backwards-compatible 4-arg constructor for existing tests. */
    public AliyunSmsVerificationChannel(
            boolean enabled,
            String accessKeyId,
            String signName,
            String templateCode) {
        this(enabled, accessKeyId, "", signName, templateCode, "",
                "cn-hangzhou", DEFAULT_ENDPOINT, Duration.ofSeconds(8),
                SmsHttpTransport.defaultJdkTransport(Duration.ofSeconds(5)),
                new ObjectMapper(), Clock.systemUTC());
    }

    public AliyunSmsVerificationChannel(
            boolean enabled,
            String accessKeyId,
            String accessKeySecret,
            String signName,
            String templateCode,
            String notifyTemplateCode,
            String regionId,
            String endpoint,
            Duration readTimeout,
            SmsHttpTransport httpTransport,
            ObjectMapper objectMapper,
            Clock clock) {
        this.enabled = enabled;
        this.accessKeyId = trimOrEmpty(accessKeyId);
        this.accessKeySecret = trimOrEmpty(accessKeySecret);
        this.signName = trimOrEmpty(signName);
        this.templateCode = trimOrEmpty(templateCode);
        this.notifyTemplateCode = trimOrEmpty(notifyTemplateCode);
        this.regionId = trimOrEmpty(regionId).isEmpty() ? "cn-hangzhou" : trimOrEmpty(regionId);
        this.endpoint = trimOrEmpty(endpoint).isEmpty() ? DEFAULT_ENDPOINT : trimOrEmpty(endpoint);
        this.readTimeout = readTimeout == null ? Duration.ofSeconds(8) : readTimeout;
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
        return enabled
                && !accessKeyId.isEmpty()
                && !accessKeySecret.isEmpty()
                && !signName.isEmpty()
                && !templateCode.isEmpty();
    }

    @Override
    public void sendCode(VerificationMessage msg) {
        VerificationSendResult result = sendWithResult(msg);
        if ("FAILED".equals(result.errorCode()) || result.errorCode() != null) {
            throw new BusinessException(500, result.message());
        }
    }

    @Override
    public VerificationSendResult sendWithResult(VerificationMessage msg) {
        if (!isReady()) {
            throw new IllegalStateException("阿里云短信通道尚未配置完整密钥与模板");
        }
        if (msg == null || msg.target() == null || msg.target().isBlank()) {
            throw new BusinessException(400, "接收手机号不能为空");
        }
        String phone = msg.target().trim();
        String maskedPhone = DevLogVerificationChannel.maskPhone(phone);
        boolean isOtp = msg.code() != null && !msg.code().isBlank();
        String activeTemplate = (!isOtp && !notifyTemplateCode.isEmpty()) ? notifyTemplateCode : templateCode;

        Map<String, String> params = new TreeMap<>();
        params.put("AccessKeyId", accessKeyId);
        params.put("Action", "SendSms");
        params.put("Format", "JSON");
        params.put("PhoneNumbers", phone);
        params.put("RegionId", regionId);
        params.put("SignName", signName);
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureNonce", UUID.randomUUID().toString());
        params.put("SignatureVersion", "1.0");
        params.put("TemplateCode", activeTemplate);
        params.put("TemplateParam", buildTemplateParamJson(msg, isOtp));
        params.put("Timestamp", UTC_ISO_FMT.format(Instant.now(clock)));
        params.put("Version", "2017-05-25");

        String canonicalQuery = buildCanonicalQuery(params);
        String stringToSign = "POST&" + percentEncode("/") + "&" + percentEncode(canonicalQuery);
        String signature = signHmacSha1Base64(accessKeySecret + "&", stringToSign);
        String body = "Signature=" + percentEncode(signature) + "&" + canonicalQuery;

        Map<String, String> headers = Map.of(
                "Content-Type", "application/x-www-form-urlencoded; charset=UTF-8",
                "Accept", "application/json");
        try {
            SmsHttpTransport.HttpResult res = httpTransport.post(URI.create(endpoint), headers, body, readTimeout);
            JsonNode root = parseJsonSafely(res.body());
            String code = root.path("Code").asText("");
            String bizId = root.path("BizId").asText("");
            String message = root.path("Message").asText("");
            if (res.statusCode() >= 200 && res.statusCode() < 300 && "OK".equalsIgnoreCase(code)) {
                log.info("aliyun_sms_sent scene={} target={} bizId={}", msg.scene(), maskedPhone, bizId);
                return new VerificationSendResult(CHANNEL_TYPE, "ALIYUN", false, bizId, null, "短信发送成功");
            }
            String errCode = code.isBlank() ? ("HTTP_" + res.statusCode()) : code;
            log.warn("aliyun_sms_failed scene={} target={} httpStatus={} errorCode={}",
                    msg.scene(), maskedPhone, res.statusCode(), errCode);
            return new VerificationSendResult(
                    CHANNEL_TYPE,
                    "ALIYUN",
                    false,
                    null,
                    errCode,
                    message.isBlank() ? "阿里云短信发送失败" : "短信发送失败：" + message);
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("aliyun_sms_transport_error scene={} target={} errorType={}",
                    msg.scene(), maskedPhone, ex.getClass().getSimpleName());
            return new VerificationSendResult(
                    CHANNEL_TYPE,
                    "ALIYUN",
                    false,
                    null,
                    "TRANSPORT_ERROR",
                    "短信服务连接异常，请稍后重试");
        }
    }

    private String buildTemplateParamJson(VerificationMessage msg, boolean isOtp) {
        Map<String, String> map = new LinkedHashMap<>();
        if (isOtp) {
            map.put("code", msg.code().trim());
        } else {
            map.put("title", msg.title() == null ? "消息通知" : msg.title().trim());
            map.put("content", msg.bodyText() == null ? "" : msg.bodyText().trim());
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化短信模板参数失败", ex);
        }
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

    static String buildCanonicalQuery(Map<String, String> sortedParams) {
        StringBuilder sb = new StringBuilder(256);
        boolean first = true;
        for (Map.Entry<String, String> e : sortedParams.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(percentEncode(e.getKey())).append('=').append(percentEncode(e.getValue()));
        }
        return sb.toString();
    }

    static String percentEncode(String value) {
        if (value == null) {
            return "";
        }
        return URLEncoder.encode(value, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    static String signHmacSha1Base64(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            byte[] rawHmac = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(rawHmac);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("阿里云短信 HMAC-SHA1 签名计算失败", ex);
        }
    }

    private static String trimOrEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static boolean resolveEnabled(
            boolean directEnabled,
            ObjectProvider<SmsProperties> smsPropertiesProvider) {
        if (directEnabled) {
            return true;
        }
        SmsProperties props = smsPropertiesProvider == null ? null : smsPropertiesProvider.getIfAvailable();
        return props != null && props.getAliyun() != null && props.getAliyun().isEnabled();
    }

    private static String resolveField(
            String directValue,
            ObjectProvider<SmsProperties> smsPropertiesProvider,
            java.util.function.Function<SmsProperties.Aliyun, String> getter) {
        String trimmedDirect = trimOrEmpty(directValue);
        if (!trimmedDirect.isEmpty()) {
            return trimmedDirect;
        }
        SmsProperties props = smsPropertiesProvider == null ? null : smsPropertiesProvider.getIfAvailable();
        if (props == null || props.getAliyun() == null) {
            return "";
        }
        return trimOrEmpty(getter.apply(props.getAliyun()));
    }

    private static int resolveConnectTimeoutMs(int directMs, ObjectProvider<SmsProperties> smsPropertiesProvider) {
        SmsProperties props = smsPropertiesProvider == null ? null : smsPropertiesProvider.getIfAvailable();
        if (directMs == 5000 && props != null && props.getAliyun() != null && props.getAliyun().getConnectTimeoutMs() > 0) {
            return props.getAliyun().getConnectTimeoutMs();
        }
        return directMs;
    }

    private static int resolveReadTimeoutMs(int directMs, ObjectProvider<SmsProperties> smsPropertiesProvider) {
        SmsProperties props = smsPropertiesProvider == null ? null : smsPropertiesProvider.getIfAvailable();
        if (directMs == 8000 && props != null && props.getAliyun() != null && props.getAliyun().getReadTimeoutMs() > 0) {
            return props.getAliyun().getReadTimeoutMs();
        }
        return directMs;
    }
}
