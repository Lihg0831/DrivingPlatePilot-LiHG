package com.jiakao.ydt.ocr.model;

import java.util.Map;

/**
 * 统一 OCR 识别输出模型。
 */
public record OcrResult(
        String provider,
        boolean degradedMock,
        double avgConfidence,
        Map<String, OcrFieldResult> fields,
        int costCents
) {
}
