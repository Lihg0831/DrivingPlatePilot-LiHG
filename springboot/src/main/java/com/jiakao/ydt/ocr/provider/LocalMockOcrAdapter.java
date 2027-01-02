package com.jiakao.ydt.ocr.provider;

import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrFieldResult;
import com.jiakao.ydt.ocr.model.OcrResult;
import com.jiakao.ydt.ocr.spi.OcrRecognitionService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 本地安全降级 OCR 适配器（FEAT-02）。
 * 未配置外部 OCR 密钥或选择 local 时默认启用，输出确定性结构化字段与置信度；
 * 当文件名/提示词或样本包含低置信度特征时，输出 &lt; 85% 的琥珀色人工复核样本。
 */
@Component
public class LocalMockOcrAdapter implements OcrRecognitionService {

    public static final String PROVIDER_CODE = "LOCAL_MOCK";

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType) {
        return recognize(docType, imageBytes, mimeType, null);
    }

    @Override
    public OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType, String filenameHint) {
        boolean lowConfidence = isLowConfidenceSample(filenameHint, imageBytes);
        Map<String, OcrFieldResult> fields = new LinkedHashMap<>();

        switch (docType) {
            case ID_CARD_FRONT -> {
                fields.put("name", OcrFieldResult.of("name", "姓名", "张明", lowConfidence ? 74.80 : 96.40));
                fields.put("gender", OcrFieldResult.of("gender", "性别", "男", 98.10));
                fields.put("birthDate", OcrFieldResult.of("birthDate", "出生日期", "1998-05-16", 95.20));
                fields.put("address", OcrFieldResult.of("address", "住址", "湖北省武汉市洪山区光谷大道108号",
                        lowConfidence ? 78.50 : 91.80));
                fields.put("idCardNo", OcrFieldResult.of("idCardNo", "身份证号", "420111199805161234",
                        lowConfidence ? 81.20 : 97.30));
            }
            case MEDICAL_CERT -> {
                fields.put("hospitalName", OcrFieldResult.of("hospitalName", "体检机构", "武汉市第三医院体检中心", 95.60));
                fields.put("conclusion", OcrFieldResult.of("conclusion", "体检结论", "合格（符合机动车驾驶人身体条件）", 96.80));
                fields.put("examDate", OcrFieldResult.of("examDate", "体检日期", "2026-12-20", 94.20));
                fields.put("visionResult", OcrFieldResult.of("visionResult", "视力与辨色力",
                        "左眼5.0 / 右眼5.0（无红绿色盲）", lowConfidence ? 76.40 : 92.50));
            }
            case BUSINESS_LICENSE -> {
                fields.put("companyName", OcrFieldResult.of("companyName", "驾校全称",
                        "武汉启航机动车驾驶员培训有限公司", 96.20));
                fields.put("creditCode", OcrFieldResult.of("creditCode", "统一社会信用代码",
                        "91420100MA4K998877", lowConfidence ? 79.60 : 97.10));
                fields.put("legalRepresentative", OcrFieldResult.of("legalRepresentative", "法定代表人",
                        "李建国", 94.80));
                fields.put("validUntil", OcrFieldResult.of("validUntil", "营业期限", "长期", 93.50));
            }
            case COACH_LICENSE -> {
                fields.put("coachName", OcrFieldResult.of("coachName", "教练姓名", "王志强", 95.90));
                fields.put("allowedVehicles", OcrFieldResult.of("allowedVehicles", "准教车型", "C1/C2", 96.50));
                fields.put("licenseNo", OcrFieldResult.of("licenseNo", "教练证号",
                        "JZ-4201-20260088", lowConfidence ? 77.30 : 95.40));
                fields.put("issueDate", OcrFieldResult.of("issueDate", "发证日期", "2024-03-15", 92.10));
            }
        }

        double avg = fields.values().stream()
                .mapToDouble(OcrFieldResult::confidence)
                .average()
                .orElse(0.0);
        double avgRounded = BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP).doubleValue();
        return new OcrResult(PROVIDER_CODE, true, avgRounded, fields, 0);
    }

    static boolean isLowConfidenceSample(String filenameHint, byte[] imageBytes) {
        if (filenameHint != null) {
            String lower = filenameHint.toLowerCase(Locale.ROOT);
            if (lower.contains("low")
                    || lower.contains("blur")
                    || lower.contains("fuzzy")
                    || lower.contains("uncertain")
                    || lower.contains("review")
                    || lower.contains("weak")) {
                return true;
            }
        }
        if (imageBytes != null && imageBytes.length > 0 && imageBytes.length <= 4096) {
            String probe = new String(imageBytes, StandardCharsets.ISO_8859_1);
            return probe.contains("LOW_CONF") || probe.contains("BLUR_SAMPLE");
        }
        return false;
    }
}
