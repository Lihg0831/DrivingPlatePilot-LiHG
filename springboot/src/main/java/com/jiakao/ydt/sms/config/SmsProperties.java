package com.jiakao.ydt.sms.config;

import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

/**
 * 短信 OTP 与站外通知通道配置（FEAT-01）。
 * 默认走 {@code devlog} 无密钥安全降级；支持通过 {@code app.sms.*} 或环境变量
 * {@code SMS_PROVIDER} / {@code ALIYUN_SMS_*} / {@code TENCENT_SMS_*} 注入真实密钥。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.sms")
public class SmsProperties {

    private String provider = "devlog";
    private int otpTtlSeconds = 300;
    private int otpMaxAttempts = 5;
    private int phoneCooldownSeconds = 60;
    private int phonePerHourLimit = 5;
    private int phonePerDayLimit = 10;
    private int ipPerHourLimit = 20;
    private boolean allowDevFallback = true;

    private Aliyun aliyun = new Aliyun();
    private Tencent tencent = new Tencent();

    @Autowired(required = false)
    private Environment environment;

    @PostConstruct
    public void applyEnvFallbacks() {
        if (environment == null) {
            return;
        }
        if ("devlog".equalsIgnoreCase(trimOrEmpty(provider))) {
            String envProvider = trimOrEmpty(environment.getProperty("SMS_PROVIDER"));
            if (!envProvider.isEmpty()) {
                this.provider = envProvider;
            }
        }
        if (!aliyun.isEnabled()) {
            String enabledEnv = trimOrEmpty(environment.getProperty("ALIYUN_SMS_ENABLED"));
            if ("true".equalsIgnoreCase(enabledEnv) || "aliyun".equalsIgnoreCase(trimOrEmpty(provider))) {
                aliyun.setEnabled(true);
            }
        }
        aliyun.setAccessKeyId(firstNonBlank(aliyun.getAccessKeyId(), environment.getProperty("ALIYUN_SMS_ACCESS_KEY_ID")));
        aliyun.setAccessKeySecret(firstNonBlank(aliyun.getAccessKeySecret(), environment.getProperty("ALIYUN_SMS_ACCESS_KEY_SECRET")));
        aliyun.setSignName(firstNonBlank(aliyun.getSignName(), environment.getProperty("ALIYUN_SMS_SIGN_NAME")));
        aliyun.setTemplateCode(firstNonBlank(aliyun.getTemplateCode(), environment.getProperty("ALIYUN_SMS_TEMPLATE_CODE")));
        aliyun.setNotifyTemplateCode(firstNonBlank(aliyun.getNotifyTemplateCode(), environment.getProperty("ALIYUN_SMS_NOTIFY_TEMPLATE_CODE")));

        if (!tencent.isEnabled()) {
            String enabledEnv = trimOrEmpty(environment.getProperty("TENCENT_SMS_ENABLED"));
            if ("true".equalsIgnoreCase(enabledEnv) || "tencent".equalsIgnoreCase(trimOrEmpty(provider))) {
                tencent.setEnabled(true);
            }
        }
        tencent.setSecretId(firstNonBlank(tencent.getSecretId(), environment.getProperty("TENCENT_SMS_SECRET_ID")));
        tencent.setSecretKey(firstNonBlank(tencent.getSecretKey(), environment.getProperty("TENCENT_SMS_SECRET_KEY")));
        tencent.setSdkAppId(firstNonBlank(tencent.getSdkAppId(), environment.getProperty("TENCENT_SMS_SDK_APP_ID")));
        tencent.setSignName(firstNonBlank(tencent.getSignName(), environment.getProperty("TENCENT_SMS_SIGN_NAME")));
        tencent.setTemplateId(firstNonBlank(tencent.getTemplateId(), environment.getProperty("TENCENT_SMS_TEMPLATE_ID")));
        tencent.setNotifyTemplateId(firstNonBlank(tencent.getNotifyTemplateId(), environment.getProperty("TENCENT_SMS_NOTIFY_TEMPLATE_ID")));
    }

    private static String firstNonBlank(String primary, String fallback) {
        String p = trimOrEmpty(primary);
        return !p.isEmpty() ? p : trimOrEmpty(fallback);
    }

    private static String trimOrEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    @Data
    public static class Aliyun {
        private boolean enabled = false;
        private String accessKeyId = "";
        private String accessKeySecret = "";
        private String signName = "";
        private String templateCode = "";
        private String notifyTemplateCode = "";
        private String regionId = "cn-hangzhou";
        private String endpoint = "https://dysmsapi.aliyuncs.com/";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 8000;
    }

    @Data
    public static class Tencent {
        private boolean enabled = false;
        private String secretId = "";
        private String secretKey = "";
        private String sdkAppId = "";
        private String signName = "";
        private String templateId = "";
        private String notifyTemplateId = "";
        private String region = "ap-guangzhou";
        private String endpoint = "https://sms.tencentcloudapi.com";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 8000;
    }
}
