package com.jiakao.ydt.storage;

/**
 * 统一文件上传响应视图。
 */
public record MediaUploadVO(
        Long fileId,
        String scope,
        String visibility,
        String url,
        String previewUrl,
        String mimeType,
        Long sizeBytes,
        Integer durationSec,
        Integer width,
        Integer height,
        String bindToken
) {
}
