package com.jiakao.ydt.ocr.model;

import com.jiakao.ydt.common.exception.BusinessException;

import java.util.Locale;

/**
 * 支持 OCR 识别的证件类型（FEAT-02）。
 */
public enum OcrDocType {
    ID_CARD_FRONT("身份证正面"),
    MEDICAL_CERT("驾驶人体检证明"),
    BUSINESS_LICENSE("驾校营业执照"),
    COACH_LICENSE("教练员证");

    private final String displayName;

    OcrDocType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static OcrDocType fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "证件类型不能为空");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (OcrDocType type : values()) {
            if (type.name().equals(normalized)) {
                return type;
            }
        }
        throw new BusinessException(400, "不支持的证件识别类型: " + raw);
    }
}
