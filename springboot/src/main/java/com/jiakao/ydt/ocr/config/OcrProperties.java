package com.jiakao.ydt.ocr.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 证件 OCR 识别配置（FEAT-02）。
 * 支持 aliyun / baidu / local（默认无密钥安全降级）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ocr")
public class OcrProperties {

    /** 识别通道：local（默认）| aliyun | baidu */
    private String provider = "local";

    /** HTTP 调用超时（秒） */
    private int timeoutSeconds = 10;

    /** 单用户 / 单入驻会话每分钟最大识别次数 */
    private int rateLimitPerMinute = 6;

    private Aliyun aliyun = new Aliyun();
    private Baidu baidu = new Baidu();

    @Data
    public static class Aliyun {
        private String accessKeyId = "";
        private String accessKeySecret = "";
        private String endpoint = "ocr-api.cn-hangzhou.aliyuncs.com";
        private String regionId = "cn-hangzhou";
    }

    @Data
    public static class Baidu {
        private String apiKey = "";
        private String secretKey = "";
        private String tokenUrl = "https://aip.baidubce.com/oauth/2.0/token";
        private String baseUrl = "https://aip.baidubce.com/rest/2.0/ocr/v1";
    }
}
