package com.jiakao.ydt.ocr.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrFieldResult;
import com.jiakao.ydt.ocr.model.OcrResult;
import com.jiakao.ydt.ocr.spi.OcrRecognitionService;
import com.jiakao.ydt.storage.AwsSigV4Signer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 阿里云 OCR 适配器（纯 JDK 17 {@link HttpClient} + ACS3-HMAC-SHA256 签名，零额外 SDK 依赖）。
 */
@Slf4j
@Component
public class AliyunOcrAdapter implements OcrRecognitionService {

    public static final String PROVIDER_CODE = "ALIYUN";
    private static final String API_VERSION = "2021-07-07";
    private static final DateTimeFormatter ACS3_DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final OcrProperties ocrProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Clock clock;

    @Autowired
    public AliyunOcrAdapter(OcrProperties ocrProperties, ObjectMapper objectMapper) {
        this(ocrProperties, objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(Math.max(2, ocrProperties.getTimeoutSeconds())))
                        .build(),
                Clock.systemUTC());
    }

    AliyunOcrAdapter(OcrProperties ocrProperties, ObjectMapper objectMapper, HttpClient httpClient, Clock clock) {
        this.ocrProperties = ocrProperties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public boolean isReady() {
        OcrProperties.Aliyun cfg = ocrProperties == null ? null : ocrProperties.getAliyun();
        return cfg != null
                && isNonBlank(cfg.getAccessKeyId())
                && isNonBlank(cfg.getAccessKeySecret())
                && isNonBlank(cfg.getEndpoint());
    }

    @Override
    public OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType) {
        if (!isReady()) {
            throw new BusinessException(503, "阿里云 OCR 密钥未配置");
        }
        OcrProperties.Aliyun cfg = ocrProperties.getAliyun();
        String action = resolveAction(docType);
        String endpoint = cfg.getEndpoint().trim();
        String host = endpoint.replaceFirst("^https?://", "").replaceAll("/+$", "");
        String timestamp = ACS3_DATE_FMT.format(Instant.now(clock));
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String payloadSha256 = AwsSigV4Signer.sha256Hex(imageBytes == null ? new byte[0] : imageBytes);

        String canonicalHeaders = "host:" + host + "\n"
                + "x-acs-action:" + action + "\n"
                + "x-acs-content-sha256:" + payloadSha256 + "\n"
                + "x-acs-date:" + timestamp + "\n"
                + "x-acs-signature-nonce:" + nonce + "\n"
                + "x-acs-version:" + API_VERSION + "\n";
        String signedHeaders = "host;x-acs-action;x-acs-content-sha256;x-acs-date;x-acs-signature-nonce;x-acs-version";

        String canonicalRequest = "POST\n/\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + payloadSha256;
        String hashedCanonical = AwsSigV4Signer.sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String stringToSign = "ACS3-HMAC-SHA256\n" + hashedCanonical;
        String signature = hmacSha256Hex(cfg.getAccessKeySecret().trim(), stringToSign);
        String authHeader = "ACS3-HMAC-SHA256 Credential=" + cfg.getAccessKeyId().trim()
                + ",SignedHeaders=" + signedHeaders
                + ",Signature=" + signature;

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://" + host + "/"))
                    .timeout(Duration.ofSeconds(Math.max(3, ocrProperties.getTimeoutSeconds())))
                    .header("Authorization", authHeader)
                    .header("Content-Type", "application/octet-stream")
                    .header("x-acs-action", action)
                    .header("x-acs-content-sha256", payloadSha256)
                    .header("x-acs-date", timestamp)
                    .header("x-acs-signature-nonce", nonce)
                    .header("x-acs-version", API_VERSION)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(imageBytes == null ? new byte[0] : imageBytes))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("aliyun_ocr_http_error status={} action={}", response.statusCode(), action);
                throw new BusinessException(502, "阿里云证件识别请求失败，请手动核对填写");
            }
            return parseAliyunResponse(docType, response.body());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("aliyun_ocr_call_failed action={} errorType={}", action, ex.getClass().getSimpleName());
            throw new BusinessException(502, "阿里云证件识别暂不可用，请手动核对填写");
        }
    }

    OcrResult parseAliyunResponse(OcrDocType docType, String rawJson) {
        try {
            JsonNode root = objectMapper.readTree(rawJson == null ? "{}" : rawJson);
            String dataStr = root.path("Data").asText("");
            JsonNode data = dataStr.isBlank() ? root.path("Data") : objectMapper.readTree(dataStr);
            Map<String, OcrFieldResult> fields = new LinkedHashMap<>();

            switch (docType) {
                case ID_CARD_FRONT -> {
                    JsonNode face = data.path("data").path("face").path("data");
                    if (face.isMissingNode() || face.isEmpty()) {
                        face = data.path("face").path("data");
                    }
                    double conf = normalizeConfidence(data.path("data").path("face").path("confidence"), 95.0);
                    putIfNonBlank(fields, "name", "姓名", face.path("name").asText(""), conf);
                    putIfNonBlank(fields, "gender", "性别", face.path("sex").asText(""), conf);
                    putIfNonBlank(fields, "birthDate", "出生日期", face.path("birthDate").asText(""), conf);
                    putIfNonBlank(fields, "address", "住址", face.path("address").asText(""), conf);
                    putIfNonBlank(fields, "idCardNo", "身份证号", face.path("idNumber").asText(""), conf);
                }
                case BUSINESS_LICENSE -> {
                    JsonNode info = data.path("data");
                    if (info.isMissingNode() || info.isEmpty()) {
                        info = data;
                    }
                    putIfNonBlank(fields, "companyName", "驾校全称", info.path("companyName").asText(""), 95.0);
                    putIfNonBlank(fields, "creditCode", "统一社会信用代码", info.path("creditCode").asText(""), 95.0);
                    putIfNonBlank(fields, "legalRepresentative", "法定代表人", info.path("legalPerson").asText(""), 92.0);
                    putIfNonBlank(fields, "validUntil", "营业期限", info.path("validPeriod").asText(""), 90.0);
                }
                case MEDICAL_CERT -> {
                    String content = data.path("content").asText("");
                    putIfNonBlank(fields, "hospitalName", "体检机构", extractLineValue(content, "医院", "体检中心"), 88.0);
                    putIfNonBlank(fields, "conclusion", "体检结论", content.contains("合格") ? "合格" : extractLineValue(content, "结论"), 88.0);
                    putIfNonBlank(fields, "examDate", "体检日期", extractLineValue(content, "日期"), 86.0);
                    putIfNonBlank(fields, "visionResult", "视力与辨色力", extractLineValue(content, "视力", "辨色"), 83.0);
                }
                case COACH_LICENSE -> {
                    String content = data.path("content").asText("");
                    putIfNonBlank(fields, "coachName", "教练姓名", extractLineValue(content, "姓名"), 89.0);
                    putIfNonBlank(fields, "allowedVehicles", "准教车型", extractLineValue(content, "准教车型", "车型"), 88.0);
                    putIfNonBlank(fields, "licenseNo", "教练证号", extractLineValue(content, "证号", "编号"), 87.0);
                    putIfNonBlank(fields, "issueDate", "发证日期", extractLineValue(content, "日期"), 84.0);
                }
            }

            double avg = fields.values().stream().mapToDouble(OcrFieldResult::confidence).average().orElse(0.0);
            double avgRounded = BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP).doubleValue();
            return new OcrResult(PROVIDER_CODE, false, avgRounded, fields, 1);
        } catch (Exception ex) {
            log.warn("aliyun_ocr_parse_failed errorType={}", ex.getClass().getSimpleName());
            throw new BusinessException(502, "阿里云证件识别结果解析失败");
        }
    }

    private static String resolveAction(OcrDocType docType) {
        return switch (docType) {
            case ID_CARD_FRONT -> "RecognizeIdcard";
            case BUSINESS_LICENSE -> "RecognizeBusinessLicense";
            case MEDICAL_CERT, COACH_LICENSE -> "RecognizeBasic";
        };
    }

    private static double normalizeConfidence(JsonNode node, double fallback) {
        if (node == null || node.isMissingNode() || !node.isNumber()) {
            return fallback;
        }
        double val = node.asDouble(fallback);
        return val <= 1.0 ? val * 100.0 : val;
    }

    private static void putIfNonBlank(
            Map<String, OcrFieldResult> fields, String key, String label, String value, double confidence) {
        fields.put(key, OcrFieldResult.of(key, label, value == null ? "" : value.trim(), confidence));
    }

    private static String extractLineValue(String content, String... keywords) {
        if (content == null || content.isBlank()) {
            return "";
        }
        for (String line : content.split("\\R")) {
            for (String kw : keywords) {
                if (line.contains(kw)) {
                    int idx = line.indexOf('：');
                    if (idx < 0) idx = line.indexOf(':');
                    return idx >= 0 && idx + 1 < line.length() ? line.substring(idx + 1).trim() : line.trim();
                }
            }
        }
        return "";
    }

    private static String hmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }

    @SuppressWarnings("unused")
    private static String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }
}
