package com.jiakao.ydt.ocr.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 单个 OCR 识别字段及置信度结果。
 * {@code confidence < 85.0} 时自动标记 {@code needsReview = true}。
 */
public record OcrFieldResult(
        String key,
        String label,
        String value,
        double confidence,
        boolean needsReview
) {
    public static final double REVIEW_CONFIDENCE_THRESHOLD = 85.0;

    public static OcrFieldResult of(String key, String label, String value, double confidence) {
        double clamped = Math.max(0.0, Math.min(100.0, confidence));
        double rounded = BigDecimal.valueOf(clamped).setScale(2, RoundingMode.HALF_UP).doubleValue();
        return new OcrFieldResult(key, label, value == null ? "" : value.trim(), rounded, rounded < REVIEW_CONFIDENCE_THRESHOLD);
    }
}
