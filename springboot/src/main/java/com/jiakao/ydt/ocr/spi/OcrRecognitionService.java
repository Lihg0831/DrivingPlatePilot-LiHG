package com.jiakao.ydt.ocr.spi;

import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrResult;

/**
 * 证件 OCR 识别 SPI（FEAT-02）。
 * 各实现必须保证无密钥环境下可安全加载，不因缺少外部配置阻断应用启动。
 */
public interface OcrRecognitionService {

    String providerCode();

    boolean isReady();

    OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType);

    default OcrResult recognize(OcrDocType docType, byte[] imageBytes, String mimeType, String filenameHint) {
        return recognize(docType, imageBytes, mimeType);
    }
}
