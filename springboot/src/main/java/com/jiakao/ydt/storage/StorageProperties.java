package com.jiakao.ydt.storage;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 统一对象存储配置（包 2 §3.1 / §3.2）。
 * 默认采用本地安全磁盘（provider=local），无需 MinIO 即可零成本启动与测试。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    /** 存储提供方：local（默认）或 s3 */
    private String provider = "local";

    /** 本地磁盘根目录 */
    private String localRoot = "./data/uploads";

    /** 私密文件短时 HMAC 签名 URL 有效期（秒，默认 15 分钟） */
    private long signedUrlTtlSeconds = 900L;

    /** 匿名入驻 PENDING_BIND 附件过期时间（秒，默认 2 小时） */
    private long onboardingBindTtlSeconds = 7200L;

    /** 签名 URL 独立密钥（留空时回退 jwt.secret） */
    private String urlSigningSecret = "";

    private S3 s3 = new S3();

    @Data
    public static class S3 {
        private String endpoint = "";
        private String bucket = "ydt-media";
        private String region = "us-east-1";
        private String accessKey = "";
        private String secretKey = "";
        private boolean pathStyleAccess = true;
        private String allowedHosts = "";
        private int connectTimeoutSeconds = 5;
        private int readTimeoutSeconds = 30;
    }
}
