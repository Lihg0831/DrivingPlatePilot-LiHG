package com.jiakao.ydt.ocr.dto;

import java.util.Map;

/**
 * 证件 OCR 识别响应视图（Human-in-the-Loop，仅返回回填建议与置信度，绝不自动写入业务主表）。
 */
public record OcrRecognizeVO(
        Long taskId,
        String docType,
        String provider,
        boolean degradedMock,
        double avgConfidence,
        boolean hasLowConfidence,
        Map<String, OcrFieldVO> fields
) {
    public record OcrFieldVO(
            String label,
            String value,
            double confidence,
            boolean needsReview
    ) {
    }
}
