package com.jiakao.ydt.ocr.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrFieldResult;
import com.jiakao.ydt.ocr.model.OcrResult;
import com.jiakao.ydt.ocr.spi.OcrRecognitionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 百度智能云 OCR 适配器（纯 JDK 17 {@link HttpClient}，OAuth 2.0 Token 缓存 + 表单编码调用）。
 */
@Slf4j
@Component
public class BaiduOcrAdapter implements OcrRecognitionService {

    public static final String PROVIDER_CODE = "BAIDU";

    private final OcrProperties ocrProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Clock clock;

    private volatile String cachedAccessToken;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    @Autowired
    public BaiduOcrAdapter(OcrProperties ocrProperties, ObjectMapper objectMapper) {
        this(ocrProperties, objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(Math.max(2, ocrProperties.getTimeoutSeconds())))
                        .build(),
                Clock.systemUTC());
    }

    BaiduOcrAdapter(OcrProperties ocrProperties, ObjectMapper objectMapper, HttpClient httpClient, Clock clock) {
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
        OcrProperties.Baidu cfg = ocrProperties == null ? null : ocrProperties.getBaidu();
        return cfg != null
                && isNonBlank(cfg.getApiKey())
                && isNonBlank(cfg.getSecretKey());
    }

    @Override
    public OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType) {
        if (!isReady()) {
            throw new BusinessException(503, "百度 OCR 密钥未配置");
        }
        String accessToken = getOrFetchAccessToken();
        String baseUrl = ocrProperties.getBaidu().getBaseUrl().replaceAll("/+$", "");
        String path = switch (docType) {
            case ID_CARD_FRONT -> "/idcard";
            case BUSINESS_LICENSE -> "/business_license";
            case MEDICAL_CERT, COACH_LICENSE -> "/general_basic";
        };
        String encodedImage = URLEncoder.encode(
                Base64.getEncoder().encodeToString(imageBytes == null ? new byte[0] : imageBytes),
                StandardCharsets.UTF_8);
        StringBuilder body = new StringBuilder("image=").append(encodedImage);
        if (docType == OcrDocType.ID_CARD_FRONT) {
            body.append("&id_card_side=front");
        }

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path + "?access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(Math.max(3, ocrProperties.getTimeoutSeconds())))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("baidu_ocr_http_error status={} path={}", resp.statusCode(), path);
                throw new BusinessException(502, "百度证件识别请求失败，请手动核对填写");
            }
            return parseBaiduResponse(docType, resp.body());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("baidu_ocr_call_failed path={} errorType={}", path, ex.getClass().getSimpleName());
            throw new BusinessException(502, "百度证件识别暂不可用，请手动核对填写");
        }
    }

    OcrResult parseBaiduResponse(OcrDocType docType, String rawJson) {
        try {
            JsonNode root = objectMapper.readTree(rawJson == null ? "{}" : rawJson);
            if (root.has("error_code")) {
                throw new BusinessException(502, "百度证件识别返回异常");
            }
            JsonNode wordsResult = root.path("words_result");
            Map<String, OcrFieldResult> fields = new LinkedHashMap<>();

            switch (docType) {
                case ID_CARD_FRONT -> {
                    putBaiduWord(fields, "name", "姓名", wordsResult, "姓名", 95.0);
                    putBaiduWord(fields, "gender", "性别", wordsResult, "性别", 96.0);
                    putBaiduWord(fields, "birthDate", "出生日期", wordsResult, "出生", 94.0);
                    putBaiduWord(fields, "address", "住址", wordsResult, "住址", 90.0);
                    putBaiduWord(fields, "idCardNo", "身份证号", wordsResult, "公民身份号码", 96.0);
                }
                case BUSINESS_LICENSE -> {
                    putBaiduWord(fields, "companyName", "驾校全称", wordsResult, "单位名称", 95.0);
                    putBaiduWord(fields, "creditCode", "统一社会信用代码", wordsResult, "社会信用代码", 96.0);
                    putBaiduWord(fields, "legalRepresentative", "法定代表人", wordsResult, "法人", 93.0);
                    putBaiduWord(fields, "validUntil", "营业期限", wordsResult, "有效期", 91.0);
                }
                case MEDICAL_CERT -> {
                    String joined = joinBaiduWordsArray(wordsResult);
                    fields.put("hospitalName", OcrFieldResult.of("hospitalName", "体检机构", findByKeyword(joined, "医院", "体检"), 88.0));
                    fields.put("conclusion", OcrFieldResult.of("conclusion", "体检结论", joined.contains("合格") ? "合格" : findByKeyword(joined, "结论"), 89.0));
                    fields.put("examDate", OcrFieldResult.of("examDate", "体检日期", findByKeyword(joined, "日期"), 86.0));
                    fields.put("visionResult", OcrFieldResult.of("visionResult", "视力与辨色力", findByKeyword(joined, "视力", "辨色"), 83.0));
                }
                case COACH_LICENSE -> {
                    String joined = joinBaiduWordsArray(wordsResult);
                    fields.put("coachName", OcrFieldResult.of("coachName", "教练姓名", findByKeyword(joined, "姓名"), 89.0));
                    fields.put("allowedVehicles", OcrFieldResult.of("allowedVehicles", "准教车型", findByKeyword(joined, "准教车型", "车型"), 88.0));
                    fields.put("licenseNo", OcrFieldResult.of("licenseNo", "教练证号", findByKeyword(joined, "证号", "编号"), 87.0));
                    fields.put("issueDate", OcrFieldResult.of("issueDate", "发证日期", findByKeyword(joined, "日期"), 84.0));
                }
            }

            double avg = fields.values().stream().mapToDouble(OcrFieldResult::confidence).average().orElse(0.0);
            double avgRounded = BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP).doubleValue();
            return new OcrResult(PROVIDER_CODE, false, avgRounded, fields, 1);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("baidu_ocr_parse_failed errorType={}", ex.getClass().getSimpleName());
            throw new BusinessException(502, "百度证件识别结果解析失败");
        }
    }

    private synchronized String getOrFetchAccessToken() {
        Instant now = Instant.now(clock);
        if (cachedAccessToken != null && now.isBefore(tokenExpiresAt.minusSeconds(60))) {
            return cachedAccessToken;
        }
        OcrProperties.Baidu cfg = ocrProperties.getBaidu();
        String url = cfg.getTokenUrl()
                + "?grant_type=client_credentials"
                + "&client_id=" + URLEncoder.encode(cfg.getApiKey().trim(), StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(cfg.getSecretKey().trim(), StandardCharsets.UTF_8);
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(Math.max(3, ocrProperties.getTimeoutSeconds())))
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(resp.body());
            String token = json.path("access_token").asText("");
            long expiresIn = json.path("expires_in").asLong(3600L);
            if (token.isBlank()) {
                throw new BusinessException(502, "获取百度 OCR 访问令牌失败");
            }
            cachedAccessToken = token;
            tokenExpiresAt = now.plusSeconds(Math.max(120L, expiresIn));
            return token;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(502, "连接百度 OCR 鉴权服务失败");
        }
    }

    private static void putBaiduWord(
            Map<String, OcrFieldResult> fields, String key, String label, JsonNode wordsResult, String baiduKey, double defaultConf) {
        JsonNode item = wordsResult.path(baiduKey);
        String val = item.path("words").asText("");
        double conf = defaultConf;
        if (item.has("probability") && item.path("probability").has("average")) {
            double p = item.path("probability").path("average").asDouble(defaultConf / 100.0);
            conf = p <= 1.0 ? p * 100.0 : p;
        }
        fields.put(key, OcrFieldResult.of(key, label, val, conf));
    }

    private static String joinBaiduWordsArray(JsonNode wordsResult) {
        if (wordsResult == null || !wordsResult.isArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : wordsResult) {
            String w = n.path("words").asText("");
            if (!w.isBlank()) {
                sb.append(w).append('\n');
            }
        }
        return sb.toString();
    }

    private static String findByKeyword(String text, String... keywords) {
        if (text == null || text.isBlank()) {
            return "";
        }
        for (String line : text.split("\\R")) {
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

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
