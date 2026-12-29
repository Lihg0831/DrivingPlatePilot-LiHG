package com.jiakao.ydt.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 对象存储 SPI 装配：默认使用本地安全磁盘，显式配置 {@code app.storage.provider=s3} 时切换至纯 JDK 17 SigV4 S3 适配器。
 */
@Slf4j
@Configuration
public class ObjectStorageConfiguration {

    @Bean
    public ObjectStorageService objectStorageService(StorageProperties properties) {
        String provider = properties.getProvider() == null ? "local" : properties.getProvider().trim();
        if (provider.isEmpty() || "local".equalsIgnoreCase(provider)) {
            log.info("Initializing ObjectStorageService with LOCAL disk backend");
            return new LocalDiskObjectStorageService(properties.getLocalRoot());
        }
        if ("s3".equalsIgnoreCase(provider)) {
            log.info("Initializing ObjectStorageService with S3-compatible backend (bucket={})",
                    properties.getS3().getBucket());
            return new S3CompatibleObjectStorageService(properties.getS3());
        }
        throw new IllegalStateException("不支持的对象存储提供方 app.storage.provider=" + provider);
    }
}
