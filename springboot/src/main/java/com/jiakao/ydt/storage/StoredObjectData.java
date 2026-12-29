package com.jiakao.ydt.storage;

/**
 * 对象存储读取返回载荷。
 */
public record StoredObjectData(
        byte[] content,
        String contentType,
        long contentLength
) {
    public StoredObjectData(byte[] content, String contentType) {
        this(content, contentType, content == null ? 0L : content.length);
    }
}
