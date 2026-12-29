package com.jiakao.ydt.storage;

/**
 * 统一对象存储 SPI（包 2 §3.1）。
 * 屏蔽本地安全磁盘与 S3 兼容协议（MinIO / 阿里云 OSS / 腾讯云 COS）差异。
 */
public interface ObjectStorageService {

    String PROVIDER_LOCAL = "LOCAL";
    String PROVIDER_S3 = "S3";

    String providerName();

    void putObject(String objectKey, byte[] data, String contentType);

    /** 读取对象字节，对象不存在时返回 {@code null}。 */
    StoredObjectData getObject(String objectKey);

    void deleteObject(String objectKey);

    boolean exists(String objectKey);
}
