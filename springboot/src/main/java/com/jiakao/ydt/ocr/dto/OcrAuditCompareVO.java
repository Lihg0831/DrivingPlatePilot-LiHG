package com.jiakao.ydt.ocr.dto;

import java.util.List;

/**
 * 驾校/管理员入驻与招生证件审核 OCR 差异比对响应视图。
 */
public record OcrAuditCompareVO(
        String targetType,
        Long targetId,
        Long ocrTaskId,
        String docType,
        String provider,
        Double avgConfidence,
        Integer extractedDiffFlag,
        String reviewerLabel,
        String reviewedAt,
        List<CompareImageVO> images,
        List<CompareFieldVO> items
) {
    public record CompareImageVO(
            String label,
            Long fileId,
            String url
    ) {
    }

    public record CompareFieldVO(
            String fieldKey,
            String label,
            String ocrValue,
            Double confidence,
            boolean needsReview,
            String submittedValue,
            Boolean matched,
            String statusLabel
    ) {
    }
}
